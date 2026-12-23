package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.AggregateExpression;
import io.github.heonny.clickhousedsl.model.AggregateStateExpression;
import io.github.heonny.clickhousedsl.model.AliasedExpression;
import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.ComparisonExpression;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.LiteralExpression;
import io.github.heonny.clickhousedsl.model.LogicalExpression;
import io.github.heonny.clickhousedsl.model.ParameterExpression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.ReferenceExpression;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.WindowFunctionExpression;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether two expressions under one alias are certainly different, which the server rejects.
 *
 * <p>The server compares them after it resolved names, replaced functions and folded constants, so
 * {@code n + 1} equals {@code plus(n, 1)} and {@code countDistinct(n)} equals {@code uniqExact(n)}. Pairs that
 * might be equal in such a way are not reported. Neither are nested definitions that nothing reads, because
 * the server accepts them.
 */
final class AliasConflicts {

    private enum Verdict { SAME_TEXT, UNDECIDED, DIFFERENT }

    private enum Kind { NAME, CONSTANT, FUNCTION, AGGREGATE, WINDOW, ARITHMETIC, COMPARISON, LOGICAL, OTHER }

    private static final Pattern NUMBER = Pattern.compile("-?[0-9]{1,100}(\\.[0-9]{1,100})?");

    private final Query query;
    private final GroupingScope scope;
    private final Map<Expression<?>, Boolean> columnReaders = new IdentityHashMap<>();
    /** Bounds the work on large trees. Pairs beyond it are left to the server. */
    private int remainingNodes = SemanticAnalyzer.MAX_QUERY_NODES;

    AliasConflicts(Query query, GroupingScope scope) {
        this.query = query;
        this.scope = scope;
    }

    boolean conflicts(AliasRedefinition redefinition) {
        String name = redefinition.name();
        return compare(redefinition.first(), redefinition.second(), name) == Verdict.DIFFERENT
            && (scope.isSelected(name) || isRead(name));
    }

    /** Looks for a reference outside the definitions of the alias, where its name means the source column. */
    private boolean isRead(String name) {
        Set<Expression<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Expression<?>> pending = new ArrayDeque<>();
        ExpressionTree.clausesOf(query).values().forEach(pending::addAll);
        while (!pending.isEmpty() && remainingNodes > 0) {
            Expression<?> expression = pending.pop();
            if (!visited.add(expression)) {
                continue;
            }
            remainingNodes--;
            if (expression instanceof ReferenceExpression<?> && expression.render(new RenderContext()).equals(name)) {
                return true;
            }
            if (!(expression instanceof AliasedExpression<?> aliased && aliased.alias().sql().equals(name))) {
                pending.addAll(ExpressionTree.renderedChildrenOf(expression));
            }
        }
        return false;
    }

    private Verdict compare(Expression<?> first, Expression<?> second, String alias) {
        Expression<?> left = GroupingScope.withoutAlias(first);
        Expression<?> right = GroupingScope.withoutAlias(second);
        if (left == right) {
            return Verdict.SAME_TEXT;
        }
        remainingNodes -= Math.min(remainingNodes, scope.sizeOf(left) + scope.sizeOf(right));
        if (remainingNodes == 0 || readsOtherAlias(left, alias) || readsOtherAlias(right, alias)) {
            return Verdict.UNDECIDED;
        }
        if (scope.fingerprint(left).equals(scope.fingerprint(right))) {
            return Verdict.SAME_TEXT;
        }
        Kind kind = kindOf(left);
        if (kind != kindOf(right)) {
            return kindsCertainlyDiffer(left, right) ? Verdict.DIFFERENT : Verdict.UNDECIDED;
        }
        return switch (kind) {
            case NAME -> compareNames(left, right);
            case CONSTANT -> compareConstants(left, right);
            case OTHER -> Verdict.UNDECIDED;
            default -> compareCalls(left, right, alias);
        };
    }

    private boolean readsOtherAlias(Expression<?> expression, String alias) {
        if (!(expression instanceof ReferenceExpression<?>)) {
            return false;
        }
        String name = expression.render(new RenderContext());
        // Inside its own definition an alias name means the source column.
        return !name.equals(alias) && scope.isAlias(name);
    }

    private Verdict compareNames(Expression<?> left, Expression<?> right) {
        String leftName = scope.sourceNames().canonical(left.render(new RenderContext()));
        String rightName = scope.sourceNames().canonical(right.render(new RenderContext()));
        boolean sameColumnName = lastPart(leftName).equals(lastPart(rightName));
        boolean bothQualified = leftName.contains(".") && rightName.contains(".");
        return leftName.equals(rightName) || sameColumnName && !bothQualified ? Verdict.UNDECIDED : Verdict.DIFFERENT;
    }

    private static String lastPart(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static Verdict compareConstants(Expression<?> left, Expression<?> right) {
        String leftText = constantText(left);
        String rightText = constantText(right);
        boolean differentText = leftText.startsWith("'") && rightText.startsWith("'") && !leftText.equals(rightText);
        boolean differentNumbers = NUMBER.matcher(leftText).matches() && NUMBER.matcher(rightText).matches()
            && Double.parseDouble(leftText) != Double.parseDouble(rightText);
        return differentText || differentNumbers ? Verdict.DIFFERENT : Verdict.UNDECIDED;
    }

    private static String constantText(Expression<?> expression) {
        return expression instanceof ParameterExpression<?> parameter
            ? GroupingScope.literalText(parameter.value())
            : expression.render(new RenderContext());
    }

    private Verdict compareCalls(Expression<?> left, Expression<?> right, String alias) {
        if (left instanceof FunctionExpression<?> first && right instanceof FunctionExpression<?> second) {
            if (!first.name().equals(second.name())) {
                boolean differ = BuiltInFunctions.certainlyDiffer(first.name(), second.name()) && readColumns(left, right);
                return differ ? Verdict.DIFFERENT : Verdict.UNDECIDED;
            }
            if (!BuiltInFunctions.isScalar(first.name()) && !BuiltInFunctions.isAggregate(first.name())) {
                return Verdict.UNDECIDED;
            }
            for (int i = 0; i < Math.min(first.parameters().size(), second.parameters().size()); i++) {
                if (compareConstants(first.parameters().get(i), second.parameters().get(i)) == Verdict.DIFFERENT) {
                    return Verdict.DIFFERENT;
                }
            }
        }
        List<? extends Expression<?>> leftChildren = ExpressionTree.renderedChildrenOf(left);
        List<? extends Expression<?>> rightChildren = ExpressionTree.renderedChildrenOf(right);
        if (kindOf(left) != Kind.AGGREGATE && kindOf(left) != Kind.WINDOW && !readColumns(left, right)) {
            return Verdict.UNDECIDED;
        }
        // A constant operand can decide a condition on its own.
        if (kindOf(left) == Kind.LOGICAL
            && !(leftChildren.stream().allMatch(this::readsColumn) && rightChildren.stream().allMatch(this::readsColumn))) {
            return Verdict.UNDECIDED;
        }
        if (leftChildren.size() != rightChildren.size()) {
            return Verdict.DIFFERENT;
        }
        boolean sameChildren = true;
        for (int i = 0; i < leftChildren.size(); i++) {
            Verdict child = compare(leftChildren.get(i), rightChildren.get(i), alias);
            if (child == Verdict.DIFFERENT) {
                return Verdict.DIFFERENT;
            }
            sameChildren &= child == Verdict.SAME_TEXT;
        }
        // With equal operands the difference is the operator, the aggregate function, or the window.
        return sameChildren && !(left instanceof FunctionExpression<?>) ? Verdict.DIFFERENT : Verdict.UNDECIDED;
    }

    /** The server may fold a call that reads no column into a constant, which can equal another one. */
    private boolean readColumns(Expression<?> left, Expression<?> right) {
        return readsColumn(left) && readsColumn(right);
    }

    private boolean readsColumn(Expression<?> expression) {
        Boolean known = columnReaders.get(expression);
        if (known == null) {
            known = kindOf(GroupingScope.withoutAlias(expression)) == Kind.NAME
                || ExpressionTree.renderedChildrenOf(expression).stream().anyMatch(this::readsColumn);
            columnReaders.put(expression, known);
        }
        return known;
    }

    private static boolean kindsCertainlyDiffer(Expression<?> left, Expression<?> right) {
        Kind first = kindOf(left);
        Kind second = kindOf(right);
        if (first == Kind.OTHER || second == Kind.OTHER) {
            return false;
        }
        if (first == Kind.NAME || second == Kind.NAME) {
            // The server reads some functions as a subcolumn, such as length(a) as a.size0.
            Expression<?> other = first == Kind.NAME ? right : left;
            return !(other instanceof FunctionExpression<?> function) || BuiltInFunctions.isPairwiseDistinct(function.name());
        }
        if (first == Kind.FUNCTION || second == Kind.FUNCTION) {
            String name = ((FunctionExpression<?>) (first == Kind.FUNCTION ? left : right)).name();
            Kind other = first == Kind.FUNCTION ? second : first;
            // Operators and constants can be spelled as functions, and aggregates called through function().
            return other == Kind.WINDOW || other == Kind.AGGREGATE && BuiltInFunctions.isScalar(name);
        }
        return first != Kind.CONSTANT && second != Kind.CONSTANT;
    }

    private static Kind kindOf(Expression<?> expression) {
        if (expression instanceof Column<?> || expression instanceof ReferenceExpression<?>) {
            return Kind.NAME;
        }
        if (expression instanceof LiteralExpression<?> || expression instanceof ParameterExpression<?>) {
            return Kind.CONSTANT;
        }
        if (expression instanceof FunctionExpression<?>) {
            return Kind.FUNCTION;
        }
        if (expression instanceof AggregateExpression<?> || expression instanceof AggregateStateExpression<?>) {
            return Kind.AGGREGATE;
        }
        if (expression instanceof WindowFunctionExpression<?>) {
            return Kind.WINDOW;
        }
        if (expression instanceof BinaryArithmeticExpression<?>) {
            return Kind.ARITHMETIC;
        }
        if (expression instanceof ComparisonExpression) {
            return Kind.COMPARISON;
        }
        return expression instanceof LogicalExpression ? Kind.LOGICAL : Kind.OTHER;
    }
}

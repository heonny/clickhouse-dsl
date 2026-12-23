package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.AliasedExpression;
import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.ReferenceExpression;
import io.github.heonny.clickhousedsl.model.RenderContext;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides which expressions of one query are available after aggregation.
 *
 * <p>Follows ClickHouse name resolution: a reference means the alias of that name when one
 * exists, otherwise a source column. Expressions are compared by rendered SQL and parameters, so an
 * equal function built twice counts as the same grouping key.
 */
final class GroupingScope {

    /** Matches a quoted name that is not part of a dotted path. */
    private static final Pattern UNQUALIFIED_NAME = Pattern.compile("(?<![.\\w`])`[^`]+`(?!\\.)");

    private final Map<String, Expression<?>> aliases = new HashMap<>();
    private final Map<String, Optional<Expression<?>>> ungroupedByAlias = new HashMap<>();
    private final Set<String> aliasesInProgress = new HashSet<>();
    private final Set<Fingerprint> keys = new HashSet<>();
    /** Qualifier for unresolved names, or {@code null} when a JOIN makes their table uncertain. */
    private final String sourceTable;

    private final Map<Expression<?>, Integer> sizes = new IdentityHashMap<>();
    private final Set<Integer> keySizes = new HashSet<>();

    GroupingScope(Query query) {
        sourceTable = query.joins().isEmpty() ? query.from().renderReference() : null;
        query.selections().forEach(this::registerAlias);
        query.groupBy().forEach(this::registerAlias);
        Set<Expression<?>> resolvedKeys = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Expression<?> groupingKey : query.groupBy()) {
            Expression<?> key = resolve(groupingKey);
            if (resolvedKeys.add(key)) {
                keySizes.add(sizeOf(key));
                keys.add(fingerprint(key));
            }
        }
    }

    private void registerAlias(Expression<?> expression) {
        if (expression instanceof AliasedExpression<?> aliased) {
            aliases.putIfAbsent(aliased.alias().sql(), aliased.delegate());
        }
    }

    /**
     * Finds the first column or name that is neither grouped nor inside an aggregate function.
     * Implementations of {@link Expression} from outside the DSL cannot be inspected and are accepted.
     */
    Optional<Expression<?>> findUngrouped(Expression<?> expression) {
        return findUngrouped(expression, 1);
    }

    private Optional<Expression<?>> findUngrouped(Expression<?> candidate, int depth) {
        // Alias references can chain further than any single expression tree. Leave those to the server.
        if (depth > SemanticAnalyzer.MAX_EXPRESSION_DEPTH) {
            return Optional.empty();
        }
        Expression<?> expression = withoutAlias(candidate);
        if (expression instanceof ReferenceExpression<?>) {
            return findUngroupedBehindReference(expression, depth);
        }
        if (isGroupingKey(expression)) {
            return Optional.empty();
        }
        if (expression instanceof Column<?>) {
            return Optional.of(expression);
        }
        // Arithmetic reports itself as aggregate when either operand is, so its operands still matter.
        if (expression.aggregate() && !(expression instanceof BinaryArithmeticExpression<?>)) {
            return Optional.empty();
        }
        for (Expression<?> child : ExpressionTree.renderedChildrenOf(expression)) {
            Optional<Expression<?>> ungrouped = findUngrouped(child, depth + 1);
            if (ungrouped.isPresent()) {
                return ungrouped;
            }
        }
        return Optional.empty();
    }

    private Optional<Expression<?>> findUngroupedBehindReference(Expression<?> reference, int depth) {
        String name = reference.render(new RenderContext());
        Expression<?> target = aliases.get(name);
        if (target == null) {
            return isGroupingKey(reference) ? Optional.empty() : Optional.of(reference);
        }
        // Inside its own definition an alias name means the source column.
        if (aliasesInProgress.contains(name)) {
            return keys.contains(new Fingerprint(inSourceTable(name), List.of())) ? Optional.empty() : Optional.of(reference);
        }
        Optional<Expression<?>> known = ungroupedByAlias.get(name);
        if (known == null) {
            aliasesInProgress.add(name);
            known = findUngrouped(target, depth + 1);
            aliasesInProgress.remove(name);
            ungroupedByAlias.put(name, known);
        }
        return known;
    }

    private boolean isGroupingKey(Expression<?> expression) {
        // Nested nodes never have equal sizes, so a tree is not rendered again at every level.
        return keySizes.contains(sizeOf(expression)) && keys.contains(fingerprint(expression));
    }

    private int sizeOf(Expression<?> expression) {
        Integer known = sizes.get(expression);
        if (known != null) {
            return known;
        }
        int size = 1;
        for (Expression<?> child : ExpressionTree.renderedChildrenOf(expression)) {
            size += sizeOf(child);
        }
        sizes.put(expression, size);
        return size;
    }

    private Expression<?> resolve(Expression<?> groupingKey) {
        Expression<?> key = withoutAlias(groupingKey);
        Set<String> visited = new HashSet<>();
        while (key instanceof ReferenceExpression<?>) {
            String name = key.render(new RenderContext());
            Expression<?> target = aliases.get(name);
            if (target == null || !visited.add(name)) {
                return key;
            }
            key = withoutAlias(target);
        }
        return key;
    }

    private Fingerprint fingerprint(Expression<?> expression) {
        RenderContext context = new RenderContext();
        String sql = UNQUALIFIED_NAME.matcher(expression.render(context))
            .replaceAll(name -> Matcher.quoteReplacement(qualify(name.group())));
        return new Fingerprint(sql, context.parameters());
    }

    /** Spells a bare name like the source column it stands for, so both spellings compare equal. */
    private String qualify(String name) {
        Expression<?> target = aliases.get(name);
        if (target != null) {
            Expression<?> resolved = resolve(target);
            return resolved instanceof Column<?> ? resolved.render(new RenderContext()) : name;
        }
        return inSourceTable(name);
    }

    private String inSourceTable(String name) {
        return sourceTable == null ? name : sourceTable + "." + name;
    }

    private static Expression<?> withoutAlias(Expression<?> expression) {
        Expression<?> current = expression;
        while (current instanceof AliasedExpression<?> aliased) {
            current = aliased.delegate();
        }
        return current;
    }

    private record Fingerprint(String sql, List<Object> parameters) {
    }
}

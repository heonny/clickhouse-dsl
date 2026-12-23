package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.AliasedExpression;
import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.LiteralExpression;
import io.github.heonny.clickhousedsl.model.ParameterExpression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.ReferenceExpression;
import io.github.heonny.clickhousedsl.model.RenderContext;
import java.lang.reflect.Array;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Decides which expressions of one query are available after aggregation.
 *
 * <p>Follows ClickHouse name resolution: a reference means the alias of that name when one
 * exists, otherwise a source column. Expressions are compared by canonical SQL, so an
 * equal function built twice counts as the same grouping key.
 *
 * <p>Reports only what is certain to fail. A call to a function that {@link BuiltInFunctions} does not
 * list as scalar may aggregate its arguments, so it is accepted and left to the server.
 */
final class GroupingScope {

    /** Longest digit count that always fits an {@code int}. */
    private static final int MAX_POSITION_DIGITS = 9;

    private final Map<String, Expression<?>> aliases = new HashMap<>();
    private final Map<Expression<?>, Set<String>> aliasesByDefinition = new IdentityHashMap<>();
    private final Map<String, ValidationClause> aliasClauses = new HashMap<>();
    private final Set<String> selectedAliases = new HashSet<>();
    private final List<AliasRedefinition> redefinitions = new ArrayList<>();
    private final Map<String, Expression<?>> resolvedAliases = new HashMap<>();
    private final Map<String, Optional<Expression<?>>> ungroupedByAlias = new HashMap<>();
    private final Map<String, Boolean> selfReadingAliases = new HashMap<>();
    private final Set<String> aliasesInProgress = new HashSet<>();
    private final Set<String> keys = new HashSet<>();
    private final SourceNames sourceNames;
    /** Bounds the SQL rendered for keys. Tuples nested in tuples would otherwise render once per level. */
    private int remainingKeyNodes = SemanticAnalyzer.MAX_QUERY_NODES;
    /** Set when keys are left out or an alias has no certain meaning. Then nothing is reported as ungrouped. */
    private boolean undecidable;

    private final Map<Expression<?>, Integer> sizes = new IdentityHashMap<>();
    private final Set<Integer> keySizes = new HashSet<>();
    /** Columns read by each key that is not a bare name, split by whether its text is certain. */
    private final Set<Set<String>> certainKeyColumns = new HashSet<>();
    private final Set<Set<String>> uncertainKeyColumns = new HashSet<>();

    GroupingScope(Query query) {
        registerAliases(query);
        sourceNames = new SourceNames(query, nodesOf(ExpressionTree.clausesOf(query).values().stream().<Expression<?>>flatMap(List::stream).toList()));
        undecidable = aliasesReadEachOther() || aliasMayHaveTwoMeanings();
        Deque<Expression<?>> pendingKeys = new ArrayDeque<>();
        for (Expression<?> groupingKey : query.groupBy()) {
            pendingKeys.add(resolve(selectionAtPosition(groupingKey, query.selections()).orElse(groupingKey)));
        }
        addKeys(pendingKeys);
    }

    /** In a cycle such as {@code k AS x, x AS k} the server reads some of the names as source columns. */
    private boolean aliasesReadEachOther() {
        Map<String, Set<String>> readBy = new HashMap<>();
        Map<String, Integer> unresolvedReads = new HashMap<>();
        aliases.forEach((alias, definition) -> {
            Set<String> reads = new HashSet<>();
            for (Expression<?> node : nodesOf(List.of(definition))) {
                spendKeyNode();
                if (node instanceof ReferenceExpression<?>) {
                    reads.add(node.render(new RenderContext()));
                }
            }
            reads.remove(alias);
            reads.retainAll(aliases.keySet());
            unresolvedReads.put(alias, reads.size());
            reads.forEach(read -> readBy.computeIfAbsent(read, ignored -> new HashSet<>()).add(alias));
        });
        Deque<String> resolved = new ArrayDeque<>();
        unresolvedReads.forEach((alias, reads) -> {
            if (reads == 0) {
                resolved.add(alias);
            }
        });
        int resolvedCount = 0;
        while (!resolved.isEmpty()) {
            resolvedCount++;
            for (String reader : readBy.getOrDefault(resolved.remove(), Set.of())) {
                if (unresolvedReads.merge(reader, -1, Integer::sum) == 0) {
                    resolved.add(reader);
                }
            }
        }
        return resolvedCount < aliases.size();
    }

    private boolean aliasMayHaveTwoMeanings() {
        for (AliasRedefinition redefinition : redefinitions) {
            remainingKeyNodes -= sizeOf(redefinition.first()) + sizeOf(redefinition.second());
            Set<String> own = Set.of(redefinition.name());
            if (remainingKeyNodes < 0 || !fingerprint(redefinition.first(), own).equals(fingerprint(redefinition.second(), own))) {
                return true;
            }
        }
        return false;
    }

    private void addKeys(Deque<Expression<?>> pending) {
        Set<Expression<?>> added = Collections.newSetFromMap(new IdentityHashMap<>());
        while (!pending.isEmpty()) {
            Expression<?> key = pending.remove();
            if (!added.add(key)) {
                continue;
            }
            if (sizeOf(key) > remainingKeyNodes) {
                undecidable = true;
                return;
            }
            remainingKeyNodes -= sizeOf(key);
            keySizes.add(sizeOf(key));
            Set<String> own = ownerOf(key);
            keys.add(fingerprint(key, own));
            if (!ExpressionTree.renderedChildrenOf(key).isEmpty()) {
                (readsExpressionAlias(key, own) ? uncertainKeyColumns : certainKeyColumns).add(columnsOf(key, own));
            }
            // The server also groups by each element of a tuple.
            if (key instanceof FunctionExpression<?> function && function.name().equals("tuple")) {
                for (Expression<?> element : function.arguments()) {
                    Expression<?> resolved = resolve(element);
                    if (resolved == key) {
                        // Inside its own definition an alias name means the source column.
                        keySizes.add(1);
                        keys.add(sourceNames.canonical(element.render(new RenderContext())));
                    }
                    pending.add(resolved);
                }
            }
        }
    }

    /** The alias that {@code definition} defines. Its name means the source column inside the definition. */
    private Set<String> ownerOf(Expression<?> definition) {
        Set<String> names = aliasesByDefinition.getOrDefault(definition, Set.of());
        return names.size() == 1 ? names : Set.of();
    }

    private static Set<Expression<?>> nodesOf(Collection<Expression<?>> expressions) {
        Set<Expression<?>> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
        expressions.forEach(expression -> collectNodes(expression, nodes));
        return nodes;
    }

    private static void collectNodes(Expression<?> expression, Set<Expression<?>> nodes) {
        if (nodes.add(expression)) {
            for (Expression<?> child : ExpressionTree.renderedChildrenOf(expression)) {
                collectNodes(child, nodes);
            }
        }
    }

    /**
     * Every clause can define an alias at any depth, and the whole query can read it. Of several aliases on
     * one expression only the outermost is defined. The alias of an ARRAY JOIN item is skipped, because it
     * names an element instead of the expression.
     */
    private void registerAliases(Query query) {
        for (Expression<?> selection : query.selections()) {
            if (selection instanceof AliasedExpression<?> aliased) {
                selectedAliases.add(aliased.alias().sql());
            }
        }
        ExpressionTree.clausesOf(query).forEach((clause, expressions) -> {
            Set<Expression<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            boolean namesElement = clause == ValidationClause.ARRAY_JOIN;
            expressions.forEach(expression ->
                registerAliases(namesElement ? withoutAlias(expression) : expression, clause, visited));
        });
    }

    private void registerAliases(Expression<?> expression, ValidationClause clause, Set<Expression<?>> visited) {
        if (visited.add(expression)) {
            registerAlias(expression, clause);
            for (Expression<?> child : ExpressionTree.renderedChildrenOf(withoutAlias(expression))) {
                registerAliases(child, clause, visited);
            }
        }
    }

    /** ClickHouse reads a bare integer in GROUP BY as the position of a SELECT item, negative from the end. */
    private static Optional<Expression<?>> selectionAtPosition(Expression<?> groupingKey, List<Expression<?>> selections) {
        Expression<?> key = withoutAlias(groupingKey);
        String text;
        if (key instanceof LiteralExpression<?>) {
            text = key.render(new RenderContext());
        } else if (key instanceof ParameterExpression<?> parameter && parameter.value() instanceof Number) {
            // The JDBC driver writes parameters into the SQL text, so the server sees a literal.
            text = String.valueOf(parameter.value());
        } else {
            return Optional.empty();
        }
        if (text.length() > MAX_POSITION_DIGITS || !text.matches("-?[0-9]+")) {
            return Optional.empty();
        }
        int position = Integer.parseInt(text);
        int index = position < 0 ? selections.size() + position : position - 1;
        return index < 0 || index >= selections.size() ? Optional.empty() : Optional.of(selections.get(index));
    }

    private void registerAlias(Expression<?> expression, ValidationClause clause) {
        if (!(expression instanceof AliasedExpression<?> aliased)) {
            return;
        }
        String name = aliased.alias().sql();
        Expression<?> definition = withoutAlias(aliased);
        Expression<?> first = aliases.putIfAbsent(name, definition);
        aliasesByDefinition.computeIfAbsent(definition, ignored -> new HashSet<>()).add(name);
        if (first == null) {
            aliasClauses.put(name, clause);
        } else if (first != definition) {
            redefinitions.add(new AliasRedefinition(name, first, aliasClauses.get(name), definition, clause));
        }
    }

    /** Later definitions of an alias that already names another expression object. They may still be equal. */
    List<AliasRedefinition> redefinitions() {
        return redefinitions;
    }

    /** Tells whether the alias names a SELECT item itself, not only a part of an expression. */
    boolean isSelected(String name) {
        return selectedAliases.contains(name);
    }

    boolean isAlias(String name) {
        return aliases.containsKey(name);
    }

    SourceNames sourceNames() {
        return sourceNames;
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
        if (undecidable || depth > SemanticAnalyzer.MAX_EXPRESSION_DEPTH) {
            return Optional.empty();
        }
        Expression<?> expression = withoutAlias(candidate);
        if (candidate instanceof AliasedExpression<?> aliased && aliasesInProgress.add(aliased.alias().sql())) {
            Optional<Expression<?>> ungrouped = findUngrouped(expression, depth);
            aliasesInProgress.remove(aliased.alias().sql());
            return ungrouped;
        }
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
        for (Expression<?> child : columnOperandsOf(expression)) {
            Optional<Expression<?>> ungrouped = findUngrouped(child, depth + 1);
            if (ungrouped.isPresent()) {
                return ungrouped;
            }
        }
        return Optional.empty();
    }

    /** Children that must be grouped for {@code expression} to be available after aggregation. */
    private static List<? extends Expression<?>> columnOperandsOf(Expression<?> expression) {
        List<? extends Expression<?>> children = ExpressionTree.renderedChildrenOf(expression);
        if (!(expression instanceof FunctionExpression<?> function)) {
            return children;
        }
        if (!BuiltInFunctions.isScalar(function.name())) {
            return List.of();
        }
        List<Expression<?>> operands = new ArrayList<>();
        for (int i = 0; i < children.size(); i++) {
            Expression<?> child = children.get(i);
            if (!(child instanceof ReferenceExpression<?> && BuiltInFunctions.takesObjectName(function.name(), i))) {
                operands.add(child);
            }
        }
        return operands;
    }

    private Optional<Expression<?>> findUngroupedBehindReference(Expression<?> reference, int depth) {
        String name = reference.render(new RenderContext());
        Expression<?> target = aliases.get(name);
        if (target == null) {
            return isGroupingKey(reference) ? Optional.empty() : Optional.of(reference);
        }
        // Inside its own definition an alias name means the source column.
        if (aliasesInProgress.contains(name)) {
            return keys.contains(sourceNames.canonical(name)) ? Optional.empty() : Optional.of(reference);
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
        return undecidable
            || keySizes.contains(sizeOf(expression)) && keys.contains(fingerprint(expression, aliasesInProgress))
            || mayEqualKey(expression);
    }

    /**
     * Tells whether an expression could be a key that is spelled with another alias. The text of
     * {@code upper(k)} does not show that it equals {@code upper(lower(s))}, but both read the same columns.
     */
    private boolean mayEqualKey(Expression<?> expression) {
        if (certainKeyColumns.isEmpty() && uncertainKeyColumns.isEmpty() || ExpressionTree.renderedChildrenOf(expression).isEmpty()) {
            return false;
        }
        boolean uncertain = readsExpressionAlias(expression, aliasesInProgress);
        if (!uncertain && uncertainKeyColumns.isEmpty()) {
            return undecidable;
        }
        Set<String> columns = columnsOf(expression, aliasesInProgress);
        return undecidable || uncertainKeyColumns.contains(columns) || uncertain && certainKeyColumns.contains(columns);
    }

    /** Tells whether the expression reads, by name, an alias that stands for more than a column. */
    private boolean readsExpressionAlias(Expression<?> root, Set<String> own) {
        Set<Expression<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Expression<?>> pending = new ArrayDeque<>(List.of(root));
        while (!pending.isEmpty() && spendKeyNode()) {
            Expression<?> expression = pending.pop();
            if (!visited.add(expression)) {
                continue;
            }
            if (expression instanceof ReferenceExpression<?>) {
                String name = expression.render(new RenderContext());
                Expression<?> target = aliases.get(name);
                if (target != null && !own.contains(name) && !isName(resolve(target))) {
                    return true;
                }
            }
            pending.addAll(ExpressionTree.renderedChildrenOf(expression));
        }
        return false;
    }

    /** Collects the source columns an expression reads, also through aliases. */
    private Set<String> columnsOf(Expression<?> root, Set<String> own) {
        Set<String> columns = new HashSet<>();
        Set<Expression<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Expression<?>> pending = new ArrayDeque<>(List.of(root));
        while (!pending.isEmpty() && spendKeyNode()) {
            Expression<?> expression = pending.pop();
            if (!visited.add(expression)) {
                continue;
            }
            if (isName(expression)) {
                String name = expression.render(new RenderContext());
                Expression<?> target = expression instanceof ReferenceExpression<?> ? aliases.get(name) : null;
                boolean alias = target != null && !own.contains(name);
                if (alias) {
                    pending.push(target);
                }
                // An alias that reuses its column name reads that column in its definition.
                if (!alias || readsItself(name)) {
                    columns.add(sourceNames.canonical(name));
                }
            }
            pending.addAll(ExpressionTree.renderedChildrenOf(expression));
        }
        return columns;
    }

    private boolean readsItself(String alias) {
        return selfReadingAliases.computeIfAbsent(alias, name ->
            nodesOf(List.of(aliases.get(name))).stream()
                .anyMatch(node -> node instanceof ReferenceExpression<?> && node.render(new RenderContext()).equals(name)));
    }

    private boolean spendKeyNode() {
        remainingKeyNodes--;
        undecidable |= remainingKeyNodes < 0;
        return !undecidable;
    }

    private static boolean isName(Expression<?> expression) {
        return expression instanceof Column<?> || expression instanceof ReferenceExpression<?>;
    }

    /** Counts nodes without alias definitions, which do not affect equality. */
    int sizeOf(Expression<?> candidate) {
        Expression<?> expression = withoutAlias(candidate);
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
                break;
            }
            key = resolvedAliases.getOrDefault(name, withoutAlias(target));
        }
        for (String name : visited) {
            resolvedAliases.put(name, key);
        }
        return key;
    }

    String fingerprint(Expression<?> expression) {
        return fingerprint(expression, Set.of());
    }

    private String fingerprint(Expression<?> expression, Set<String> own) {
        RenderContext context = new RenderContext();
        String sql = String.valueOf(expression.render(context));
        Iterator<String> parameters = context.parameters().stream().map(GroupingScope::literalText).iterator();
        return SqlCanonicalizer.canonicalize(sql, name -> canonicalName(name, own), parameters);
    }

    /** The server sees a parameter as the literal that the JDBC driver writes into the SQL. */
    static String literalText(Object parameter) {
        Object value = withListsForArrays(parameter);
        try {
            return new LiteralExpression<>(value, Object.class).render(new RenderContext());
        } catch (IllegalArgumentException unsupported) {
            return "?" + value;
        }
    }

    /** Arrays have no literal form and compare by identity, while the server compares their elements. */
    private static Object withListsForArrays(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(GroupingScope::withListsForArrays).toList();
        }
        if (value == null || !value.getClass().isArray()) {
            return value;
        }
        List<Object> elements = new ArrayList<>();
        for (int i = 0; i < Array.getLength(value); i++) {
            elements.add(withListsForArrays(Array.get(value, i)));
        }
        return elements;
    }

    /** Spells a name like the source column it stands for, so all spellings compare equal. */
    private String canonicalName(String name, Set<String> own) {
        Expression<?> target = aliases.get(name);
        if (target == null || own.contains(name)) {
            return sourceNames.canonical(name);
        }
        Expression<?> resolved = resolve(target);
        // An unresolved reference reads a column, also when an alias has that same name, as in ref("s").as("s").
        return isName(resolved) ? sourceNames.canonical(resolved.render(new RenderContext())) : name;
    }

    static Expression<?> withoutAlias(Expression<?> expression) {
        Expression<?> current = expression;
        while (current instanceof AliasedExpression<?> aliased) {
            current = aliased.delegate();
        }
        return current;
    }
}

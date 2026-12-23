package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.AggregateExpression;
import io.github.heonny.clickhousedsl.model.AggregateStateExpression;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.Join;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.SetOperation;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.WindowFunctionExpression;
import io.github.heonny.clickhousedsl.model.WithClause;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Applies semantic validation rules that are not fully expressible in the Java type system.
 *
 * <p>The analyzer is intentionally conservative. It rejects only queries that are certain to fail or to
 * drop a declared limit, and leaves everything it cannot decide to the server. It catches high-value structural errors such as:
 *
 * <ul>
 *   <li>aggregate misuse without {@code GROUP BY}
 *   <li>join key type mismatch
 *   <li>{@code HAVING} on expressions that are not grouped
 *   <li>one alias for two different expressions
 *   <li>aggregate functions inside aggregate functions
 *   <li>resource limits on a CTE, where ClickHouse does not apply them
 *   <li>{@code UNION} shape mismatch
 *   <li>{@code ARRAY JOIN} on non-array expressions
 *   <li>{@code SAMPLE} and {@code LIMIT} values outside their accepted range
 *   <li>expressions or nested queries too deep or too large to traverse safely
 * </ul>
 */
public final class SemanticAnalyzer {

    /**
     * Type families that ClickHouse merges into one common type. Other mixes, such as
     * {@code String} with {@code Long} or {@code Long} with {@code Double}, either fail on the server
     * or yield a {@code Variant} column, depending on {@code use_variant_as_common_type}.
     */
    private static final List<Set<Class<?>>> UNION_COMPATIBLE_TYPES = List.of(
        Set.of(Boolean.class, Byte.class, Short.class, Integer.class, Long.class, BigInteger.class),
        Set.of(Boolean.class, Byte.class, Short.class, Integer.class, Long.class, BigDecimal.class),
        Set.of(Boolean.class, Byte.class, Short.class, Integer.class, Float.class, Double.class),
        Set.of(LocalDate.class, LocalDateTime.class, OffsetDateTime.class, ZonedDateTime.class, Instant.class)
    );

    /**
     * Settings that ClickHouse 26.12 accepts inside a subquery without enforcing them there.
     * {@code max_execution_time} stops some subqueries, but one that spends its time computing on a single
     * block runs past the limit. Settings missing here are either enforced in a subquery or unknown, and pass.
     */
    static final Set<String> SETTINGS_NOT_APPLIED_IN_CTE = Set.of(
        "max_memory_usage", "max_memory_usage_for_user", "max_temporary_data_on_disk_size_for_query",
        "max_execution_time", "timeout_overflow_mode",
        "max_result_rows", "max_result_bytes", "result_overflow_mode",
        "max_temporary_columns", "max_temporary_non_const_columns", "max_ast_depth", "max_ast_elements",
        "max_concurrent_queries_for_user", "max_concurrent_queries_for_all_users", "max_sessions_for_user",
        "max_network_bandwidth_for_user", "max_network_bandwidth_for_all_users",
        "query_plan_max_optimizations_to_apply"
    );

    private static final int MAX_DESCRIBED_SQL = 200;

    /**
     * Longest root-to-leaf path accepted in one expression tree. Matches ClickHouse's default
     * {@code max_ast_depth}. Recursive validation and rendering at this depth fit a 1 MB thread
     * stack. Nested window functions already overflow a 512 KB one.
     */
    static final int MAX_EXPRESSION_DEPTH = 1_000;

    /**
     * Deepest accepted chain of queries nested through CTEs and UNION branches, counting the
     * top-level query. Same value as ClickHouse's default {@code max_subquery_depth}.
     */
    static final int MAX_QUERY_DEPTH = 100;

    /**
     * Most expression and query nodes accepted in one query, including nested queries. Bounds the
     * work for queries that reuse the same objects, whose rendered size can grow exponentially.
     * Twice ClickHouse's default {@code max_expanded_ast_elements}.
     */
    static final int MAX_QUERY_NODES = 1_000_000;

    /**
     * Validates a query, including its CTEs and UNION branches, and accumulates all detected
     * semantic errors.
     *
     * <p>The detail of an error found in a nested query starts with its location, such as
     * {@code CTE recent > UNION branch 1: }. Branches are numbered from 1 in declaration order.
     *
     * <p>When a query is nested too deeply, contains an expression that is too deep, or is too large,
     * only that is reported. The remaining rules traverse recursively and need those guarantees.
     *
     * @param query query to validate
     * @return validation result
     */
    public ValidationResult validate(Query query) {
        ValidationResult result = new ValidationResult();
        List<LocatedQuery> queries = new ArrayList<>();
        NodeBudget budget = new NodeBudget();
        collectQueries(new LocatedQuery(query, null, ""), 1, queries, budget, result);
        if (budget.exhausted()) {
            ValidationResult tooLarge = new ValidationResult();
            tooLarge.add(
                ValidationCode.QUERY_TOO_LARGE,
                "The query expands to more than " + MAX_QUERY_NODES + " nodes."
            );
            return tooLarge;
        }
        if (result.valid()) {
            for (LocatedQuery located : queries) {
                ValidationResult queryResult = new ValidationResult();
                validateSemantics(located.query(), queryResult);
                addLocated(located, queryResult, result);
            }
        }
        return result;
    }

    private void collectQueries(
        LocatedQuery located,
        int depth,
        List<LocatedQuery> queries,
        NodeBudget budget,
        ValidationResult result
    ) {
        if (depth > MAX_QUERY_DEPTH) {
            result.add(
                ValidationCode.QUERY_NESTING_TOO_DEEP,
                "Queries are nested more than " + MAX_QUERY_DEPTH + " levels deep."
            );
            return;
        }
        Query query = located.query();
        queries.add(located);
        budget.spendOne();
        ValidationResult depthResult = new ValidationResult();
        validateExpressionDepth(query, budget, depthResult);
        addLocated(located, depthResult, result);
        for (WithClause withClause : query.withClauses()) {
            if (budget.exhausted()) {
                return;
            }
            LocatedQuery nested = new LocatedQuery(withClause.query(), located, "CTE " + withClause.alias().value());
            collectQueries(nested, depth + 1, queries, budget, result);
        }
        int branch = 1;
        for (SetOperation operation : query.setOperations()) {
            if (budget.exhausted()) {
                return;
            }
            collectQueries(new LocatedQuery(operation.query(), located, unionBranch(branch)), depth + 1, queries, budget, result);
            branch++;
        }
    }

    private static String unionBranch(int number) {
        return "UNION branch " + number;
    }

    private static void addLocated(LocatedQuery located, ValidationResult queryResult, ValidationResult result) {
        if (queryResult.valid()) {
            return;
        }
        String location = located.location();
        String prefix = location.isEmpty() ? "" : location + ": ";
        for (ValidationError error : queryResult.errors()) {
            result.add(error.code(), error.clause(), error.message(), prefix + error.detail());
        }
    }

    private void validateSemantics(Query query, ValidationResult result) {
        GroupingScope grouping = new GroupingScope(query);
        // What a conflicting alias stands for is undefined, so grouping rules cannot be checked with it.
        if (validateAliases(query, grouping, result)) {
            validateAggregateUsage(query, grouping, result);
            validateHavingClause(query, grouping, result);
        }
        validateFilterClauses(query, result);
        validateJoinKeys(query, result);
        validateNestedAggregates(query, result);
        validateSetOperations(query, result);
        validateCteSettings(query, result);
        validateArrayJoinUsage(query, result);
        validateDuplicateSettings(query, result);
        validateSampleRatio(query, result);
        validateLimit(query, result);
    }

    private void validateExpressionDepth(Query query, NodeBudget budget, ValidationResult result) {
        ExpressionTree.clausesOf(query).forEach((clause, expressions) ->
            validateExpressionDepth(sqlName(clause), expressions, budget, result));
    }

    private static String sqlName(ValidationClause clause) {
        return clause.name().replace('_', ' ');
    }

    private void validateExpressionDepth(
        String clause,
        List<? extends Expression<?>> expressions,
        NodeBudget budget,
        ValidationResult result
    ) {
        for (Expression<?> expression : expressions) {
            if (exceedsMaxDepth(expression, budget)) {
                result.add(
                    ValidationCode.EXPRESSION_TOO_DEEP,
                    clause + " contains an expression nested more than " + MAX_EXPRESSION_DEPTH + " levels deep."
                );
                return;
            }
        }
    }

    private void validateSampleRatio(Query query, ValidationResult result) {
        Double ratio = query.sampleRatio();
        // Stated as the accepted range so that NaN is rejected too.
        if (ratio != null && !(ratio > 0.0d && ratio <= 1.0d)) {
            result.add(ValidationCode.SAMPLE_RATIO_OUT_OF_RANGE, "Sample ratio: " + ratio);
        }
    }

    private void validateLimit(Query query, ValidationResult result) {
        Integer limit = query.limit();
        if (limit != null && limit <= 0) {
            result.add(ValidationCode.LIMIT_OUT_OF_RANGE, "Limit: " + limit);
        }
    }

    private void validateFilterClauses(Query query, ValidationResult result) {
        if (query.prewhere() != null && containsAggregate(query.prewhere())) {
            result.add(
                ValidationCode.AGGREGATE_NOT_ALLOWED_IN_PREWHERE,
                "PREWHERE expression contains an aggregate-aware subtree."
            );
        }
        if (query.prewhere() != null && containsWindowFunction(query.prewhere())) {
            result.add(
                ValidationCode.WINDOW_FUNCTION_NOT_ALLOWED_IN_PREWHERE,
                "PREWHERE expression contains a window function subtree."
            );
        }
        if (query.where() != null && containsAggregate(query.where())) {
            result.add(
                ValidationCode.AGGREGATE_NOT_ALLOWED_IN_WHERE,
                "WHERE expression contains an aggregate-aware subtree."
            );
        }
        if (query.where() != null && containsWindowFunction(query.where())) {
            result.add(
                ValidationCode.WINDOW_FUNCTION_NOT_ALLOWED_IN_WHERE,
                "WHERE expression contains a window function subtree."
            );
        }
        for (Expression<?> expression : query.groupBy()) {
            if (containsWindowFunction(expression)) {
                result.add(
                    ValidationCode.WINDOW_FUNCTION_NOT_ALLOWED_IN_GROUP_BY,
                    "GROUP BY expression contains a window function subtree."
                );
                break;
            }
        }
    }

    private void validateAggregateUsage(Query query, GroupingScope grouping, ValidationResult result) {
        boolean grouped = !query.groupBy().isEmpty();
        if (!aggregates(query)) {
            return;
        }
        for (Expression<?> selection : query.selections()) {
            Optional<Expression<?>> ungrouped = grouping.findUngrouped(selection);
            if (ungrouped.isPresent()) {
                if (grouped) {
                    result.add(
                        ValidationCode.GROUP_BY_MISMATCH,
                        "Offending selection type: " + selection.type().getSimpleName()
                    );
                } else {
                    result.add(
                        ValidationCode.GROUP_BY_REQUIRED,
                        "Found at least one aggregate in SELECT or HAVING and at least one plain selection in SELECT."
                    );
                }
                return;
            }
        }
    }

    /** Without aggregation HAVING filters plain rows and may read any column. */
    private boolean aggregates(Query query) {
        return !query.groupBy().isEmpty()
            || query.selections().stream().anyMatch(this::containsAggregate)
            || query.having() != null && containsAggregate(query.having());
    }

    private void validateJoinKeys(Query query, ValidationResult result) {
        for (Join join : query.joins()) {
            if (!join.leftKey().type().equals(join.rightKey().type())) {
                result.add(
                    ValidationCode.JOIN_KEY_TYPE_MISMATCH,
                    "Left type: " + join.leftKey().type().getSimpleName()
                        + ", right type: " + join.rightKey().type().getSimpleName()
                );
            }
        }
    }

    private void validateHavingClause(Query query, GroupingScope grouping, ValidationResult result) {
        if (query.having() != null) {
            if (containsWindowFunction(query.having())) {
                result.add(
                    ValidationCode.WINDOW_FUNCTION_NOT_ALLOWED_IN_HAVING,
                    "HAVING expression contains a window function subtree."
                );
                return;
            }
            if (!aggregates(query)) {
                return;
            }
            Optional<Expression<?>> offendingExpression = grouping.findUngrouped(query.having());
            offendingExpression.ifPresent(expression -> result.add(
                ValidationCode.HAVING_EXPRESSION_NOT_GROUPED,
                "Plain HAVING expression type: " + expression.type().getSimpleName()
            ));
        }
    }

    private static boolean validateAliases(Query query, GroupingScope grouping, ValidationResult result) {
        AliasConflicts conflicts = new AliasConflicts(query, grouping);
        Set<String> reported = new HashSet<>();
        for (AliasRedefinition redefinition : grouping.redefinitions()) {
            if (!reported.contains(redefinition.name()) && conflicts.conflicts(redefinition)) {
                reported.add(redefinition.name());
                result.add(
                    ValidationCode.ALIAS_REDEFINED,
                    "Alias " + redefinition.name()
                        + " names " + describe(redefinition.first()) + " in " + sqlName(redefinition.firstClause())
                        + " and " + describe(redefinition.second()) + " in " + sqlName(redefinition.secondClause()) + "."
                );
            }
        }
        return reported.isEmpty();
    }

    private static String describe(Expression<?> expression) {
        String sql = String.valueOf(expression.render(new RenderContext()));
        return sql.length() <= MAX_DESCRIBED_SQL ? sql : sql.substring(0, MAX_DESCRIBED_SQL) + "...";
    }

    private void validateNestedAggregates(Query query, ValidationResult result) {
        ExpressionTree.clausesOf(query).forEach((clause, expressions) -> {
            if (expressions.stream().anyMatch(expression -> containsNestedAggregate(expression, false))) {
                result.add(
                    ValidationCode.NESTED_AGGREGATE,
                    sqlName(clause) + " contains an aggregate function inside another aggregate function."
                );
            }
        });
    }

    private static boolean containsNestedAggregate(Expression<?> expression, boolean insideAggregate) {
        boolean aggregate = isAggregateCall(expression);
        if (aggregate && insideAggregate) {
            return true;
        }
        // A window function runs after aggregation, so its arguments may aggregate once more.
        boolean childrenInsideAggregate = aggregate
            || insideAggregate && !(expression instanceof WindowFunctionExpression<?>);
        for (Expression<?> child : ExpressionTree.renderedChildrenOf(expression)) {
            if (containsNestedAggregate(child, childrenInsideAggregate)) {
                return true;
            }
        }
        return false;
    }

    /** Goes by the function name, because {@code aggregateFunction} also accepts scalar and user-defined names. */
    private static boolean isAggregateCall(Expression<?> expression) {
        if (expression instanceof FunctionExpression<?> function) {
            return BuiltInFunctions.isAggregate(function.name());
        }
        return expression instanceof AggregateExpression<?> || expression instanceof AggregateStateExpression<?>;
    }

    private void validateCteSettings(Query query, ValidationResult result) {
        for (WithClause withClause : query.withClauses()) {
            for (Setting setting : withClause.query().settings()) {
                if (SETTINGS_NOT_APPLIED_IN_CTE.contains(setting.name().value())) {
                    result.add(
                        ValidationCode.CTE_SETTING_NOT_APPLIED,
                        "CTE " + withClause.alias().value() + " declares " + setting.name().value() + "."
                    );
                }
            }
        }
    }

    private void validateSetOperations(Query query, ValidationResult result) {
        List<Set<Class<?>>> typesByPosition = new ArrayList<>();
        for (Expression<?> selection : query.selections()) {
            typesByPosition.add(new HashSet<>(Set.of(selection.type())));
        }
        int branch = 0;
        for (SetOperation operation : query.setOperations()) {
            branch++;
            Query right = operation.query();
            if (!right.settings().isEmpty()) {
                result.add(
                    ValidationCode.UNION_BRANCH_SETTINGS_NOT_ALLOWED,
                    unionBranch(branch) + " declares SETTINGS."
                );
            }
            if (query.selections().size() != right.selections().size()) {
                result.add(
                    ValidationCode.UNION_SELECTION_COUNT_MISMATCH,
                    "Left count: " + query.selections().size() + ", right count: " + right.selections().size()
                );
                continue;
            }
            // ClickHouse aligns UNION columns by ordinal position, not by alias.
            for (int i = 0; i < query.selections().size(); i++) {
                if (!addKeepingCommonType(typesByPosition.get(i), right.selections().get(i).type())) {
                    result.add(
                        ValidationCode.UNION_SELECTION_TYPE_MISMATCH,
                        "Position " + i
                            + ": left type=" + query.selections().get(i).type().getSimpleName()
                            + ", right type=" + right.selections().get(i).type().getSimpleName()
                    );
                    break;
                }
            }
        }
    }

    /** Checks against every earlier branch because pairwise compatibility is not transitive. */
    private static boolean addKeepingCommonType(Set<Class<?>> earlierTypes, Class<?> type) {
        if (earlierTypes.contains(type)) {
            return true;
        }
        boolean compatible = UNION_COMPATIBLE_TYPES.stream()
            .anyMatch(family -> family.contains(type) && family.containsAll(earlierTypes));
        if (compatible) {
            earlierTypes.add(type);
        }
        return compatible;
    }

    private void validateArrayJoinUsage(Query query, ValidationResult result) {
        for (Expression<?> expression : query.arrayJoins()) {
            if (!List.class.isAssignableFrom(expression.type())) {
                result.add(
                    ValidationCode.ARRAY_JOIN_REQUIRES_ARRAY_TYPE,
                    "Offending expression type: " + expression.type().getSimpleName()
                );
            }
        }
    }

    private void validateDuplicateSettings(Query query, ValidationResult result) {
        Set<String> seenSettingNames = new HashSet<>();
        for (Setting setting : query.settings()) {
            String settingName = setting.name().value();
            if (!seenSettingNames.add(settingName)) {
                result.add(
                    ValidationCode.DUPLICATE_SETTING_NAME,
                    "Duplicate setting name: " + settingName
                );
            }
        }
    }

    private boolean containsAggregate(Expression<?> expression) {
        if (expression.aggregate()) {
            return true;
        }
        for (Expression<?> child : ExpressionTree.renderedChildrenOf(expression)) {
            if (containsAggregate(child)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsWindowFunction(Expression<?> expression) {
        if (expression instanceof WindowFunctionExpression<?>) {
            return true;
        }
        for (Expression<?> operand : ExpressionTree.operandsOf(expression)) {
            if (containsWindowFunction(operand)) {
                return true;
            }
        }
        return false;
    }

    // Uses an explicit stack because it runs before any depth guarantee exists.
    private boolean exceedsMaxDepth(Expression<?> root, NodeBudget budget) {
        Deque<ExpressionAtDepth> pending = new ArrayDeque<>();
        pending.push(new ExpressionAtDepth(root, 1));
        while (!pending.isEmpty()) {
            ExpressionAtDepth current = pending.pop();
            if (current.depth() > MAX_EXPRESSION_DEPTH) {
                return true;
            }
            budget.spendOne();
            if (budget.exhausted()) {
                return false;
            }
            for (Expression<?> child : ExpressionTree.renderedChildrenOf(current.expression())) {
                pending.push(new ExpressionAtDepth(child, current.depth() + 1));
            }
        }
        return false;
    }

    private record ExpressionAtDepth(Expression<?> expression, int depth) {
    }

    private record LocatedQuery(Query query, LocatedQuery parent, String step) {

        String location() {
            if (parent == null) {
                return "";
            }
            String parentLocation = parent.location();
            return parentLocation.isEmpty() ? step : parentLocation + " > " + step;
        }
    }

    /** Counts nodes as rendering would visit them, so a reused object counts once per use. */
    private static final class NodeBudget {
        private int remaining = MAX_QUERY_NODES;

        boolean exhausted() {
            return remaining < 0;
        }

        void spendOne() {
            remaining--;
        }
    }
}

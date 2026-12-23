package io.github.heonny.clickhousedsl.validate;

/**
 * Stable machine-readable semantic validation code.
 */
public enum ValidationCode {
    /** Mixed aggregate and non-aggregate projections without grouping. */
    GROUP_BY_REQUIRED(
        ValidationClause.SELECT,
        "Aggregate and non-aggregate selections cannot be mixed without GROUP BY."
    ),
    /** Non-aggregate selections missing from the grouping set. */
    GROUP_BY_MISMATCH(
        ValidationClause.SELECT,
        "Every non-aggregate selection must also appear in GROUP BY."
    ),
    /** Aggregate expressions are not allowed inside PREWHERE. */
    AGGREGATE_NOT_ALLOWED_IN_PREWHERE(
        ValidationClause.PREWHERE,
        "PREWHERE cannot contain aggregate expressions."
    ),
    /** Aggregate expressions are not allowed inside WHERE. */
    AGGREGATE_NOT_ALLOWED_IN_WHERE(
        ValidationClause.WHERE,
        "WHERE cannot contain aggregate expressions."
    ),
    /** Window functions are not allowed inside PREWHERE. */
    WINDOW_FUNCTION_NOT_ALLOWED_IN_PREWHERE(
        ValidationClause.PREWHERE,
        "PREWHERE cannot contain window functions."
    ),
    /** Window functions are not allowed inside WHERE. */
    WINDOW_FUNCTION_NOT_ALLOWED_IN_WHERE(
        ValidationClause.WHERE,
        "WHERE cannot contain window functions."
    ),
    /** Join key types do not align across both sides of the join. */
    JOIN_KEY_TYPE_MISMATCH(
        ValidationClause.JOIN,
        "Join key types must match on both sides of the JOIN."
    ),
    /**
     * HAVING was declared without GROUP BY.
     *
     * @deprecated No longer reported, because ClickHouse accepts HAVING without GROUP BY.
     */
    @Deprecated
    HAVING_REQUIRES_GROUP_BY(
        ValidationClause.HAVING,
        "HAVING cannot be used without GROUP BY."
    ),
    /** Window functions are not allowed inside HAVING. */
    WINDOW_FUNCTION_NOT_ALLOWED_IN_HAVING(
        ValidationClause.HAVING,
        "HAVING cannot contain window functions."
    ),
    /** HAVING references a plain expression that is not part of the grouping set. */
    HAVING_EXPRESSION_NOT_GROUPED(
        ValidationClause.HAVING,
        "HAVING may reference plain expressions only when they also appear in GROUP BY."
    ),
    /** Window functions are not allowed inside GROUP BY. */
    WINDOW_FUNCTION_NOT_ALLOWED_IN_GROUP_BY(
        ValidationClause.GROUP_BY,
        "GROUP BY cannot contain window functions."
    ),
    /** UNION branches expose different numbers of selections. */
    UNION_SELECTION_COUNT_MISMATCH(
        ValidationClause.UNION,
        "UNION queries must select the same number of expressions."
    ),
    /** UNION branches expose incompatible types at the same ordinal position. */
    UNION_SELECTION_TYPE_MISMATCH(
        ValidationClause.UNION,
        "UNION queries must select types with a common ClickHouse type at each position."
    ),
    /** The same setting name was declared more than once. */
    DUPLICATE_SETTING_NAME(
        ValidationClause.SETTINGS,
        "Each ClickHouse setting name may appear only once per query."
    ),
    /** ARRAY JOIN received a non-array expression. */
    ARRAY_JOIN_REQUIRES_ARRAY_TYPE(
        ValidationClause.ARRAY_JOIN,
        "ARRAY JOIN requires an array-typed expression."
    ),
    /** SAMPLE ratio is outside {@code (0, 1]}. */
    SAMPLE_RATIO_OUT_OF_RANGE(
        ValidationClause.SAMPLE,
        "SAMPLE ratio must be in (0, 1]."
    ),
    /** LIMIT is zero or negative. */
    LIMIT_OUT_OF_RANGE(
        ValidationClause.LIMIT,
        "LIMIT must be positive."
    ),
    /** An expression tree is too deep to validate and render safely. The detail names its clause. */
    EXPRESSION_TOO_DEEP(
        ValidationClause.QUERY,
        "Expression nesting is too deep. Combine long condition lists with one allOf or anyOf call."
    ),
    /** Queries are nested too deeply through CTEs or UNION branches. */
    QUERY_NESTING_TOO_DEEP(
        ValidationClause.QUERY,
        "Queries are nested too deeply through CTEs or UNION branches."
    ),
    /** The query expands to too many nodes, usually because the same objects are reused repeatedly. */
    QUERY_TOO_LARGE(
        ValidationClause.QUERY,
        "The query is too large to validate and render safely."
    ),
    /** A UNION branch declares its own SETTINGS, which would apply to that branch only. */
    UNION_BRANCH_SETTINGS_NOT_ALLOWED(
        ValidationClause.SETTINGS,
        "UNION branches cannot declare SETTINGS. Declare them on the outer query so they apply to the whole UNION."
    ),
    /** A CTE declares a setting that ClickHouse does not apply, or does not apply reliably, there. */
    CTE_SETTING_NOT_APPLIED(
        ValidationClause.SETTINGS,
        "ClickHouse does not reliably apply this setting inside a CTE. Declare it on the outermost query."
    ),
    /** An aggregate function takes another aggregate function of the same query as its argument. */
    NESTED_AGGREGATE(
        ValidationClause.QUERY,
        "An aggregate function cannot contain another aggregate function. Compute the inner aggregate in a CTE."
    ),
    /** One alias names two different expressions in the same SELECT. */
    ALIAS_REDEFINED(
        ValidationClause.QUERY,
        "An alias can name only one expression in a query. Use a different alias for the other expression."
    );

    private final ValidationClause clause;
    private final String defaultMessage;

    ValidationCode(ValidationClause clause, String defaultMessage) {
        this.clause = clause;
        this.defaultMessage = defaultMessage;
    }

    /**
     * Returns the query clause associated with this code.
     *
     * @return validation clause
     */
    public ValidationClause clause() {
        return clause;
    }

    /**
     * Returns the default human-readable message.
     *
     * @return default message
     */
    public String defaultMessage() {
        return defaultMessage;
    }
}

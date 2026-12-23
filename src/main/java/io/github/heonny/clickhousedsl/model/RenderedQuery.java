package io.github.heonny.clickhousedsl.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Render result containing SQL text and positional parameters.
 */
public final class RenderedQuery {

    private final String sql;
    private final List<Object> parameters;

    /**
     * Creates a rendered query snapshot.
     *
     * @param sql rendered SQL
     * @param parameters ordered parameters
     */
    public RenderedQuery(String sql, List<Object> parameters) {
        this.sql = Objects.requireNonNull(sql, "sql");
        // List.copyOf rejects null elements, which are valid parameter values.
        this.parameters = Collections.unmodifiableList(
            new ArrayList<>(Objects.requireNonNull(parameters, "parameters"))
        );
    }

    /**
     * Returns the rendered SQL string.
     *
     * @return SQL string
     */
    public String sql() {
        return sql;
    }

    /**
     * Returns the ordered parameter list.
     *
     * @return ordered parameter list
     */
    public List<Object> parameters() {
        return parameters;
    }

    /**
     * Returns a debug-only SQL string with placeholders interpolated.
     *
     * <p>This method is intended for debugging only. Parameter values appear verbatim, so use
     * {@link #maskedDebugSql()} when the output may reach logs. Do not execute the returned string.
     *
     * @return SQL string with parameter values interpolated for debugging
     */
    public String debugSql() {
        return DebugSqlFormatter.format(sql, parameters);
    }

    /**
     * Returns a debug-only SQL string with every bound parameter value replaced by {@code ***}.
     *
     * <p>Use this instead of {@link #debugSql()} when the output may reach logs. Values inlined into
     * the SQL text as literals are part of {@link #sql()} and stay visible, so pass sensitive values
     * as parameters. Do not execute the returned string.
     *
     * @return SQL string with parameter values masked
     */
    public String maskedDebugSql() {
        return DebugSqlFormatter.formatMasked(sql, parameters);
    }
}

package io.github.heonny.clickhousedsl.executor.jdbc;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;

/**
 * Validation-first JDBC query fetcher with row mapping.
 *
 * <p>This class is intended for read paths where callers need typed rows rather than only an
 * execution report. Query validation still happens before any transport interaction.
 */
public final class JdbcQueryFetcher {

    private final DataSource dataSource;
    private final JdbcFetchOptions options;

    /**
     * Creates a JDBC query fetcher without a query timeout override.
     *
     * @param dataSource JDBC data source
     */
    public JdbcQueryFetcher(DataSource dataSource) {
        this(dataSource, (Integer) null);
    }

    /**
     * Creates a JDBC query fetcher with an optional query timeout.
     *
     * @param dataSource JDBC data source
     * @param queryTimeoutSeconds positive timeout in seconds, or {@code null}
     */
    public JdbcQueryFetcher(DataSource dataSource, Integer queryTimeoutSeconds) {
        this(Objects.requireNonNull(dataSource, "dataSource"), timeoutOnly(queryTimeoutSeconds));
    }

    private JdbcQueryFetcher(DataSource dataSource, JdbcFetchOptions options) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.options = Objects.requireNonNull(options, "options");
    }

    /**
     * Creates a JDBC query fetcher with the supplied read options.
     *
     * <p>This is a factory method because a public constructor overload would make existing
     * {@code new JdbcQueryFetcher(dataSource, null)} calls ambiguous.
     *
     * @param dataSource JDBC data source
     * @param options read options
     * @return configured fetcher
     */
    public static JdbcQueryFetcher withOptions(DataSource dataSource, JdbcFetchOptions options) {
        return new JdbcQueryFetcher(dataSource, options);
    }

    /**
     * Validates, renders, executes, and maps all rows of a query.
     *
     * <p>All mapped rows are held in memory. Use {@link #forEachRow(Query, RowHandler)} for results
     * that should not be collected.
     *
     * @param query typed query
     * @param rowMapper row mapper for the current result shape
     * @param <T> mapped row type
     * @return mapped rows
     * @throws QueryExecutionException when JDBC execution fails
     * @throws RowLimitExceededException when the result exceeds the maximum under
     *     {@link RowLimitPolicy#FAIL}
     */
    public <T> List<T> fetch(Query query, RowMapper<T> rowMapper) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(rowMapper, "rowMapper");

        List<T> rows = new ArrayList<>();
        readRows(query, (resultSet, rowNum) -> rows.add(rowMapper.mapRow(resultSet, rows.size())));
        return rows;
    }

    /**
     * Validates, renders, and executes a query, passing each row to a handler without collecting it.
     *
     * <p>JDBC resources are closed before this method returns, including when the handler throws.
     * Under {@link RowLimitPolicy#FAIL} the handler has already received the rows up to the maximum
     * by the time the exception is thrown.
     *
     * @param query typed query
     * @param rowHandler handler called once per row in result order
     * @throws QueryExecutionException when JDBC execution fails or the handler throws
     *     {@link SQLException}
     * @throws RowLimitExceededException when the result exceeds the maximum under
     *     {@link RowLimitPolicy#FAIL}
     */
    public void forEachRow(Query query, RowHandler rowHandler) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(rowHandler, "rowHandler");

        readRows(query, rowHandler);
    }

    /**
     * Returns the configured query timeout in seconds.
     *
     * @return query timeout or {@code null}
     */
    public Integer queryTimeoutSeconds() {
        return options.queryTimeoutSeconds();
    }

    /**
     * Returns the configured read options.
     *
     * @return read options
     */
    public JdbcFetchOptions options() {
        return options;
    }

    /**
     * Returns the configured JDBC data source.
     *
     * @return JDBC data source
     */
    public DataSource dataSource() {
        return dataSource;
    }

    private static JdbcFetchOptions timeoutOnly(Integer queryTimeoutSeconds) {
        JdbcFetchOptions.Builder builder = JdbcFetchOptions.builder();
        if (queryTimeoutSeconds != null) {
            builder.queryTimeoutSeconds(queryTimeoutSeconds);
        }
        return builder.build();
    }

    private void readRows(Query query, RowHandler rowHandler) {
        RenderedQuery renderedQuery = ClickHouseDsl.renderValidatedQuery(query);

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(renderedQuery.sql())) {
            EscapeProcessing.disable(statement, renderedQuery);
            applyOptions(statement);
            bindParameters(statement, renderedQuery);

            try (ResultSet resultSet = statement.executeQuery()) {
                long rowNum = 0;
                while (!isTruncatedAt(rowNum) && resultSet.next()) {
                    if (isAtMaximum(rowNum)) {
                        throw new RowLimitExceededException(options.maxRows(), renderedQuery);
                    }
                    rowHandler.handleRow(resultSet, rowNum);
                    rowNum++;
                }
            }
        } catch (SQLException exception) {
            throw new QueryExecutionException("JDBC query fetch failed.", exception, renderedQuery);
        }
    }

    private void applyOptions(PreparedStatement statement) throws SQLException {
        if (options.queryTimeoutSeconds() != null) {
            statement.setQueryTimeout(options.queryTimeoutSeconds());
        }
        if (options.maxRows() != null) {
            int rowsToDetectExcess = options.rowLimitPolicy() == RowLimitPolicy.FAIL ? 1 : 0;
            statement.setMaxRows(options.maxRows() + rowsToDetectExcess);
        }
        if (options.fetchSize() != null) {
            statement.setFetchSize(options.fetchSize());
        }
    }

    /**
     * Counts rows here so the maximum does not depend on how a driver implements {@code setMaxRows}.
     *
     * <p>JDBC drops excess rows silently, so {@link RowLimitPolicy#FAIL} needs this count in any case.
     */
    private boolean isAtMaximum(long deliveredRows) {
        return options.maxRows() != null && deliveredRows == options.maxRows();
    }

    private boolean isTruncatedAt(long deliveredRows) {
        return options.rowLimitPolicy() == RowLimitPolicy.TRUNCATE && isAtMaximum(deliveredRows);
    }

    private void bindParameters(PreparedStatement statement, RenderedQuery renderedQuery) throws SQLException {
        for (int index = 0; index < renderedQuery.parameters().size(); index++) {
            statement.setObject(index + 1, renderedQuery.parameters().get(index));
        }
    }
}

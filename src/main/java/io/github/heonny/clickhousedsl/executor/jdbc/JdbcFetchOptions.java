package io.github.heonny.clickhousedsl.executor.jdbc;

import java.util.Objects;

/**
 * Immutable read options for {@link JdbcQueryFetcher}.
 *
 * <p>Options that are not set leave the JDBC driver default untouched.
 *
 * <pre>{@code
 * JdbcFetchOptions options = JdbcFetchOptions.builder()
 *     .maxRows(10_000, RowLimitPolicy.FAIL)
 *     .fetchSize(1_000)
 *     .build();
 * }</pre>
 */
public final class JdbcFetchOptions {

    private final Integer queryTimeoutSeconds;
    private final Integer maxRows;
    private final RowLimitPolicy rowLimitPolicy;
    private final Integer fetchSize;

    private JdbcFetchOptions(Builder builder) {
        this.queryTimeoutSeconds = builder.queryTimeoutSeconds;
        this.maxRows = builder.maxRows;
        this.rowLimitPolicy = builder.rowLimitPolicy;
        this.fetchSize = builder.fetchSize;
    }

    /**
     * Creates a builder with no options set.
     *
     * @return new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns the query timeout in seconds.
     *
     * @return query timeout or {@code null}
     */
    public Integer queryTimeoutSeconds() {
        return queryTimeoutSeconds;
    }

    /**
     * Returns the maximum number of rows delivered to the caller.
     *
     * @return maximum row count or {@code null}
     */
    public Integer maxRows() {
        return maxRows;
    }

    /**
     * Returns the behavior for results larger than {@link #maxRows()}.
     *
     * @return row limit policy, or {@code null} when no maximum is set
     */
    public RowLimitPolicy rowLimitPolicy() {
        return rowLimitPolicy;
    }

    /**
     * Returns the fetch size hint passed to the JDBC driver.
     *
     * @return fetch size or {@code null}
     */
    public Integer fetchSize() {
        return fetchSize;
    }

    /**
     * Builder for {@link JdbcFetchOptions}.
     */
    public static final class Builder {

        private Integer queryTimeoutSeconds;
        private Integer maxRows;
        private RowLimitPolicy rowLimitPolicy;
        private Integer fetchSize;

        private Builder() {
        }

        /**
         * Sets the query timeout.
         *
         * @param queryTimeoutSeconds positive timeout in seconds
         * @return this builder
         * @throws IllegalArgumentException when the timeout is not positive
         */
        public Builder queryTimeoutSeconds(int queryTimeoutSeconds) {
            this.queryTimeoutSeconds = requirePositive(queryTimeoutSeconds, "queryTimeoutSeconds");
            return this;
        }

        /**
         * Sets the maximum number of rows and what to do when the result is larger.
         *
         * <p>{@link RowLimitPolicy#FAIL} reads one row past the maximum to detect the excess, so it
         * does not accept {@link Integer#MAX_VALUE}.
         *
         * <p>This bounds the rows delivered to the caller, not the work done by the server. A driver
         * may still drain the remaining response when the result set closes, so add {@code LIMIT} to
         * the query when the scan itself must stop early.
         *
         * @param maxRows positive maximum row count
         * @param rowLimitPolicy behavior for larger results
         * @return this builder
         * @throws IllegalArgumentException when the maximum is out of range for the policy
         * @throws NullPointerException when the policy is {@code null}
         */
        public Builder maxRows(int maxRows, RowLimitPolicy rowLimitPolicy) {
            requirePositive(maxRows, "maxRows");
            Objects.requireNonNull(rowLimitPolicy, "rowLimitPolicy");
            if (rowLimitPolicy == RowLimitPolicy.FAIL && maxRows == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("maxRows must be less than Integer.MAX_VALUE with RowLimitPolicy.FAIL");
            }
            this.maxRows = maxRows;
            this.rowLimitPolicy = rowLimitPolicy;
            return this;
        }

        /**
         * Sets the fetch size hint passed to the JDBC driver.
         *
         * <p>Drivers may ignore this hint, so it does not bound memory use by itself.
         *
         * @param fetchSize positive fetch size
         * @return this builder
         * @throws IllegalArgumentException when the fetch size is not positive
         */
        public Builder fetchSize(int fetchSize) {
            this.fetchSize = requirePositive(fetchSize, "fetchSize");
            return this;
        }

        /**
         * Builds the immutable options.
         *
         * @return fetch options
         */
        public JdbcFetchOptions build() {
            return new JdbcFetchOptions(this);
        }

        private static int requirePositive(int value, String name) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
            return value;
        }
    }
}

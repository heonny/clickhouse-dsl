package io.github.heonny.clickhousedsl.executor.jdbc;

/**
 * Decides what happens when a query produces more rows than the configured maximum.
 */
public enum RowLimitPolicy {

    /** Stops at the maximum and drops the remaining rows without telling the caller. */
    TRUNCATE,

    /** Throws {@link RowLimitExceededException} once a row beyond the maximum is read. */
    FAIL
}

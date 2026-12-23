package io.github.heonny.clickhousedsl.executor.jdbc;

import io.github.heonny.clickhousedsl.model.RenderedQuery;
import java.util.Objects;

/**
 * Signals that a query produced more rows than {@link RowLimitPolicy#FAIL} allows.
 *
 * <p>This is separate from {@link io.github.heonny.clickhousedsl.executor.QueryExecutionException}
 * because the transport succeeded and the caller's own limit stopped the read.
 */
public final class RowLimitExceededException extends RuntimeException {

    /** Configured maximum that the result exceeded. */
    private final int maxRows;

    /** Rendered query snapshot captured at the execution boundary. */
    private final RenderedQuery renderedQuery;

    /**
     * Creates a row limit exception.
     *
     * @param maxRows configured maximum that the result exceeded
     * @param renderedQuery rendered query snapshot that was being read
     */
    public RowLimitExceededException(int maxRows, RenderedQuery renderedQuery) {
        super("Query result exceeded the maximum of " + maxRows + " rows.");
        this.maxRows = maxRows;
        this.renderedQuery = Objects.requireNonNull(renderedQuery, "renderedQuery");
    }

    /**
     * Returns the configured maximum that the result exceeded.
     *
     * @return maximum row count
     */
    public int maxRows() {
        return maxRows;
    }

    /**
     * Returns the rendered query whose result exceeded the maximum.
     *
     * @return rendered query
     */
    public RenderedQuery renderedQuery() {
        return renderedQuery;
    }
}

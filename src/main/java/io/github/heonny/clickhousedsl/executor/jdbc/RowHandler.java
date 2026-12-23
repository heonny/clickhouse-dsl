package io.github.heonny.clickhousedsl.executor.jdbc;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Consumes JDBC result rows one at a time without collecting them.
 */
@FunctionalInterface
public interface RowHandler {

    /**
     * Handles the current row of the supplied {@link ResultSet}.
     *
     * <p>The result set is closed when the fetch ends, so implementations must copy the values they
     * need and must not move the cursor.
     *
     * @param resultSet current JDBC result set row
     * @param rowNum zero-based row number
     * @throws SQLException when JDBC column access fails
     */
    void handleRow(ResultSet resultSet, long rowNum) throws SQLException;
}

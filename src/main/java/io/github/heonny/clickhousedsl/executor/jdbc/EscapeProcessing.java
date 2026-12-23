package io.github.heonny.clickhousedsl.executor.jdbc;

import io.github.heonny.clickhousedsl.model.RenderedQuery;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Arrays;
import java.util.Collection;

/**
 * Turns off JDBC escape processing, which can rewrite text values.
 *
 * <p>clickhouse-jdbc 0.9.9 sends the string {@code {fn admin}} as {@code admin}.
 */
final class EscapeProcessing {

    private EscapeProcessing() {
    }

    /**
     * Disables escape processing for the statement.
     *
     * <p>Every escape starts with a brace. A driver without this feature may therefore still run a
     * query that has none, and any other query fails instead of sending a value that might change.
     */
    static void disable(PreparedStatement statement, RenderedQuery query) throws SQLException {
        try {
            statement.setEscapeProcessing(false);
        } catch (SQLFeatureNotSupportedException exception) {
            if (query.sql().contains("{") || containsBrace(query.parameters())) {
                throw exception;
            }
        }
    }

    private static boolean containsBrace(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.stream().anyMatch(EscapeProcessing::containsBrace);
        }
        if (value instanceof Object[] array) {
            return containsBrace(Arrays.asList(array));
        }
        return value instanceof String string && string.contains("{");
    }
}

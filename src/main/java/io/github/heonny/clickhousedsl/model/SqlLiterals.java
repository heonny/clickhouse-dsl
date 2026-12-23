package io.github.heonny.clickhousedsl.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Quoting rules shared by inline literals and debug SQL.
 */
final class SqlLiterals {

    private static final DateTimeFormatter LOCAL_DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter LOCAL_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private SqlLiterals() {
    }

    static String quote(String value) {
        // Backslashes go first so the escapes added below are not escaped again.
        // Raw newlines must not survive: pretty rendering indents nested SQL after every newline.
        String escaped = value
            .replace("\\", "\\\\")
            .replace("'", "''")
            .replace("\n", "\\n")
            .replace("\0", "\\0");
        return "'" + escaped + "'";
    }

    static String quote(LocalDate value) {
        return quote(LOCAL_DATE_FORMATTER.format(value));
    }

    static String quote(LocalDateTime value) {
        return quote(LOCAL_DATE_TIME_FORMATTER.format(value));
    }
}

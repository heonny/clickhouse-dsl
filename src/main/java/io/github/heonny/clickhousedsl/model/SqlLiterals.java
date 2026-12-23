package io.github.heonny.clickhousedsl.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;

/**
 * Quoting rules shared by inline literals and debug SQL.
 */
final class SqlLiterals {

    private static final DateTimeFormatter LOCAL_DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter LOCAL_TIME_FORMATTER = new DateTimeFormatterBuilder()
        .appendPattern("HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter(Locale.ROOT);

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
        requireFourDigitYear(value.getYear());
        return quote(LOCAL_DATE_FORMATTER.format(value));
    }

    static String format(LocalDateTime value) {
        return LOCAL_DATE_FORMATTER.format(value) + " " + format(value.toLocalTime());
    }

    static String format(LocalTime value) {
        return LOCAL_TIME_FORMATTER.format(value);
    }

    /** An unpaired surrogate has no UTF-8 form, so the encoder would send a question mark instead. */
    static String requireEncodable(String value) {
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (!Character.isSurrogate(current)) {
                continue;
            }
            boolean paired = Character.isHighSurrogate(current)
                && index + 1 < value.length() && Character.isLowSurrogate(value.charAt(index + 1));
            if (!paired) {
                throw new IllegalArgumentException("Text must not contain an unpaired surrogate, found one at index " + index);
            }
            index++;
        }
        return value;
    }

    static void requireFourDigitYear(int year) {
        if (year < 0 || year > 9999) {
            throw new IllegalArgumentException("Dates must have a year from 0 to 9999, but the year is " + year);
        }
    }
}

package io.github.heonny.clickhousedsl.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Function;

/**
 * Internal formatter for debug-only SQL interpolation.
 */
final class DebugSqlFormatter {

    private static final String MASK = "***";

    private DebugSqlFormatter() {
    }

    static String format(String sql, List<Object> parameters) {
        return interpolate(sql, parameters, DebugSqlFormatter::formatValue);
    }

    static String formatMasked(String sql, List<Object> parameters) {
        return interpolate(sql, parameters, value -> MASK);
    }

    private static String interpolate(String sql, List<Object> parameters, Function<Object, String> formatter) {
        StringBuilder result = new StringBuilder(sql.length() + (parameters.size() * 8));
        int parameterIndex = 0;
        boolean inStringLiteral = false;

        for (int index = 0; index < sql.length(); index++) {
            char current = sql.charAt(index);

            if (inStringLiteral && current == '\\' && index + 1 < sql.length()) {
                result.append(current).append(sql.charAt(index + 1));
                index++;
                continue;
            }

            if (current == '\'') {
                result.append(current);
                if (inStringLiteral && index + 1 < sql.length() && sql.charAt(index + 1) == '\'') {
                    result.append(sql.charAt(index + 1));
                    index++;
                    continue;
                }
                inStringLiteral = !inStringLiteral;
                continue;
            }

            if (current == '?' && !inStringLiteral) {
                if (parameterIndex >= parameters.size()) {
                    throw new IllegalStateException("Not enough parameters to render debug SQL");
                }
                result.append(formatter.apply(parameters.get(parameterIndex++)));
                continue;
            }

            result.append(current);
        }

        if (parameterIndex != parameters.size()) {
            throw new IllegalStateException("Too many parameters to render debug SQL");
        }

        return result.toString();
    }

    private static String formatValue(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof String string) {
            return SqlLiterals.quote(string);
        }
        if (value instanceof Character character) {
            return SqlLiterals.quote(character.toString());
        }
        if (value instanceof Boolean bool) {
            return bool ? "1" : "0";
        }
        if (value instanceof Number) {
            return String.valueOf(value);
        }
        if (value instanceof LocalDate localDate) {
            return SqlLiterals.quote(localDate);
        }
        if (value instanceof LocalDateTime localDateTime) {
            return SqlLiterals.quote(localDateTime);
        }
        return SqlLiterals.quote(String.valueOf(value));
    }
}

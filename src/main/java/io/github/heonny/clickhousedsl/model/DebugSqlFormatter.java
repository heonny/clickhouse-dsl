package io.github.heonny.clickhousedsl.model;

import java.lang.reflect.Array;
import java.math.BigInteger;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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

    /** Writes a value the way clickhouse-jdbc sends it. */
    private static String formatValue(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean bool) {
            return bool ? "1" : "0";
        }
        if (value instanceof Number) {
            return String.valueOf(value);
        }
        if (value instanceof byte[] bytes) {
            return bytes.length == 0 ? "''" : "unhex('" + HexFormat.of().withUpperCase().formatHex(bytes) + "')";
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(DebugSqlFormatter::formatValue).collect(Collectors.joining(", ", "[", "]"));
        }
        if (value.getClass().isArray()) {
            return IntStream.range(0, Array.getLength(value)).mapToObj(index -> formatValue(Array.get(value, index)))
                .collect(Collectors.joining(", ", "[", "]"));
        }
        if (value instanceof Instant instant) {
            return formatInstant(instant);
        }
        if (value instanceof OffsetDateTime dateTime) {
            return formatInstant(dateTime.toInstant());
        }
        if (value instanceof ZonedDateTime dateTime) {
            return formatInstant(dateTime.toInstant());
        }
        return SqlLiterals.quote(formatText(value));
    }

    private static String formatText(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return SqlLiterals.format(dateTime);
        }
        if (value instanceof LocalTime time) {
            return SqlLiterals.format(time);
        }
        if (value instanceof Duration duration) {
            Duration size = duration.abs();
            return String.format(
                Locale.ROOT, "%s%d:%02d:%02d.%09d",
                duration.isNegative() ? "-" : "", size.toHours(), size.toMinutesPart(), size.toSecondsPart(), size.toNanosPart());
        }
        if (value instanceof InetAddress address) {
            return address.getHostAddress();
        }
        return String.valueOf(value);
    }

    private static String formatInstant(Instant instant) {
        BigInteger nanoseconds = BigInteger.valueOf(instant.getEpochSecond())
            .multiply(BigInteger.valueOf(1_000_000_000L)).add(BigInteger.valueOf(instant.getNano()));
        return "fromUnixTimestamp64Nano(" + nanoseconds + ")";
    }
}

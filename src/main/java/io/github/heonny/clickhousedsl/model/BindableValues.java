package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Checks and copies values that a JDBC driver writes into SQL.
 */
final class BindableValues {

    // clickhouse-jdbc writes the toString() of a type it does not know into the SQL without quotes.
    // Matched by exact class because subclasses of the non-final types can override toString().
    private static final Set<Class<?>> SCALAR_TYPES = Set.of(
        String.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class,
        UUID.class, LocalDate.class, LocalTime.class, LocalDateTime.class,
        Instant.class, OffsetDateTime.class, ZonedDateTime.class, Year.class,
        Duration.class, java.sql.Date.class, Time.class, Timestamp.class,
        Inet4Address.class, Inet6Address.class
    );

    // clickhouse-jdbc sends an instant as Int64 nanoseconds, and ClickHouse wraps around past that range.
    // The driver also drops the fraction in the partial second before MIN_INSTANT.
    private static final Instant MIN_INSTANT = Instant.ofEpochSecond(Long.MIN_VALUE / 1_000_000_000L);
    private static final Instant MAX_INSTANT = Instant.ofEpochSecond(0, Long.MAX_VALUE);

    private BindableValues() {
    }

    /**
     * Returns an unmodifiable copy that a driver binds without changing the value.
     *
     * <p>{@link Timestamp} becomes {@link LocalDateTime}. A driver moves that type from the JVM time
     * zone to UTC, so it also needs {@link WallClockTime}.
     */
    static Object copy(Object value) {
        return copy(value, 0, new ContainerLimits());
    }

    private static Object copy(Object value, int depth, ContainerLimits limits) {
        if (value == null) {
            return null;
        }
        if (SCALAR_TYPES.contains(value.getClass())) {
            return copyScalar(value);
        }
        if (value instanceof List<?> list) {
            return Collections.unmodifiableList(copyElements(list, new ArrayList<>(), depth, limits));
        }
        if (value instanceof Set<?> set) {
            return Collections.unmodifiableSet(copyElements(set, new LinkedHashSet<>(), depth, limits));
        }
        if (value instanceof Object[] array) {
            limits.enter(depth);
            limits.addElements(array.length);
            Object[] copy = new Object[array.length];
            for (int index = 0; index < array.length; index++) {
                copy[index] = copy(array[index], depth + 1, limits);
            }
            return copy;
        }
        return copyPrimitiveArray(value, limits);
    }

    private static <C extends Collection<Object>> C copyElements(Collection<?> source, C target, int depth, ContainerLimits limits) {
        limits.enter(depth);
        for (Object element : source) {
            limits.addElements(1);
            target.add(copy(element, depth + 1, limits));
        }
        return target;
    }

    /** Checks a value of a supported type and replaces it where a driver would change it. */
    static Object copyScalar(Object value) {
        if (value instanceof BigDecimal decimal) {
            PlainNumbers.requireExact(decimal);
        }
        if (value instanceof BigInteger integer) {
            PlainNumbers.requireExact(integer);
        }
        if (value instanceof String string) {
            return SqlLiterals.requireEncodable(string);
        }
        if (value instanceof LocalDateTime dateTime) {
            WallClockTime.requireRange(dateTime);
        }
        if (value instanceof java.sql.Date date) {
            requireFourDigitYear(date);
        }
        if (value instanceof Time time) {
            return withMilliseconds(time);
        }
        if (value instanceof Timestamp timestamp) {
            requireFourDigitYear(timestamp);
            LocalDateTime dateTime = timestamp.toLocalDateTime();
            WallClockTime.requireRange(dateTime);
            return dateTime;
        }
        if (value instanceof LocalDate date) {
            SqlLiterals.requireFourDigitYear(date.getYear());
        }
        if (value instanceof Year year) {
            return year.getValue();
        }
        if (value instanceof Instant instant) {
            requireNanosecondRange(instant);
        }
        if (value instanceof OffsetDateTime dateTime) {
            requireNanosecondRange(dateTime.toInstant());
        }
        if (value instanceof ZonedDateTime dateTime) {
            requireNanosecondRange(dateTime.toInstant());
        }
        return value;
    }

    /** Reads the era too, which toLocalDate() and toLocalDateTime() drop. */
    private static void requireFourDigitYear(java.util.Date date) {
        GregorianCalendar calendar = new GregorianCalendar();
        calendar.setTime(date);
        int year = calendar.get(Calendar.YEAR);
        SqlLiterals.requireFourDigitYear(calendar.get(Calendar.ERA) == GregorianCalendar.BC ? 1 - year : year);
    }

    /** The text of a Time has whole seconds only. */
    private static Object withMilliseconds(Time time) {
        long milliseconds = Math.floorMod(time.getTime(), 1_000L);
        return milliseconds == 0 ? time : time.toLocalTime().plusNanos(milliseconds * 1_000_000L);
    }

    private static void requireNanosecondRange(Instant instant) {
        if (instant.isBefore(MIN_INSTANT) || instant.isAfter(MAX_INSTANT)) {
            throw new IllegalArgumentException(
                "Instants must fit DateTime64(9), from " + MIN_INSTANT + " to " + MAX_INSTANT
                    + "; use LocalDateTime for a later wall clock time");
        }
    }

    private static Object copyPrimitiveArray(Object value, ContainerLimits limits) {
        if (value instanceof byte[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof short[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof int[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof long[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof float[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof double[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        if (value instanceof boolean[] array) {
            limits.addPrimitiveArray(array, array.length);
            return array.clone();
        }
        throw new IllegalArgumentException("Unsupported parameter type: " + value.getClass().getName() + replacementHint(value));
    }

    static String literalHint(Object value) {
        return SCALAR_TYPES.contains(value.getClass()) ? "; pass it to param() instead" : replacementHint(value);
    }

    private static String replacementHint(Object value) {
        if (value instanceof Enum<?>) {
            return "; pass name() or the stored number";
        }
        if (value instanceof Character || value instanceof char[] || value instanceof CharSequence) {
            return "; pass a String";
        }
        if (value instanceof Number) {
            return "; pass the number it holds as a Long, Double, BigInteger, or BigDecimal";
        }
        if (value instanceof java.util.Date || value instanceof Calendar) {
            return "; pass toInstant()";
        }
        if (value instanceof YearMonth) {
            return "; pass a LocalDate or a String";
        }
        if (value instanceof OffsetTime) {
            return "; pass a LocalTime";
        }
        if (value instanceof Optional<?>) {
            return "; pass the value it holds or null";
        }
        if (value instanceof Iterable<?> && !(value instanceof java.nio.file.Path)) {
            return "; pass a List";
        }
        if (value instanceof Map<?, ?>) {
            return "; pass its keys and values as separate lists";
        }
        return "; pass a String, a number, or a java.time value taken from it";
    }
}

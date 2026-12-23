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
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Shared rendering context that owns parameter collection.
 *
 * <p>Parameters may be {@code null}, {@link String}, {@link Boolean}, boxed integer and
 * floating-point numbers, {@link BigDecimal}, {@link BigInteger}, {@link UUID}, {@link LocalDate},
 * {@link LocalTime}, {@link LocalDateTime}, {@link Instant}, {@link OffsetDateTime},
 * {@link ZonedDateTime}, {@link Duration}, {@link java.sql.Date}, {@link Time}, {@link Timestamp},
 * {@link Inet4Address}, {@link Inet6Address}, or a {@link List}, {@link Set}, or array of those
 * values. {@code char[]} is not supported.
 */
public final class RenderContext {

    // clickhouse-jdbc writes the toString() of a type it does not know into the SQL without quotes.
    // Matched by exact class because subclasses of the non-final types can override toString().
    private static final Set<Class<?>> BINDABLE_SCALAR_TYPES = Set.of(
        String.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class,
        UUID.class, LocalDate.class, LocalTime.class, LocalDateTime.class,
        Instant.class, OffsetDateTime.class, ZonedDateTime.class,
        Duration.class, java.sql.Date.class, Time.class, Timestamp.class,
        Inet4Address.class, Inet6Address.class
    );

    private static final int MAX_CONTAINER_DEPTH = 100;

    private final List<Object> parameters = new ArrayList<>();

    /**
     * Adds a parameter and returns the placeholder token.
     *
     * <p>Lists, sets, and arrays are copied, so later changes to them do not affect the parameter.
     *
     * @param value parameter value
     * @return placeholder token
     * @throws IllegalArgumentException if the value or a nested element has an unsupported type
     */
    public String addParameter(Object value) {
        parameters.add(copyBindable(value));
        return "?";
    }

    static Object copyBindable(Object value) {
        return copyBindable(value, 0);
    }

    static void requireContainerDepth(int depth) {
        if (depth >= MAX_CONTAINER_DEPTH) {
            throw new IllegalArgumentException(
                "Containers must not nest deeper than " + MAX_CONTAINER_DEPTH + " levels or contain themselves");
        }
    }

    private static Object copyBindable(Object value, int depth) {
        if (value == null || BINDABLE_SCALAR_TYPES.contains(value.getClass())) {
            return value;
        }
        if (value instanceof List<?> list) {
            requireContainerDepth(depth);
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(copyBindable(element, depth + 1));
            }
            return Collections.unmodifiableList(copy);
        }
        if (value instanceof Set<?> set) {
            requireContainerDepth(depth);
            Set<Object> copy = new LinkedHashSet<>();
            for (Object element : set) {
                copy.add(copyBindable(element, depth + 1));
            }
            return Collections.unmodifiableSet(copy);
        }
        if (value instanceof Object[] array) {
            requireContainerDepth(depth);
            Object[] copy = new Object[array.length];
            for (int index = 0; index < array.length; index++) {
                copy[index] = copyBindable(array[index], depth + 1);
            }
            return copy;
        }
        return copyPrimitiveArray(value);
    }

    private static Object copyPrimitiveArray(Object value) {
        if (value instanceof byte[] array) {
            return array.clone();
        }
        if (value instanceof short[] array) {
            return array.clone();
        }
        if (value instanceof int[] array) {
            return array.clone();
        }
        if (value instanceof long[] array) {
            return array.clone();
        }
        if (value instanceof float[] array) {
            return array.clone();
        }
        if (value instanceof double[] array) {
            return array.clone();
        }
        if (value instanceof boolean[] array) {
            return array.clone();
        }
        throw new IllegalArgumentException(
            "Unsupported parameter type: " + value.getClass().getName() + bindingHint(value));
    }

    private static String bindingHint(Object value) {
        if (value instanceof Enum<?>) {
            return "; bind name() or the stored number explicitly";
        }
        if (value instanceof Character || value instanceof char[]) {
            return "; bind a String instead";
        }
        return "";
    }

    /**
     * Returns collected parameters in insertion order.
     *
     * @return immutable parameter list
     */
    public List<Object> parameters() {
        return Collections.unmodifiableList(parameters);
    }
}

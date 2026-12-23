package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Inline literal expression.
 *
 * <p>Supported values are {@code null}, {@link String}, {@link Character}, {@link Boolean},
 * {@link Byte}, {@link Short}, {@link Integer}, {@link Long}, {@link Float}, {@link Double},
 * {@link BigDecimal}, {@link BigInteger}, {@link LocalDate}, and {@link LocalDateTime}.
 * {@link LocalDateTime} values render with second precision. A {@link List} or {@link Set} of
 * supported values renders as an array literal and may be nested.
 *
 * @param <T> literal type
 */
public final class LiteralExpression<T> implements Expression<T> {

    // Matched by exact class: BigDecimal and BigInteger subclasses can override toString() with raw SQL.
    private static final Set<Class<?>> SCALAR_TYPES = Set.of(
        String.class, Character.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class,
        LocalDate.class, LocalDateTime.class
    );

    private final Object value;
    private final Class<T> type;

    /**
     * Creates a literal expression.
     *
     * @param value literal value
     * @param type literal type
     * @throws IllegalArgumentException if the value or a nested element has an unsupported type
     */
    public LiteralExpression(T value, Class<T> type) {
        this.type = Objects.requireNonNull(type, "type");
        this.value = copyRenderable(value, 0);
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
        return renderValue(value);
    }

    private static Object copyRenderable(Object value, int depth) {
        if (value == null || SCALAR_TYPES.contains(value.getClass())) {
            return value;
        }
        if (value instanceof List<?> || value instanceof Set<?>) {
            RenderContext.requireContainerDepth(depth);
            List<Object> copy = new ArrayList<>();
            for (Object element : (Collection<?>) value) {
                copy.add(copyRenderable(element, depth + 1));
            }
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("Unsupported literal type: " + value.getClass().getName());
    }

    private static String renderValue(Object value) {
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
        if (value instanceof LocalDate localDate) {
            return SqlLiterals.quote(localDate);
        }
        if (value instanceof LocalDateTime localDateTime) {
            return SqlLiterals.quote(localDateTime);
        }
        if (value instanceof Float || value instanceof Double) {
            return renderFloatingPoint(((Number) value).doubleValue(), value.toString());
        }
        if (value instanceof List<?> list) {
            return list.stream().map(LiteralExpression::renderValue).collect(Collectors.joining(", ", "[", "]"));
        }
        return value.toString();
    }

    private static String renderFloatingPoint(double number, String finiteText) {
        if (Double.isNaN(number)) {
            return "nan";
        }
        if (Double.isInfinite(number)) {
            return number > 0 ? "inf" : "-inf";
        }
        return finiteText;
    }
}

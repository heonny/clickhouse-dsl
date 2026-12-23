package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/**
 * Inline literal expression.
 *
 * <p>Supported values are {@code null}, {@link String}, {@link Character}, {@link Boolean},
 * {@link Byte}, {@link Short}, {@link Integer}, {@link Long}, {@link Float}, {@link Double},
 * {@link BigDecimal}, {@link BigInteger}, {@link LocalDate}, and {@link LocalDateTime}.
 * {@link LocalDateTime} values render with second precision.
 *
 * @param <T> literal type
 */
public final class LiteralExpression<T> implements Expression<T> {

    // Matched by exact class: BigDecimal and BigInteger subclasses can override toString() with raw SQL.
    private static final Set<Class<?>> SUPPORTED_TYPES = Set.of(
        String.class, Character.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class,
        LocalDate.class, LocalDateTime.class
    );

    private final T value;
    private final Class<T> type;

    /**
     * Creates a literal expression.
     *
     * @param value literal value
     * @param type literal type
     * @throws IllegalArgumentException if the value's class is not supported
     */
    public LiteralExpression(T value, Class<T> type) {
        this.type = Objects.requireNonNull(type, "type");
        if (value != null && !SUPPORTED_TYPES.contains(value.getClass())) {
            throw new IllegalArgumentException("Unsupported literal type: " + value.getClass().getName());
        }
        this.value = value;
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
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

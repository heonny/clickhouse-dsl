package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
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
 * {@link BigDecimal}, {@link BigInteger}, {@link Year}, {@link LocalDate}, and
 * {@link LocalDateTime}. A {@link List} or {@link Set} of supported values renders as an array
 * literal and may be nested.
 *
 * <p>{@link LocalDateTime} renders as {@code toDateTime64('...', 9)}, which ClickHouse reads in the
 * session time zone. A {@link BigDecimal} or {@link BigInteger} renders as plain digits, and is
 * rejected if ClickHouse cannot keep them; {@link TypedNumberExpression} takes such a number.
 *
 * @param <T> literal type
 */
public final class LiteralExpression<T> implements Expression<T> {

    // Matched by exact class: BigDecimal and BigInteger subclasses can override toString() with raw SQL.
    private static final Set<Class<?>> SCALAR_TYPES = Set.of(
        String.class, Character.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class,
        Year.class, LocalDate.class, LocalDateTime.class
    );

    private final Object value;
    private final WallClockTime time;
    private final Class<T> type;

    /**
     * Creates a literal expression.
     *
     * @param value literal value
     * @param type literal type
     * @throws IllegalArgumentException if the value or a nested element has an unsupported type or
     *     cannot reach the server unchanged
     */
    public LiteralExpression(T value, Class<T> type) {
        this.type = Objects.requireNonNull(type, "type");
        this.value = copyRenderable(value, 0, new ContainerLimits());
        this.time = WallClockTime.of(this.value);
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
        return time == null ? renderValue(value) : time.render(renderValue(time.text()));
    }

    private static Object copyRenderable(Object value, int depth, ContainerLimits limits) {
        if (value == null) {
            return null;
        }
        if (SCALAR_TYPES.contains(value.getClass())) {
            return copyScalar(value);
        }
        if (value instanceof List<?> || value instanceof Set<?>) {
            limits.enter(depth);
            List<Object> copy = new ArrayList<>();
            for (Object element : (Collection<?>) value) {
                limits.addElements(1);
                copy.add(copyRenderable(element, depth + 1, limits));
            }
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException(
            "Unsupported literal type: " + value.getClass().getName() + BindableValues.literalHint(value));
    }

    private static Object copyScalar(Object value) {
        if (value instanceof Character character) {
            SqlLiterals.requireEncodable(character.toString());
            return character;
        }
        return BindableValues.copyScalar(value);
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

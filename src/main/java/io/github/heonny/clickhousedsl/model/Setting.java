package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;
import java.util.Set;

/**
 * ClickHouse {@code SETTINGS} entry.
 */
public final class Setting {

    private static final Set<Class<?>> SUPPORTED_VALUE_TYPES = Set.of(
        String.class, Boolean.class,
        Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class
    );

    private final Identifier name;
    private final Object value;

    private Setting(Identifier name, Object value) {
        this.name = Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        if (!SUPPORTED_VALUE_TYPES.contains(value.getClass())) {
            throw new IllegalArgumentException(
                "Unsupported setting value type for " + name.value() + ": " + value.getClass().getName());
        }
        this.value = BindableValues.copyScalar(value);
    }

    /**
     * Creates a setting from a validated identifier and value.
     *
     * @param name setting name
     * @param value string, boolean, or number
     * @return setting
     * @throws IllegalArgumentException if the value has another type, or is a {@link BigDecimal} or
     *     {@link BigInteger} with more digits than ClickHouse keeps in a plain number
     */
    public static Setting of(String name, Object value) {
        return new Setting(Identifier.of(name), value);
    }

    /**
     * Returns the setting identifier.
     *
     * @return setting identifier
     */
    public Identifier name() {
        return name;
    }

    /**
     * Returns the setting value.
     *
     * @return setting value
     */
    public Object value() {
        return value;
    }
}

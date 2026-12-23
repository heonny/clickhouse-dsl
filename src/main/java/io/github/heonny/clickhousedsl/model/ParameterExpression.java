package io.github.heonny.clickhousedsl.model;

import java.util.Objects;

/**
 * Placeholder-backed runtime parameter.
 *
 * @param <T> parameter type
 */
public final class ParameterExpression<T> implements Expression<T> {

    private final T value;
    private final Class<T> type;

    ParameterExpression(T value, Class<T> type) {
        this.type = Objects.requireNonNull(type, "type");
        // Fails at the call site; rendering checks again because containers can change in between.
        new RenderContext().addParameter(value);
        this.value = value;
    }

    /**
     * Returns the stored runtime value.
     *
     * @return parameter value
     */
    public T value() {
        return value;
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
        return context.addParameter(value);
    }
}

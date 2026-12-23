package io.github.heonny.clickhousedsl.model;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Expression representing a ClickHouse aggregate state function such as {@code sumState(...)}.
 *
 * @param <T> merged value type associated with the state
 */
public final class AggregateStateExpression<T> implements Expression<AggregateState<T>> {

    private final Function<RenderContext, String> renderer;
    private final List<Expression<?>> arguments;
    private final Class<T> valueType;

    AggregateStateExpression(Function<RenderContext, String> renderer, Class<T> valueType) {
        this(renderer, List.of(), valueType);
    }

    AggregateStateExpression(Function<RenderContext, String> renderer, List<Expression<?>> arguments, Class<T> valueType) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        this.valueType = Objects.requireNonNull(valueType, "valueType");
    }

    @Override
    @SuppressWarnings("unchecked")
    public Class<AggregateState<T>> type() {
        return (Class<AggregateState<T>>) (Class<?>) AggregateState.class;
    }

    /**
     * Returns the merged value type associated with this state.
     *
     * @return merged value type
     */
    public Class<T> valueType() {
        return valueType;
    }

    /**
     * Returns the expressions passed to the aggregate function.
     *
     * @return immutable argument list, empty when the function takes no arguments
     */
    public List<Expression<?>> arguments() {
        return arguments;
    }

    @Override
    public String render(RenderContext context) {
        return renderer.apply(context);
    }

    @Override
    public boolean aggregate() {
        return true;
    }
}

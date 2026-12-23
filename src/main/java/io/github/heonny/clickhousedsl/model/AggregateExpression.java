package io.github.heonny.clickhousedsl.model;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Aggregate expression node such as {@code count()} or {@code sum(...)}.
 *
 * @param <T> aggregate result type
 */
public final class AggregateExpression<T> implements Expression<T> {

    private final Function<RenderContext, String> renderer;
    private final List<Expression<?>> arguments;
    private final Class<T> type;

    AggregateExpression(String sql, Class<T> type) {
        this(context -> sql, type);
    }

    AggregateExpression(Function<RenderContext, String> renderer, Class<T> type) {
        this(renderer, List.of(), type);
    }

    AggregateExpression(Function<RenderContext, String> renderer, List<Expression<?>> arguments, Class<T> type) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        this.type = Objects.requireNonNull(type, "type");
    }

    @Override
    public Class<T> type() {
        return type;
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

    public ComparisonExpression eq(Expression<T> other) {
        return new ComparisonExpression(this, ComparisonOperator.EQ, other);
    }

    public ComparisonExpression gt(Expression<T> other) {
        return new ComparisonExpression(this, ComparisonOperator.GT, other);
    }

    /**
     * Creates a windowed version of this aggregate.
     *
     * @param windowSpec window specification used in the {@code OVER (...)} clause
     * @return window function expression
     */
    public WindowFunctionExpression<T> over(WindowSpec windowSpec) {
        return new WindowFunctionExpression<>(this::render, arguments, windowSpec, type);
    }
}

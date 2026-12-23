package io.github.heonny.clickhousedsl.model;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Expression representing {@code <function> OVER (...)}.
 *
 * @param <T> result type
 */
public final class WindowFunctionExpression<T> implements Expression<T> {

    private final Function<RenderContext, String> baseRenderer;
    private final List<Expression<?>> arguments;
    private final WindowSpec windowSpec;
    private final Class<T> type;

    WindowFunctionExpression(Function<RenderContext, String> baseRenderer, WindowSpec windowSpec, Class<T> type) {
        this(baseRenderer, List.of(), windowSpec, type);
    }

    WindowFunctionExpression(
        Function<RenderContext, String> baseRenderer,
        List<Expression<?>> arguments,
        WindowSpec windowSpec,
        Class<T> type
    ) {
        this.baseRenderer = Objects.requireNonNull(baseRenderer, "baseRenderer");
        this.arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        this.windowSpec = Objects.requireNonNull(windowSpec, "windowSpec");
        this.type = Objects.requireNonNull(type, "type");
    }

    @Override
    public Class<T> type() {
        return type;
    }

    /**
     * Returns the window specification used for rendering.
     *
     * @return window spec
     */
    public WindowSpec windowSpec() {
        return windowSpec;
    }

    /**
     * Returns the expressions passed to the window function.
     *
     * @return immutable argument list, empty when the function takes no arguments
     */
    public List<Expression<?>> arguments() {
        return arguments;
    }

    @Override
    public String render(RenderContext context) {
        return baseRenderer.apply(context) + " OVER (" + windowSpec.render(context) + ")";
    }
}

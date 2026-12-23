package io.github.heonny.clickhousedsl.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Function call expression, optionally marked as aggregate-aware.
 *
 * <p>Only plain function names are accepted so callers cannot inject raw SQL through the name.
 *
 * @param <T> result type
 */
public final class FunctionExpression<T> implements Expression<T> {

    private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final String name;
    private final List<Expression<?>> arguments;
    private final Class<T> type;
    private final boolean aggregate;

    /**
     * Creates a function expression.
     *
     * @param name function name
     * @param arguments ordered function arguments
     * @param type result type
     * @param aggregate whether the function is aggregate-aware
     * @throws IllegalArgumentException if {@code name} is not a plain function name
     */
    public FunctionExpression(String name, List<Expression<?>> arguments, Class<T> type, boolean aggregate) {
        this.name = requirePlainName(name);
        this.arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        this.type = Objects.requireNonNull(type, "type");
        this.aggregate = aggregate;
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
        StringBuilder builder = new StringBuilder(name).append('(');
        for (int i = 0; i < arguments.size(); i++) {
            builder.append(arguments.get(i).render(context));
            if (i + 1 < arguments.size()) {
                builder.append(", ");
            }
        }
        builder.append(')');
        return builder.toString();
    }

    @Override
    public boolean aggregate() {
        return aggregate;
    }

    /**
     * Returns the ordered function arguments.
     *
     * @return function arguments
     */
    public List<Expression<?>> arguments() {
        return arguments;
    }

    /**
     * Convenience factory for vararg arguments.
     *
     * @param name function name
     * @param type result type
     * @param aggregate whether the function should be treated as aggregate-aware
     * @param arguments ordered function arguments
     * @param <T> result type
     * @return function expression
     * @throws IllegalArgumentException if {@code name} is not a plain function name
     */
    public static <T> FunctionExpression<T> of(String name, Class<T> type, boolean aggregate, Expression<?>... arguments) {
        Objects.requireNonNull(arguments, "arguments");
        List<Expression<?>> items = new ArrayList<>();
        java.util.Collections.addAll(items, arguments);
        for (Expression<?> argument : items) {
            Objects.requireNonNull(argument, "arguments must not contain null");
        }
        return new FunctionExpression<>(name, items, type, aggregate);
    }

    private static String requirePlainName(String name) {
        Objects.requireNonNull(name, "name");
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("Unsafe function name: " + name);
        }
        return name;
    }
}

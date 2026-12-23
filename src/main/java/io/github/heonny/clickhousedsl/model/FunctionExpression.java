package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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

    // Matched by exact class: BigDecimal and BigInteger subclasses can override toString() with raw SQL.
    private static final Set<Class<?>> PARAMETER_TYPES = Set.of(
        String.class, Byte.class, Short.class, Integer.class, Long.class,
        Float.class, Double.class, BigDecimal.class, BigInteger.class
    );

    private final String name;
    private final List<LiteralExpression<?>> parameters;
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
        this(name, List.of(), arguments, type, aggregate);
    }

    private FunctionExpression(
        String name,
        List<LiteralExpression<?>> parameters,
        List<Expression<?>> arguments,
        Class<T> type,
        boolean aggregate
    ) {
        this.name = requirePlainName(name);
        this.parameters = List.copyOf(parameters);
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
        StringBuilder builder = new StringBuilder(name);
        if (!parameters.isEmpty()) {
            appendList(builder, parameters, context);
        }
        appendList(builder, arguments, context);
        return builder.toString();
    }

    private static void appendList(StringBuilder builder, List<? extends Expression<?>> expressions, RenderContext context) {
        builder.append('(');
        for (int i = 0; i < expressions.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(expressions.get(i).render(context));
        }
        builder.append(')');
    }

    @Override
    public boolean aggregate() {
        return aggregate;
    }

    /**
     * Returns the function name.
     *
     * @return function name without parameters
     */
    public String name() {
        return name;
    }

    /**
     * Returns the parameters of a parametric aggregate, such as {@code 0.95} in {@code quantile(0.95)(x)}.
     *
     * @return ordered parameters, empty for other functions
     */
    public List<LiteralExpression<?>> parameters() {
        return parameters;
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
        return new FunctionExpression<>(name, requireArguments(arguments), type, aggregate);
    }

    /**
     * Creates a parametric aggregate call rendered as {@code name(parameters)(arguments)}, such as
     * {@code quantile(0.95)(latency)}.
     *
     * <p>Parameters render as inline literals because the ClickHouse server does not parse
     * {@code ?} placeholders. Supported values are {@link String}, {@link Byte}, {@link Short},
     * {@link Integer}, {@link Long}, {@link Float}, {@link Double}, {@link BigDecimal}, and
     * {@link BigInteger}.
     *
     * @param name function name without parentheses
     * @param parameters ordered function parameters, at least one
     * @param type result type
     * @param arguments ordered function arguments
     * @param <T> result type
     * @return aggregate function expression
     * @throws IllegalArgumentException if {@code name} is not a plain function name, or
     *     {@code parameters} is empty or contains a value of an unsupported type
     */
    public static <T> FunctionExpression<T> parametricAggregate(
        String name,
        List<?> parameters,
        Class<T> type,
        Expression<?>... arguments
    ) {
        return new FunctionExpression<>(name, parameterLiterals(parameters), requireArguments(arguments), type, true);
    }

    private static List<LiteralExpression<?>> parameterLiterals(List<?> parameters) {
        Objects.requireNonNull(parameters, "parameters");
        if (parameters.isEmpty()) {
            throw new IllegalArgumentException("parameters must not be empty");
        }
        List<LiteralExpression<?>> literals = new ArrayList<>();
        for (Object parameter : parameters) {
            Objects.requireNonNull(parameter, "parameters must not contain null");
            if (!PARAMETER_TYPES.contains(parameter.getClass())) {
                throw new IllegalArgumentException("Unsupported function parameter type: " + parameter.getClass().getName());
            }
            literals.add(new LiteralExpression<>(parameter, Object.class));
        }
        return literals;
    }

    private static List<Expression<?>> requireArguments(Expression<?>... arguments) {
        Objects.requireNonNull(arguments, "arguments");
        List<Expression<?>> items = new ArrayList<>();
        java.util.Collections.addAll(items, arguments);
        for (Expression<?> argument : items) {
            Objects.requireNonNull(argument, "arguments must not contain null");
        }
        return items;
    }

    private static String requirePlainName(String name) {
        Objects.requireNonNull(name, "name");
        if (!NAME_PATTERN.matcher(name).matches()) {
            String hint = name.contains("(")
                ? ". Pass the name without parentheses. For a parametric aggregate such as quantile(0.95)(x),"
                    + " use aggregateFunction(\"quantile\", List.of(0.95), type, x)."
                : "";
            throw new IllegalArgumentException("Unsafe function name: " + name + hint);
        }
        return name;
    }
}

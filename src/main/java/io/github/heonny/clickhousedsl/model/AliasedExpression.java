package io.github.heonny.clickhousedsl.model;

import java.util.Objects;

/**
 * Expression with an alias.
 *
 * <p>Renders {@code expression AS alias} at every use. ClickHouse accepts repeated definitions of the
 * same expression and evaluates them once, and the alias is visible in the whole query wherever it is
 * defined. Repeating the definition instead of the bare name keeps the meaning when a column has the
 * same name, because the server option {@code prefer_column_name_to_alias} makes such a name read the
 * column. Use {@link Expressions#ref(String, Class)} to read the alias by name.
 *
 * @param <T> delegate expression type
 */
public final class AliasedExpression<T> implements Expression<T> {

    private final Expression<T> delegate;
    private final Identifier alias;

    /**
     * Creates an aliased expression.
     *
     * @param delegate underlying expression
     * @param alias SQL alias
     */
    public AliasedExpression(Expression<T> delegate, Identifier alias) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.alias = Objects.requireNonNull(alias, "alias");
    }

    /**
     * Returns the wrapped expression.
     *
     * @return delegate expression
     */
    public Expression<T> delegate() {
        return delegate;
    }

    /**
     * Returns the SQL alias.
     *
     * @return alias identifier
     */
    public Identifier alias() {
        return alias;
    }

    @Override
    public Class<T> type() {
        return delegate.type();
    }

    @Override
    public String render(RenderContext context) {
        Expression<?> expression = delegate;
        // ClickHouse keeps only the outermost alias of an expression.
        while (expression instanceof AliasedExpression<?> aliased) {
            expression = aliased.delegate;
        }
        return expression.render(context) + " AS " + alias.sql();
    }

    /** Adds the parentheses that an alias definition needs as an operand of an infix operator. */
    static String asOperand(Expression<?> operand, String sql) {
        return operand instanceof AliasedExpression<?> ? "(" + sql + ")" : sql;
    }

    @Override
    public boolean aggregate() {
        return delegate.aggregate();
    }
}

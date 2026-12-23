package io.github.heonny.clickhousedsl.model;

import java.util.List;
import java.util.Objects;

/**
 * Boolean composition of two or more boolean expressions joined by the same operator.
 */
public final class LogicalExpression implements Expression<Boolean> {

    private final LogicalOperator operator;
    private final List<Expression<Boolean>> operands;

    LogicalExpression(Expression<Boolean> left, LogicalOperator operator, Expression<Boolean> right) {
        this(operator, List.of(Objects.requireNonNull(left, "left"), Objects.requireNonNull(right, "right")));
    }

    private LogicalExpression(LogicalOperator operator, List<Expression<Boolean>> operands) {
        this.operator = Objects.requireNonNull(operator, "operator");
        this.operands = operands;
    }

    static LogicalExpression of(LogicalOperator operator, List<Expression<Boolean>> operands) {
        List<Expression<Boolean>> copy = List.copyOf(Objects.requireNonNull(operands, "operands"));
        if (copy.size() < 2) {
            throw new IllegalArgumentException("At least two operands are required");
        }
        return new LogicalExpression(operator, copy);
    }

    /**
     * Combines this expression with another boolean expression using {@code AND}.
     *
     * @param other right-hand boolean expression
     * @return logical expression
     */
    public LogicalExpression and(Expression<Boolean> other) {
        return new LogicalExpression(this, LogicalOperator.AND, other);
    }

    /**
     * Combines this expression with another boolean expression using {@code OR}.
     *
     * @param other right-hand boolean expression
     * @return logical expression
     */
    public LogicalExpression or(Expression<Boolean> other) {
        return new LogicalExpression(this, LogicalOperator.OR, other);
    }

    /**
     * Returns every operand in declaration order.
     *
     * @return immutable list of at least two operands
     */
    public List<Expression<Boolean>> operands() {
        return operands;
    }

    /**
     * Returns everything before the last operand.
     *
     * <p>With more than two operands this is a new logical expression over all operands but the
     * last. Use {@link #operands()} to visit every operand.
     *
     * @return left-hand boolean expression
     */
    public Expression<Boolean> left() {
        if (operands.size() == 2) {
            return operands.get(0);
        }
        return new LogicalExpression(operator, operands.subList(0, operands.size() - 1));
    }

    /**
     * Returns the last operand.
     *
     * @return right-hand boolean expression
     */
    public Expression<Boolean> right() {
        return operands.get(operands.size() - 1);
    }

    @Override
    public Class<Boolean> type() {
        return Boolean.class;
    }

    @Override
    public String render(RenderContext context) {
        // Parentheses preserve explicit boolean grouping across nested compositions.
        StringBuilder sql = new StringBuilder("(").append(AliasedExpression.asOperand(operands.get(0), operands.get(0).render(context)));
        for (Expression<Boolean> operand : operands.subList(1, operands.size())) {
            sql.append(' ').append(operator.name()).append(' ').append(AliasedExpression.asOperand(operand, operand.render(context)));
        }
        return sql.append(')').toString();
    }
}

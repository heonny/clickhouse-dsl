package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.AggregateExpression;
import io.github.heonny.clickhousedsl.model.AggregateStateExpression;
import io.github.heonny.clickhousedsl.model.AliasedExpression;
import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.ComparisonExpression;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.LogicalExpression;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.WindowFunctionExpression;
import java.util.ArrayList;
import java.util.List;

/**
 * Child lookup for the expression nodes shipped with the DSL. Other implementations of
 * {@link Expression} are treated as leaves because their structure is unknown.
 */
final class ExpressionTree {

    private ExpressionTree() {
    }

    /**
     * Operands the semantic rules look into. {@code AggregateExpression},
     * {@code AggregateStateExpression} and {@code WindowFunctionExpression} are treated as leaves.
     */
    static List<? extends Expression<?>> operandsOf(Expression<?> expression) {
        if (expression instanceof AliasedExpression<?> aliasedExpression) {
            return List.of(aliasedExpression.delegate());
        }
        if (expression instanceof ComparisonExpression comparisonExpression) {
            return List.of(comparisonExpression.left(), comparisonExpression.right());
        }
        if (expression instanceof LogicalExpression logicalExpression) {
            return logicalExpression.operands();
        }
        if (expression instanceof BinaryArithmeticExpression<?> arithmeticExpression) {
            return List.of(arithmeticExpression.left(), arithmeticExpression.right());
        }
        if (expression instanceof FunctionExpression<?> functionExpression) {
            return functionExpression.arguments();
        }
        return List.of();
    }

    /** Every expression that rendering {@code expression} recurses into. */
    static List<? extends Expression<?>> renderedChildrenOf(Expression<?> expression) {
        if (expression instanceof AggregateExpression<?> aggregateExpression) {
            return aggregateExpression.arguments();
        }
        if (expression instanceof AggregateStateExpression<?> stateExpression) {
            return stateExpression.arguments();
        }
        if (expression instanceof WindowFunctionExpression<?> windowExpression) {
            List<Expression<?>> children = new ArrayList<>(windowExpression.arguments());
            children.addAll(windowExpression.windowSpec().partitionBy());
            children.addAll(sortExpressions(windowExpression.windowSpec().orderBy()));
            return children;
        }
        return operandsOf(expression);
    }

    static List<Expression<?>> sortExpressions(List<Sort> sorts) {
        List<Expression<?>> expressions = new ArrayList<>();
        for (Sort sort : sorts) {
            expressions.add(sort.expression());
        }
        return expressions;
    }
}

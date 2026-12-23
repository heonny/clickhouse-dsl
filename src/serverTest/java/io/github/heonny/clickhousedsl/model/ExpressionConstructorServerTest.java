package io.github.heonny.clickhousedsl.model;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;

import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Runs every arithmetic operator and the public expression constructors. The switch stops compiling when an
 * operator has no expected row.
 */
@ServerTest
class ExpressionConstructorServerTest {

    private static final Table T = Table.of("t");

    @Test
    void publicConstructorsBuildWorkingExpressions(TestDatabase db) {
        db.table("t", "a Int64, b Int64").insert("(7, 2)", "(9, 2)");
        Expression<Long> a = T.column("a", Long.class);

        db.assertRows(
            select(
                new AliasedExpression<>(new ReferenceExpression<>("b", Long.class), Identifier.of("k")),
                new FunctionExpression<>("max", List.of(a), Long.class, true),
                FunctionExpression.of("min", Long.class, true, a),
                FunctionExpression.parametricAggregate("quantileExact", List.of(0.0), Long.class, a),
                new LiteralExpression<>("x", String.class)
            ).from(T).groupBy(new ReferenceExpression<>("k", Long.class)).build(),
            row(2, 9, 7, 7, "x")
        );
    }

    @ParameterizedTest
    @EnumSource(ArithmeticOperator.class)
    void operatorReturnsItsResult(ArithmeticOperator operator, TestDatabase db) {
        db.table("t", "a Int64, b Int64").insert("(7, 2)");
        Object expected = switch (operator) {
            case ADD -> 9;
            case SUBTRACT -> 5;
            case MULTIPLY -> 14;
            case DIVIDE -> 3.5d;
            case MODULO -> 1;
        };

        db.assertRows(
            select(new BinaryArithmeticExpression<>(
                T.column("a", Long.class), operator.sql(), T.column("b", Long.class), Number.class, false
            )).from(T).build(),
            row(expected)
        );
    }
}

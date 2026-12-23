package io.github.heonny.clickhousedsl.model;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidated;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArithmeticParenthesesTest {

    private static final Table EVENTS = Table.of("events").as("e");
    private static final Column<Long> X = EVENTS.column("x", Long.class);
    private static final Column<Double> RATIO = EVENTS.column("ratio", Double.class);
    private static final Column<Boolean> A = EVENTS.column("a", Boolean.class);
    private static final Column<Boolean> B = EVENTS.column("b", Boolean.class);
    private static final Column<Boolean> C = EVENTS.column("c", Boolean.class);

    @Test
    void rightNestedDivisionKeepsItsGrouping() {
        String sql = renderValidated(select(divide(X, divide(X, X))).from(EVENTS).build());

        assertThat(sql).isEqualTo("SELECT (`e`.`x` / (`e`.`x` / `e`.`x`)) FROM `events` AS `e`");
    }

    @Test
    void leftNestedDivisionKeepsItsGrouping() {
        String sql = renderValidated(select(divide(divide(X, X), X)).from(EVENTS).build());

        assertThat(sql).isEqualTo("SELECT ((`e`.`x` / `e`.`x`) / `e`.`x`) FROM `events` AS `e`");
    }

    @ParameterizedTest
    @ValueSource(strings = {"+", "-", "*", "/", "%"})
    void everyOperatorKeepsNestedAdditionGrouped(String operator) {
        Expression<Long> sum = arithmetic(X, "+", X);

        assertThat(sql(arithmetic(sum, operator, X))).isEqualTo("((`e`.`x` + `e`.`x`) " + operator + " `e`.`x`)");
        assertThat(sql(arithmetic(X, operator, sum))).isEqualTo("(`e`.`x` " + operator + " (`e`.`x` + `e`.`x`))");
    }

    @Test
    void nestedDivisionKeepsParameterOrder() {
        RenderContext context = new RenderContext();

        String sql = divide(param(8, Integer.class), divide(param(4, Integer.class), param(2, Integer.class))).render(context);

        assertThat(sql).isEqualTo("(? / (? / ?))");
        assertThat(context.parameters()).containsExactly(8, 4, 2);
    }

    @Test
    void comparisonOnTheRightOfAComparisonIsParenthesized() {
        assertThat(sql(A.eq(B.eq(C)))).isEqualTo("`e`.`a` = (`e`.`b` = `e`.`c`)");
        assertThat(sql(X.gt(X).eq(X.lt(X)))).isEqualTo("`e`.`x` > `e`.`x` = (`e`.`x` < `e`.`x`)");
    }

    @Test
    void comparisonLeavesUnambiguousOperandsUnwrapped() {
        assertThat(sql(A.eq(B).eq(C))).isEqualTo("`e`.`a` = `e`.`b` = `e`.`c`");
        assertThat(sql(A.eq(B.eq(C).and(C)))).isEqualTo("`e`.`a` = (`e`.`b` = `e`.`c` AND `e`.`c`)");
        assertThat(sql(RATIO.gt(divide(X, X)))).isEqualTo("`e`.`ratio` > (`e`.`x` / `e`.`x`)");
    }

    @Test
    void comparisonInsideArithmeticIsParenthesized() {
        assertThat(sql(divide(A.eq(B), C))).isEqualTo("((`e`.`a` = `e`.`b`) / `e`.`c`)");
        assertThat(sql(divide(C, A.eq(B)))).isEqualTo("(`e`.`c` / (`e`.`a` = `e`.`b`))");
    }

    @Test
    void aliasedOperandKeepsItsDefinitionInOnePairOfParentheses() {
        var comparison = B.eq(C).as("s");

        assertThat(sql(A.eq(comparison))).isEqualTo("`e`.`a` = (`e`.`b` = `e`.`c` AS `s`)");
        assertThat(sql(comparison.eq(A))).isEqualTo("(`e`.`b` = `e`.`c` AS `s`) = `e`.`a`");
        assertThat(sql(divide(X.as("n"), X))).isEqualTo("((`e`.`x` AS `n`) / `e`.`x`)");
        assertThat(sql(Expressions.and(comparison, A))).isEqualTo("((`e`.`b` = `e`.`c` AS `s`) AND `e`.`a`)");
        assertThat(sql(Expressions.function("abs", Long.class, X.as("n")))).isEqualTo("abs(`e`.`x` AS `n`)");
        assertThat(sql(X.as("n").as("m"))).isEqualTo("`e`.`x` AS `m`");
    }

    private static Expression<Long> arithmetic(Expression<?> left, String operator, Expression<?> right) {
        return new BinaryArithmeticExpression<>(left, operator, right, Long.class, false);
    }

    private static String sql(Expression<?> expression) {
        return expression.render(new RenderContext());
    }
}

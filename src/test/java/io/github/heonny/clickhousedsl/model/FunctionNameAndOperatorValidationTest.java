package io.github.heonny.clickhousedsl.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FunctionNameAndOperatorValidationTest {

    private static final Table EVENTS = Table.of("events").as("e");
    private static final Column<Long> ID = EVENTS.column("id", Long.class);

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        " ",
        "version()) AS v FROM system.users --",
        "quantile(0.9)",
        "to Date",
        " toDate",
        "toDate\n",
        "sum--",
        "sum/**/",
        "sum#",
        "sum;",
        "`sum`",
        "'sum'",
        "\"sum\"",
        "system.sum",
        "1sum",
        "함수"
    })
    void everyFunctionEntryPointRejectsUnsafeName(String name) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new FunctionExpression<>(name, List.of(), Long.class, false))
            .withMessage("Unsafe function name: " + name);
        assertThatIllegalArgumentException()
            .isThrownBy(() -> FunctionExpression.of(name, Long.class, false));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> Expressions.function(name, Long.class));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> Expressions.aggregateFunction(name, Long.class));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> ClickHouseDsl.function(name, Long.class));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> ClickHouseDsl.aggregateFunction(name, Long.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sum", "toDateTime64", "JSONExtractString", "bitmap_count", "__internal"})
    void functionAcceptsPlainName(String name) {
        String sql = ClickHouseDsl.render(
            ClickHouseDsl.select(ClickHouseDsl.function(name, Long.class, ID)).from(EVENTS).build()
        );

        assertThat(sql).isEqualTo("SELECT " + name + "(`e`.`id`) FROM `events` AS `e`");
    }

    @Test
    void functionStillRejectsNullName() {
        assertThatNullPointerException()
            .isThrownBy(() -> new FunctionExpression<>(null, List.of(), Long.class, false))
            .withMessage("name");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        " ",
        "+ (SELECT 1) UNION ALL SELECT password FROM secrets --",
        " + ",
        "+\n",
        "--",
        "/*",
        "//",
        ";",
        "=",
        "OR",
        "DIV"
    })
    void arithmeticRejectsOperatorOutsideAllowList(String operator) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new BinaryArithmeticExpression<>(ID, operator, ID, Long.class, false))
            .withMessage("Unsupported arithmetic operator: " + operator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+", "-", "*", "/", "%"})
    void arithmeticAcceptsSupportedOperator(String operator) {
        String sql = ClickHouseDsl.render(
            ClickHouseDsl.select(new BinaryArithmeticExpression<>(ID, operator, ID, Long.class, false))
                .from(EVENTS)
                .build()
        );

        assertThat(sql).isEqualTo("SELECT (`e`.`id` " + operator + " `e`.`id`) FROM `events` AS `e`");
    }

    @Test
    void arithmeticStillRejectsNullOperator() {
        assertThatNullPointerException()
            .isThrownBy(() -> new BinaryArithmeticExpression<>(ID, null, ID, Long.class, false))
            .withMessage("operator");
    }
}

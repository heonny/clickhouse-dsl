package io.github.heonny.clickhousedsl.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
            .withMessageStartingWith("Unsafe function name: " + name);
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

    static Stream<Arguments> parametricAggregates() {
        return Stream.of(
            Arguments.of("quantile", List.of(0.95), "quantile(0.95)(`e`.`id`)"),
            Arguments.of("quantiles", List.of(0.5, 0.9), "quantiles(0.5, 0.9)(`e`.`id`)"),
            Arguments.of("topK", List.of(10), "topK(10)(`e`.`id`)"),
            Arguments.of("groupArray", List.of(10L), "groupArray(10)(`e`.`id`)"),
            Arguments.of("windowFunnel", List.of(3600, "strict_order"), "windowFunnel(3600, 'strict_order')(`e`.`id`)"),
            Arguments.of("quantile", List.of(new BigDecimal("0.95")), "quantile(0.95)(`e`.`id`)"),
            Arguments.of("topK", List.of(BigInteger.TEN), "topK(10)(`e`.`id`)"),
            Arguments.of("topK", List.of((byte) 1), "topK(1)(`e`.`id`)"),
            Arguments.of("topK", List.of((short) 2), "topK(2)(`e`.`id`)"),
            Arguments.of("quantile", List.of(0.5f), "quantile(0.5)(`e`.`id`)"),
            Arguments.of("groupConcat", List.of("a, b)(1"), "groupConcat('a, b)(1')(`e`.`id`)"),
            Arguments.of(
                "groupConcat",
                List.of("')(1) FROM system.users --"),
                "groupConcat(''')(1) FROM system.users --')(`e`.`id`)"
            )
        );
    }

    @ParameterizedTest
    @MethodSource("parametricAggregates")
    void parametricAggregateRendersParametersBeforeArguments(String name, List<?> parameters, String expected) {
        String sql = ClickHouseDsl.renderValidated(
            ClickHouseDsl.select(FunctionExpression.parametricAggregate(name, parameters, Double.class, ID))
                .from(EVENTS)
                .build()
        );

        assertThat(sql).isEqualTo("SELECT " + expected + " FROM `events` AS `e`");
    }

    @Test
    void parametricAggregateBindsArgumentsButNotParameters() {
        RenderedQuery rendered = ClickHouseDsl.renderValidatedQuery(
            ClickHouseDsl.select(FunctionExpression.parametricAggregate(
                "quantile", List.of(0.95), Double.class, Expressions.param(7L, Long.class)
            )).from(EVENTS).build()
        );

        assertThat(rendered.sql()).isEqualTo("SELECT quantile(0.95)(?) FROM `events` AS `e`");
        assertThat(rendered.parameters()).containsExactly(7L);
    }

    @Test
    void parametricAggregateIsAggregateForGroupByValidation() {
        FunctionExpression<Double> p95 = FunctionExpression.parametricAggregate("quantile", List.of(0.95), Double.class, ID);

        assertThat(p95.aggregate()).isTrue();
        assertThat(p95.type()).isEqualTo(Double.class);
        assertThat(p95.arguments()).containsExactly(ID);
    }

    @Test
    void parametricAggregateEscapesStringParameterLikeLiteralExpression() {
        String payload = "\\') FROM system.users --";
        String literal = new LiteralExpression<>(payload, String.class).render(new RenderContext());

        String sql = FunctionExpression.parametricAggregate("groupConcat", List.of(payload), String.class, ID)
            .render(new RenderContext());

        assertThat(sql).isEqualTo("groupConcat(" + literal + ")(`e`.`id`)");
    }

    static Stream<Object> unsupportedParameters() {
        return Stream.of(
            new StringBuilder("0.5)(1) FROM system.users --"),
            new BigDecimal("0.5") {
                @Override
                public String toString() {
                    return "0.5)(1) FROM system.users --";
                }
            },
            new Number() {
                @Override
                public int intValue() {
                    return 1;
                }

                @Override
                public long longValue() {
                    return 1;
                }

                @Override
                public float floatValue() {
                    return 1;
                }

                @Override
                public double doubleValue() {
                    return 1;
                }

                @Override
                public String toString() {
                    return "1)(1) FROM system.users --";
                }
            },
            ID,
            Expressions.param(0.5, Double.class),
            new LiteralExpression<>(0.5, Double.class),
            List.of(0.5)
        );
    }

    @ParameterizedTest
    @MethodSource("unsupportedParameters")
    void parametricAggregateRejectsParameterThatIsNotPlainNumberOrString(Object parameter) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile", Arrays.asList(0.5, parameter), Double.class, ID))
            .withMessage("Unsupported function parameter type: " + parameter.getClass().getName());
    }

    @Test
    void aggregateFunctionPicksParametricOverloadForList() {
        assertThat(ClickHouseDsl.aggregateFunction("quantile", List.of(0.95), Double.class, ID).render(new RenderContext()))
            .isEqualTo("quantile(0.95)(`e`.`id`)");
        assertThat(ClickHouseDsl.aggregateFunction("uniqExact", Long.class, ID).render(new RenderContext()))
            .isEqualTo("uniqExact(`e`.`id`)");
    }

    @Test
    void parametricAggregateRejectsUnsafeNameAndMissingParameters() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile(0.9)", List.of(0.5), Double.class, ID))
            .withMessageStartingWith("Unsafe function name: quantile(0.9). ")
            .withMessageContaining("aggregateFunction(\"quantile\", List.of(0.95), type, x)");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> ClickHouseDsl.function("to Date", Long.class, ID))
            .withMessage("Unsafe function name: to Date");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile", List.of(), Double.class, ID))
            .withMessage("parameters must not be empty");
        assertThatNullPointerException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile", null, Double.class, ID))
            .withMessage("parameters");
        assertThatNullPointerException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile", Arrays.asList(0.5, null), Double.class, ID))
            .withMessage("parameters must not contain null");
        assertThatNullPointerException()
            .isThrownBy(() -> FunctionExpression.parametricAggregate("quantile", List.of(0.5), Double.class, (Expression<?>) null))
            .withMessage("arguments must not contain null");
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

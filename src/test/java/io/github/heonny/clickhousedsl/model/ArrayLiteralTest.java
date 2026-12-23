package io.github.heonny.clickhousedsl.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ArrayLiteralTest {

    static Stream<Arguments> arrays() {
        return Stream.of(
            Arguments.of(List.of(1, 2, 3), "[1, 2, 3]"),
            Arguments.of(List.of(), "[]"),
            Arguments.of(List.of("a'\\?\n", "b, ]"), "['a''\\\\?\\n', 'b, ]']"),
            Arguments.of(List.of('\'', true), "['''', 1]"),
            Arguments.of(Arrays.asList(null, 1), "[NULL, 1]"),
            Arguments.of(List.of(Double.NaN, Double.NEGATIVE_INFINITY, 1.5), "[nan, -inf, 1.5]"),
            Arguments.of(List.of(LocalDate.of(2026, 1, 2)), "['2026-01-02']"),
            Arguments.of(List.of(List.of(), List.of(1), List.of(2, 3)), "[[], [1], [2, 3]]"),
            Arguments.of(new LinkedHashSet<>(List.of(3, 1)), "[3, 1]")
        );
    }

    @ParameterizedTest
    @MethodSource("arrays")
    void rendersArrayWithScalarRules(Object value, String expected) {
        assertThat(Expressions.literal(value, Object.class).render(new RenderContext())).isEqualTo(expected);
    }

    @Test
    void debugSqlIgnoresQuestionMarksInsideArrayElements() {
        String literal = Expressions.literal(List.of("\\'?"), List.class).render(new RenderContext());

        assertThat(new RenderedQuery("SELECT " + literal + ", ?", List.of(1)).debugSql())
            .isEqualTo("SELECT ['\\\\''?'], 1");
    }

    @Test
    void rejectsUnsupportedElementsAtAnyDepth() {
        StringBuilder unsafe = new StringBuilder("1]; DROP TABLE x --");

        for (Object value : List.of(List.of(unsafe), List.of(1, List.of(unsafe)))) {
            assertThatThrownBy(() -> Expressions.literal(value, Object.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unsupported literal type: java.lang.StringBuilder; pass a String");
        }
    }

    @Test
    void laterChangesToTheSourceListDoNotReachTheLiteral() {
        List<Object> source = new ArrayList<>(List.of(1));
        LiteralExpression<?> literal = Expressions.literal(source, List.class);

        source.set(0, new StringBuilder("version()"));

        assertThat(literal.render(new RenderContext())).isEqualTo("[1]");
    }
}

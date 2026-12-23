package io.github.heonny.clickhousedsl.explain;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ExplainAnalyzerNullInputTest {

    private final ExplainAnalyzer analyzer = new ExplainAnalyzer();

    @Test
    void namesTheNullRawOutputArgument() {
        assertThatThrownBy(() -> analyzer.analyze(ExplainType.PLAN, null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("rawOutput");
    }

    @Test
    void namesTheNullTypeArgument() {
        assertThatThrownBy(() -> analyzer.analyze(null, "Filter"))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("type");
    }

    @Test
    void reportsTypeFirstWhenBothArgumentsAreNull() {
        assertThatThrownBy(() -> analyzer.analyze(null, null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("type");
    }
}

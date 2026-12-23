package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.explain.ExplainRenderer;
import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs EXPLAIN and feeds the real server output to the analyzer. */
@ServerTest
class ExplainServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Long> ID = T.column("id", Long.class);
    private static final Query QUERY = select(ID, count()).from(T).where(ID.gt(1L)).groupBy(ID).orderBy(ID.asc()).limit(10).build();

    @BeforeEach
    void createTable(TestDatabase db) {
        db.table("t", "id UInt64", "MergeTree ORDER BY id").insert("(1)", "(2)");
    }

    @Test
    void ast(TestDatabase db) {
        assertThat(explainOutput(ExplainType.AST, db)).contains("SelectWithUnionQuery").contains("Identifier t.id");
    }

    @Test
    void plan(TestDatabase db) {
        assertThat(explainOutput(ExplainType.PLAN, db)).contains("ReadFromMergeTree").contains("Aggregating");
    }

    @Test
    void pipeline(TestDatabase db) {
        assertThat(explainOutput(ExplainType.PIPELINE, db)).contains("AggregatingTransform");
    }

    @Test
    void syntax(TestDatabase db) {
        assertThat(explainOutput(ExplainType.SYNTAX, db)).contains("SELECT").contains("GROUP BY");
    }

    @Test
    void renderedStringWithoutParameters(TestDatabase db) {
        String sql = render(explain(ExplainType.PLAN, select(ID).from(T).build()));

        assertThat(db.fetch(new RenderedQuery(sql, List.of()))).isNotEmpty();
    }

    @Test
    void validatedExplainKeepsParameters(TestDatabase db) {
        RenderedQuery rendered = renderValidatedExplainQuery(explain(ExplainType.PLAN, QUERY));

        assertThat(rendered.parameters()).isNotEmpty();
        assertThat(db.fetch(rendered)).isNotEmpty();
    }

    @Test
    void validatedExplainStringWithoutParameters(TestDatabase db) {
        String sql = renderValidatedExplain(explain(ExplainType.SYNTAX, select(ID).from(T).build()));

        assertThat(db.fetch(new RenderedQuery(sql, List.of()))).isNotEmpty();
    }

    @Test
    void analyzerReadsAggregationAndSortingFromPlan(TestDatabase db) {
        var summary = analyze(ExplainType.PLAN, explainOutput(ExplainType.PLAN, db)).summary();

        assertThat(summary.hasAggregation()).isTrue();
        assertThat(summary.hasSorting()).isTrue();
        assertThat(summary.hasJoin()).isFalse();
    }

    @Test
    @KnownDefect(message = "[reads from storage]", reason = "ExplainAnalyzer does not recognize ReadFromMergeTree")
    void analyzerReadsStorageFromPlan(TestDatabase db) {
        var summary = analyze(ExplainType.PLAN, explainOutput(ExplainType.PLAN, db)).summary();

        assertThat(summary.readsFromStorage()).as("reads from storage").isTrue();
    }

    @Test
    void analyzerReadsFilterFromPlan(TestDatabase db) {
        var summary = analyze(ExplainType.PLAN, explainOutput(ExplainType.PLAN, db)).summary();

        assertThat(summary.hasFilter()).as("has filter").isTrue();
    }

    private static String explainOutput(ExplainType type, TestDatabase db) {
        return db.fetch(new ExplainRenderer().render(explain(type, QUERY))).stream()
            .map(row -> String.valueOf(row.get(0)))
            .collect(Collectors.joining("\n"));
    }
}

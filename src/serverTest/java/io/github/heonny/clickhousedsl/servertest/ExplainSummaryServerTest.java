package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.analyze;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.explain.ExplainSummary;
import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Compares ExplainAnalyzer with output of the real server for queries whose stages are known. */
@ServerTest
class ExplainSummaryServerTest {

    @BeforeEach
    void createTables(TestDatabase db) {
        db.table("t", "id UInt64, filter_id UInt8, sorting UInt8, s String", "MergeTree ORDER BY id").insert("(1, 1, 1, 'a')", "(2, 2, 2, 'b')");
        db.table("joined_filter", "id UInt64, aggregate UInt8", "MergeTree ORDER BY id").insert("(1, 1)");
        db.table("log", "id UInt64", "Log").insert("(1)");
    }

    @Test
    void plan(TestDatabase db) {
        assertStages(db, ExplainType.PLAN, "SELECT id FROM t", "storage");
        assertStages(db, ExplainType.PLAN, "SELECT id FROM log", "storage");
        assertStages(db, ExplainType.PLAN, "SELECT count() FROM t", "aggregation");
        assertStages(db, ExplainType.PLAN, "SELECT id FROM t WHERE id = 1", "storage", "filter");
        assertStages(db, ExplainType.PLAN, "SELECT id FROM t PREWHERE filter_id = 1", "storage", "filter", "prewhere");
        assertStages(db, ExplainType.PLAN, "SELECT s, max(id) FROM t GROUP BY s", "storage", "aggregation");
        assertStages(db, ExplainType.PLAN, "SELECT id FROM t ORDER BY s", "storage", "sorting");
        assertStages(db, ExplainType.PLAN, "SELECT t.id FROM t INNER JOIN joined_filter AS j ON t.id = j.id", "storage", "join");
    }

    @Test
    void namesAndValuesAreNotStages(TestDatabase db) {
        for (ExplainType type : List.of(ExplainType.PLAN, ExplainType.PIPELINE)) {
            assertStages(db, type, "SELECT filter_id, sorting FROM t", "storage");
            assertStages(db, type, "SELECT aggregate FROM joined_filter", "storage");
            assertStages(db, type, "SELECT x FROM t ARRAY JOIN [1] AS x", "storage");
            assertStages(db, type, "SELECT 'join, group by, order by' FROM t", "storage");
        }
        assertStages(db, ExplainType.PLAN, "SELECT f.id FROM t AS f INNER JOIN joined_filter AS filter ON f.id = filter.id", "storage", "join");
        assertStages(db, ExplainType.SYNTAX, "SELECT filter_id, sorting FROM t");
        assertStages(db, ExplainType.AST, "SELECT filter_id, sorting FROM t");
        assertStages(db, ExplainType.SYNTAX, "SELECT x FROM t ARRAY JOIN [1] AS x");
        assertStages(db, ExplainType.SYNTAX, "SELECT x FROM t LEFT ARRAY JOIN [1] AS x");
        assertStages(db, ExplainType.AST, "SELECT x FROM t ARRAY JOIN [1] AS x");
    }

    @Test
    void pipeline(TestDatabase db) {
        assertStages(db, ExplainType.PIPELINE, "SELECT id FROM t WHERE id = 1", "storage", "filter");
        assertStages(db, ExplainType.PIPELINE, "SELECT s, max(id) FROM t GROUP BY s ORDER BY s", "storage", "aggregation", "sorting");
        assertStages(db, ExplainType.PIPELINE, "SELECT t.id FROM t INNER JOIN joined_filter AS j ON t.id = j.id", "storage", "join");
    }

    @Test
    void syntaxAndAst(TestDatabase db) {
        String sql = "SELECT t.s, count() FROM t INNER JOIN joined_filter AS j ON t.id = j.id PREWHERE t.id = 1 GROUP BY t.s ORDER BY t.s";

        assertStages(db, ExplainType.SYNTAX, sql, "filter", "prewhere", "join", "aggregation", "sorting");
        assertStages(db, ExplainType.SYNTAX, "SELECT id FROM t WHERE id = 1", "filter");
        assertStages(db, ExplainType.AST, sql, "join", "sorting");
    }

    @Test
    void jsonPlanAndGraphPipeline(TestDatabase db) {
        String sql = "SELECT s, max(id) FROM t GROUP BY s ORDER BY s";

        assertStages(db, ExplainType.PLAN, "json = 1", sql, new String[] {"storage", "aggregation", "sorting"});
        // The graph shows processors, and the MergeTree source processor is not named ReadFrom.
        assertStages(db, ExplainType.PIPELINE, "graph = 1, compact = 0", sql, new String[] {"aggregation", "sorting"});
    }

    private static void assertStages(TestDatabase db, ExplainType type, String sql, String... expected) {
        assertStages(db, type, "", sql, expected);
    }

    private static void assertStages(TestDatabase db, ExplainType type, String options, String sql, String[] expected) {
        String output = db.fetch(new RenderedQuery("EXPLAIN " + type.sql() + " " + options + " " + sql, List.of())).stream()
            .map(row -> String.valueOf(row.get(0)))
            .collect(Collectors.joining("\n"));
        assertThat(stages(analyze(type, output).summary())).as(output).containsExactlyInAnyOrder(expected);
    }

    private static List<String> stages(ExplainSummary summary) {
        List<String> stages = new ArrayList<>();
        if (summary.readsFromStorage()) {
            stages.add("storage");
        }
        if (summary.hasFilter()) {
            stages.add("filter");
        }
        if (summary.hasPrewhere()) {
            stages.add("prewhere");
        }
        if (summary.hasJoin()) {
            stages.add("join");
        }
        if (summary.hasAggregation()) {
            stages.add("aggregation");
        }
        if (summary.hasSorting()) {
            stages.add("sorting");
        }
        return stages;
    }
}

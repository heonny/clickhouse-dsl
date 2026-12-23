package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import io.github.heonny.clickhousedsl.servertest.support.DocumentationSnippets;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Runs every Java block of the user documentation. A block is found by text that only it contains. */
@ServerTest
class DocumentationServerTest {

    private static final List<String> DOCUMENTS = List.of("README.md", "README.en.md", "docs/guide.md");

    private static final String JDBC_EXAMPLE = "connection.prepareStatement(rendered.sql())";
    private static final String JDBC_TEMPLATE_EXAMPLE = "jdbcTemplate.query(";
    private static final String QUICK_EXAMPLE = ".finalTable()";
    private static final String DYNAMIC_FILTER_EXAMPLE = ".whereIfPresent(allOf(";
    private static final String DEBUG_SQL_EXAMPLE = "rendered.debugSql()";
    private static final String PRETTY_EXAMPLE = "RenderOptions.pretty()";
    private static final String FAR_FUTURE_EXAMPLE = "function(\"greatest\"";
    private static final String TRUST_BOUNDARY_EXAMPLE = "switch (requestedSort)";

    private static final List<String> EXAMPLES = List.of(
        JDBC_EXAMPLE, JDBC_TEMPLATE_EXAMPLE, QUICK_EXAMPLE, DYNAMIC_FILTER_EXAMPLE, DEBUG_SQL_EXAMPLE, PRETTY_EXAMPLE,
        TRUST_BOUNDARY_EXAMPLE, FAR_FUTURE_EXAMPLE
    );

    private static final String ALICE_QUERY = """
        var users = Table.of("users");
        var name = users.column("name", String.class);
        Query query = select(name).from(users).where(name.eq("alice")).build();
        """;

    @Test
    void everyJavaBlockHasATest() {
        assertThat(DOCUMENTS).allSatisfy(document ->
            assertThat(DocumentationSnippets.in(document)).isNotEmpty().allSatisfy(snippet ->
                assertThat(EXAMPLES.stream().filter(snippet::contains)).hasSize(1)));
    }

    @Test
    void jdbcExample(TestDatabase db) throws Exception {
        db.table("analytics.users", "name String, app_id UInt64").insert("('alice', 7)", "('alice', 7)", "('bob', 8)");

        for (Object query : runAll(JDBC_EXAMPLE, "", "query", db)) {
            db.assertRows((Query) query, row("alice", 2));
        }
    }

    @Test
    void jdbcTemplateExample(TestDatabase db) throws Exception {
        db.table("users", "name String").insert("('alice')", "('bob')");
        String declarations = ALICE_QUERY + """
            var jdbcTemplate = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
            var names = new java.util.ArrayList<String>();
            org.springframework.jdbc.core.RowMapper<String> rowMapper = (resultSet, rowNumber) -> {
                names.add(resultSet.getString(1));
                return null;
            };
            """;

        assertThat(runAll(JDBC_TEMPLATE_EXAMPLE, declarations, "names", db)).containsOnly(List.of("alice"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"README.md", "README.en.md"})
    void quickExample(String document, TestDatabase db) throws Exception {
        db.table("analytics.users", "id UInt64, country String, age UInt8, tags Array(String)", "ReplacingMergeTree ORDER BY id")
            .insert("(1, 'KR', 17, ['old'])", "(2, 'KR', 40, ['b', 'c'])", "(3, 'US', 17, ['a'])", "(4, 'US', 50, ['b'])")
            .insert("(1, 'KR', 30, ['a', 'b'])");
        db.table("analytics.events", "user_id UInt64, duration_ms UInt64")
            .insert("(1, 100)", "(1, 200)", "(2, 1000)", "(3, 9)", "(3, 9)", "(4, 5)", "(4, 6)");
        String markdown = Files.readString(Path.of(document));

        for (Object result : run(List.of(document), QUICK_EXAMPLE, "", "query", db)) {
            Query query = (Query) result;
            RenderedQuery pretty = renderValidatedQuery(query, RenderOptions.pretty());

            assertThat(markdown).contains("```sql\n" + pretty.sql() + "\n```", "`" + pretty.parameters() + "`");
            // Tag c has one event, and user 3 is not an adult.
            db.assertRowsInOrder(query, row("KR", "b", 3, 1300, 1), row("KR", "a", 2, 300, 2), row("US", "b", 2, 11, 1));
        }
    }

    @Test
    void dynamicFilterExample(TestDatabase db) throws Exception {
        db.table("user_sessions", "session_id String, app_id UInt64, country String, duration_ms UInt64")
            .insert("('a', 7, 'KR', 2000)", "('b', 7, 'KR', 3000)", "('c', 7, 'US', 4000)", "('d', 7, 'KR', 10)", "('e', 8, 'KR', 5000)");
        String declarations = """
            Table sessions = Table.of("user_sessions").as("s");
            var sessionId = sessions.column("session_id", String.class);
            var appId = sessions.column("app_id", Long.class);
            var country = sessions.column("country", String.class);
            var duration = sessions.column("duration_ms", Long.class);
            """;

        for (Object query : runAll(DYNAMIC_FILTER_EXAMPLE, declarations + "String countryCode = \"KR\";", "query", db)) {
            db.assertRowsInOrder((Query) query, row("b", "KR", 3000), row("a", "KR", 2000));
        }
        for (Object query : runAll(DYNAMIC_FILTER_EXAMPLE, declarations + "String countryCode = null;", "query", db)) {
            db.assertRowsInOrder((Query) query, row("c", "US", 4000), row("b", "KR", 3000), row("a", "KR", 2000));
        }
    }

    @Test
    void debugSqlExample(TestDatabase db) throws Exception {
        db.table("users", "name String").insert("('alice')", "('bob')");
        String declarations = ALICE_QUERY + "RenderedQuery rendered = renderValidatedQuery(query);";

        for (Object sql : runAll(DEBUG_SQL_EXAMPLE, declarations, "debugSql", db)) {
            db.assertRows(new RenderedQuery((String) sql, List.of()), row("alice"));
        }
    }

    @Test
    void prettyExample(TestDatabase db) throws Exception {
        db.table("users", "name String").insert("('alice')", "('bob')");

        for (Object sql : runAll(PRETTY_EXAMPLE, ALICE_QUERY, "prettySql", db)) {
            db.assertRows(new RenderedQuery((String) sql, List.of("alice")), row("alice"));
        }
    }

    @Test
    void farFutureExample(TestDatabase db) throws Exception {
        db.table("plans", "id UInt8, expires_at DateTime64(3)").insert("(1, '2299-12-31 00:00:00')", "(2, '2026-01-01 00:00:00')");
        String declarations = """
            Table plans = Table.of("plans");
            var expiresAt = plans.column("expires_at", java.time.LocalDateTime.class);
            """;
        String query = """
            select(plans.column("id", Integer.class), function("toString", String.class, openEnded)).from(plans).build()""";

        for (Object result : runAll(FAR_FUTURE_EXAMPLE, declarations, query, db)) {
            db.assertRows((Query) result, row(1, "2299-12-31 00:00:00.000"), row(2, "2026-04-01 11:00:00.000"));
        }
    }

    @Test
    void trustBoundaryExample(TestDatabase db) throws Exception {
        db.table("user_sessions", "session_id String, country String, duration_ms UInt64")
            .insert("('a', 'KR', 2000)", "('b', 'KR', 3500)", "('c', 'US', 4000)");
        String country = "String requestedCountry = \"KR\";";

        for (Object query : runAll(TRUST_BOUNDARY_EXAMPLE, country + "String requestedSort = \"duration\";", "query", db)) {
            db.assertRowsInOrder((Query) query, row("b", 3.5), row("a", 2.0));
        }
        for (Object query : runAll(TRUST_BOUNDARY_EXAMPLE, country + "String requestedSort = \"session\";", "query", db)) {
            db.assertRowsInOrder((Query) query, row("a", 2.0), row("b", 3.5));
        }
    }

    private static List<Object> runAll(String example, String declarations, String result, TestDatabase db) throws Exception {
        return run(DOCUMENTS, example, declarations, result, db);
    }

    private static List<Object> run(List<String> documents, String example, String declarations, String result, TestDatabase db)
        throws Exception {
        List<Object> results = new ArrayList<>();
        for (String document : documents) {
            for (String snippet : DocumentationSnippets.in(document)) {
                if (snippet.contains(example)) {
                    results.add(DocumentationSnippets.run(snippet, declarations, result, db.dataSource()));
                }
            }
        }
        assertThat(results).isNotEmpty();
        return results;
    }
}

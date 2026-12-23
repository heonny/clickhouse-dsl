package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.servertest.support.DocumentationSnippets;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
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
    private static final String TRUST_BOUNDARY_EXAMPLE = "switch (requestedSort)";

    private static final List<String> EXAMPLES = List.of(
        JDBC_EXAMPLE, JDBC_TEMPLATE_EXAMPLE, QUICK_EXAMPLE, DYNAMIC_FILTER_EXAMPLE, DEBUG_SQL_EXAMPLE, PRETTY_EXAMPLE,
        TRUST_BOUNDARY_EXAMPLE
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
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "The documented query orders its windows by u.age, which is not grouped")
    void quickExample(String document, TestDatabase db) throws Exception {
        createQuickExampleTables(db);

        for (Object query : run(List.of(document), QUICK_EXAMPLE, "", "query", db)) {
            assertAliceWithFourRows(db.fetch(renderValidatedQuery((Query) query)));
        }
    }

    @Test
    @KnownDefect(code = 62, message = "(AS): AS `u`", reason = "Table renders FINAL before the alias")
    void quickExampleWithoutValidation(TestDatabase db) {
        createQuickExampleTables(db);
        Table users = Table.of("analytics.users").as("u").finalTable();
        Table events = Table.of("analytics.events").as("e");
        var userName = users.column("name", String.class);
        var age = users.column("age", Integer.class);

        Query query = select(
                userName,
                count(),
                rowNumber(window().partitionBy(userName).orderBy(age.desc())),
                sum(users.column("score", Integer.class)).over(window().partitionBy(userName).orderBy(age.asc()))
            )
            .from(users)
            .innerJoin(events).on(users.column("id", Long.class), events.column("user_id", Long.class))
            .arrayJoin(users.arrayColumn("tags", String.class))
            .prewhere(age.gt(18))
            .where(userName.eq("alice"))
            .groupBy(userName)
            .having(count().gt(param(1L, Long.class)))
            .limit(100)
            .settings(maxThreads(4), maxMemoryUsage(268_435_456L), useUncompressedCache(true))
            .build();

        assertAliceWithFourRows(db.fetch(new ClickHouseRenderer().render(query)));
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

    /** The window columns have no defined value, because the example reads ungrouped columns in a grouped query. */
    private static void assertAliceWithFourRows(List<List<Object>> rows) {
        assertThat(rows).singleElement().satisfies(columns -> assertThat(columns.subList(0, 2)).isEqualTo(row("alice", 4)));
    }

    private static void createQuickExampleTables(TestDatabase db) {
        db.table("analytics.users", "id UInt64, name String, age UInt8, score UInt32, tags Array(String)", "ReplacingMergeTree ORDER BY id")
            .insert("(1, 'alice', 30, 10, ['a', 'b'])", "(2, 'bob', 40, 99, ['c'])")
            .insert("(1, 'alice', 30, 20, ['a', 'b'])");
        db.table("analytics.events", "user_id UInt64").insert("(1)", "(1)", "(2)");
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

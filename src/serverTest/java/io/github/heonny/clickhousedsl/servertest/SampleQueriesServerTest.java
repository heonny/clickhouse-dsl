package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.explain.ExplainRenderer;
import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import org.junit.jupiter.api.Test;

/** Runs the queries of the {@code samples} tests, which render them without validation. */
@ServerTest
class SampleQueriesServerTest {

    private final ClickHouseRenderer renderer = new ClickHouseRenderer();

    @Test
    void aggregateStateSample(TestDatabase db) {
        createApiRollup(db);
        Table metrics = Table.of("api_rollup");
        var endpoint = metrics.column("endpoint", String.class);

        Query query = select(
                endpoint,
                countMerge(metrics.stateColumn("total_count_state", Long.class)).as("totalCount"),
                countIfMerge(metrics.stateColumn("slow_count_state", Long.class)).as("slowCount"),
                uniqMerge(metrics.stateColumn("user_uniq_state", Long.class)).as("userCount"),
                sumMerge(metrics.stateColumn("duration_sum_state", Integer.class), Integer.class).as("durationSum")
            )
            .from(metrics)
            .groupBy(endpoint)
            .build();

        db.assertRows(query, row("/a", 3, 1, 2, 600), row("/b", 1, 1, 1, 900));
    }

    @Test
    void explainSample(TestDatabase db) {
        db.table("page_views", "page_path String").insert("('/pricing')");
        Table pageViews = Table.of("page_views");
        var pagePath = pageViews.column("page_path", String.class);
        Query query = select(pagePath).from(pageViews).where(pagePath.eq("/pricing")).build();

        assertThat(db.fetch(new ExplainRenderer().render(explain(ExplainType.PLAN, query)))).isNotEmpty();
    }

    @Test
    @KnownDefect(code = 46, message = "function with name `rowNumber` does not exist", reason = "rowNumber renders rowNumber() instead of row_number()")
    void windowFunctionSample(TestDatabase db) {
        db.table("user_sessions", "user_id String, started_at UInt64, duration_ms UInt32")
            .insert("('u1', 1, 10)", "('u1', 2, 20)", "('u2', 1, 5)");
        Table sessions = Table.of("user_sessions").as("s");
        var userId = sessions.column("user_id", String.class);
        var startedAt = sessions.column("started_at", Long.class);

        Query query = select(
                userId,
                rowNumber(window().partitionBy(userId).orderBy(startedAt.desc())).as("sessionRank"),
                sum(sessions.column("duration_ms", Integer.class))
                    .over(window().partitionBy(userId).orderBy(startedAt.asc()))
                    .as("runningDuration")
            )
            .from(sessions)
            .build();

        db.assertRows(query, row("u1", 2, 10), row("u1", 1, 30), row("u2", 1, 5));
    }

    @Test
    void withUnionSample(TestDatabase db) {
        db.table("raw_users", "name String").insert("('alice')", "('carol')");
        db.table("archived_users", "name String").insert("('bob')", "('dave')");
        Table rawUsers = Table.of("raw_users");
        Table activeUsers = Table.of("active_users");
        Table archivedUsers = Table.of("archived_users");
        Query activeUserCte = select(rawUsers.column("name", String.class))
            .from(rawUsers)
            .where(rawUsers.column("name", String.class).eq("alice"))
            .build();
        Query archivedQuery = select(archivedUsers.column("name", String.class))
            .from(archivedUsers)
            .where(archivedUsers.column("name", String.class).eq("bob"))
            .build();

        Query merged = select(activeUsers.column("name", String.class))
            .with(with("active_users", activeUserCte))
            .from(activeUsers)
            .unionAll(archivedQuery)
            .build();

        db.assertRows(merged, row("alice"), row("bob"));
    }

    @Test
    void dynamicQuerySample(TestDatabase db) {
        db.table("user_sessions", "session_id String, app_id UInt64, country String, duration_ms UInt64")
            .insert("('a', 7, 'KR', 2000)", "('b', 7, 'KR', 3000)", "('c', 7, 'US', 4000)", "('d', 8, 'KR', 5000)");
        Table sessions = Table.of("user_sessions").as("s");
        var sessionId = sessions.column("session_id", String.class);
        var country = sessions.column("country", String.class);
        var duration = sessions.column("duration_ms", Long.class);

        Query query = select(sessionId, country, duration)
            .from(sessions)
            .whereIfPresent(allOf(
                sessions.column("app_id", Long.class).eq(param(7L, Long.class)),
                duration.gt(param(1000L, Long.class)),
                country.eq(param("KR", String.class))
            ))
            .orderBy(duration.desc(), sessionId.asc())
            .limit(20)
            .build();

        db.assertRowsInOrder(query, row("b", "KR", 3000), row("a", "KR", 2000));
    }

    @Test
    void errorSummarySample(TestDatabase db) {
        createAppErrors(db);

        db.assertRows(renderer.render(errorSummaryQuery()), row(2, 0, "boom"), row(1, 0, "oops"));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: grouping by a selection alias")
    void errorSummarySampleWithValidation(TestDatabase db) {
        createAppErrors(db);

        db.assertRowsInOrder(errorSummaryQuery(), row(2, 0, "boom"), row(1, 0, "oops"));
    }

    @Test
    void apiPerformanceSample(TestDatabase db) {
        createApiMetricsRollup(db);

        db.assertRows(renderer.render(apiPerformanceQuery()), row("/checkout", "/checkout", 2, 1, 1, 2.0, 200.0));
    }

    private static void createAppErrors(TestDatabase db) {
        db.table("app_errors", "app_id UInt64, event_time DateTime64(3, 'UTC'), event_message String").insert(
            "(100, '2026-04-01 00:00:00.000', 'boom')",
            "(100, '2026-04-02 23:59:59.999', 'boom')",
            "(100, '2026-04-02 10:00:00.000', 'oops')",
            "(100, '2026-04-03 00:00:00.000', 'late')",
            "(200, '2026-04-02 10:00:00.000', 'other app')"
        );
    }

    private static Query errorSummaryQuery() {
        Table errors = Table.of("app_errors");
        var eventTime = errors.column("event_time", Long.class);

        return select(
                count().as("count"),
                function("toUInt8", Integer.class, literal(0, Integer.class)).as("isOther"),
                errors.column("event_message", String.class).as("message")
            )
            .from(errors)
            .where(
                errors.column("app_id", Long.class).eq(param(100L, Long.class))
                    .and(eventTime.gte(function(
                        "toDateTime64",
                        Long.class,
                        param("2026-04-01T00:00:00", String.class),
                        literal(3, Integer.class),
                        literal("UTC", String.class)
                    )))
                    .and(eventTime.lt(function(
                        "toDateTime64",
                        Long.class,
                        function("addDays", String.class, function("toDate", String.class, param("2026-04-02", String.class)), literal(1, Integer.class)),
                        literal(3, Integer.class),
                        literal("UTC", String.class)
                    )))
            )
            .groupBy(ref("message", String.class))
            .orderBy(ref("count", Long.class).desc(), ref("message", String.class).asc())
            .limit(50)
            .build();
    }

    private static void createApiRollup(TestDatabase db) {
        db.table(
            "api_rollup",
            """
                endpoint String,
                total_count_state AggregateFunction(count),
                slow_count_state AggregateFunction(countIf, UInt8),
                user_uniq_state AggregateFunction(uniq, UInt64),
                duration_sum_state AggregateFunction(sum, UInt32)
                """,
            "AggregatingMergeTree ORDER BY endpoint"
        ).insertSelect("""
            SELECT endpoint, countState(), countIfState(ms > 250), uniqState(user), sumState(ms)
            FROM values('endpoint String, user UInt64, ms UInt32', ('/a', 1, 100), ('/a', 1, 200), ('/a', 2, 300), ('/b', 1, 900))
            GROUP BY endpoint
            """);
    }

    private static void createApiMetricsRollup(TestDatabase db) {
        db.table(
            "api_metrics_rollup",
            """
                app_id UInt64,
                endpoint String,
                total_count_state AggregateFunction(count),
                success_count_state AggregateFunction(count),
                error_count_state AggregateFunction(count),
                user_uniq_state AggregateFunction(uniq, UInt64),
                duration_sum_state AggregateFunction(sum, UInt32),
                duration_count_state AggregateFunction(countIf, UInt8)
                """,
            "AggregatingMergeTree ORDER BY (app_id, endpoint)"
        ).insertSelect("""
            SELECT app, endpoint, countState(), countState(if(ok, 1, NULL)), countState(if(ok, NULL, 1)),
                uniqState(user), sumState(ms), countIfState(ms > 0)
            FROM values(
                'app UInt64, endpoint String, ok UInt8, user UInt64, ms UInt32',
                (7, '/checkout', 1, 1, 100), (7, '/checkout', 0, 2, 300), (7, '/home', 1, 1, 500),
                (7, '/checkout/fast', 1, 1, 10), (8, '/checkout', 1, 1, 900)
            )
            GROUP BY app, endpoint
            """);
    }

    private static Query apiPerformanceQuery() {
        Table rollup = Table.of("api_metrics_rollup");
        var endpoint = rollup.column("endpoint", String.class);
        Query aggregated = select(
                endpoint.as("endpointKey"),
                endpoint.as("endpointFull"),
                countMerge(rollup.stateColumn("total_count_state", Long.class)).as("totalCount"),
                countMerge(rollup.stateColumn("success_count_state", Long.class)).as("successCount"),
                countMerge(rollup.stateColumn("error_count_state", Long.class)).as("errorCount"),
                function("toFloat64", Double.class, uniqMerge(rollup.stateColumn("user_uniq_state", Long.class))).as("userCount"),
                divide(
                    sumMerge(rollup.stateColumn("duration_sum_state", Integer.class), Integer.class),
                    function("nullIf", Long.class, countIfMerge(rollup.stateColumn("duration_count_state", Long.class)), literal(0L, Long.class))
                ).as("responseTime")
            )
            .from(rollup)
            .where(rollup.column("app_id", Long.class).eq(param(7L, Long.class)).and(endpoint.gt(literal("", String.class))))
            .groupBy(endpoint)
            .build();

        Table aggregatedTable = Table.of("aggregated");
        var aggregatedEndpoint = aggregatedTable.column("endpointKey", String.class);
        var aggregatedResponseTime = aggregatedTable.column("responseTime", Double.class);
        Query filtered = select(
                aggregatedEndpoint,
                aggregatedTable.column("endpointFull", String.class),
                aggregatedTable.column("totalCount", Long.class),
                aggregatedTable.column("successCount", Long.class),
                aggregatedTable.column("errorCount", Long.class),
                aggregatedTable.column("userCount", Double.class),
                aggregatedResponseTime
            )
            .from(aggregatedTable)
            .where(
                function("positionCaseInsensitive", Integer.class, aggregatedEndpoint, param("checkout", String.class)).gt(literal(0, Integer.class))
                    .and(aggregatedResponseTime.gte(param(120.0d, Double.class)))
            )
            .build();

        Table result = Table.of("filtered");
        return select(
                result.column("endpointKey", String.class).as("normalized"),
                result.column("endpointFull", String.class).as("full"),
                result.column("totalCount", Long.class).as("count"),
                result.column("successCount", Long.class).as("successCount"),
                result.column("errorCount", Long.class).as("errorCount"),
                result.column("userCount", Double.class).as("userCount"),
                result.column("responseTime", Double.class).as("responseTime")
            )
            .with(with("aggregated", aggregated), with("filtered", filtered))
            .from(result)
            .orderBy(result.column("totalCount", Long.class).desc(), result.column("endpointKey", String.class).asc())
            .limit(30)
            .build();
    }
}

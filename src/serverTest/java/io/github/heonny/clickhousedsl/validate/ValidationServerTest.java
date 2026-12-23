package io.github.heonny.clickhousedsl.validate;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.aggregateFunction;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.ref;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sum;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.window;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertAll;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl.BuildStep;
import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.SetOperation;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.model.UnionType;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.provider.Arguments;

/** Replays the tables of {@link GroupingValidationTest} on the server, so its expectations stay true. */
@ServerTest
class ValidationServerTest {

    private static final Table E = Table.of("e");
    private static final Table U = Table.of("u");
    private static final Column<Long> ID = E.column("id", Long.class);
    private static final Column<String> S = E.column("s", String.class);
    private static final Column<Long> N = E.column("n", Long.class);
    private static final Column<Long> UID = U.column("id", Long.class);
    private static final Column<String> NAME = U.column("name", String.class);

    /**
     * NOT_AN_AGGREGATE, ILLEGAL_AGGREGATION, MULTIPLE_EXPRESSIONS_FOR_ALIAS, and BAD_ARGUMENTS for a position
     * out of range.
     */
    private static final Set<Integer> SEMANTIC_ERRORS = Set.of(215, 184, 179, 36);

    @Test
    void serverRunsEveryAcceptedShapeAtTopLevelInCteAndInUnionBranch(TestDatabase db) {
        createSchema(db);
        assertAll(GroupingValidationTest.accepted().map(shape -> check(shape, query -> {
            db.fetch(renderValidatedQuery(query));
            db.fetch(renderValidatedQuery(inCte(query)));
            db.fetch(renderValidatedQuery(inUnionBranch(query)));
        })));
    }

    @Test
    void serverRejectsEveryRejectedShape(TestDatabase db) {
        createSchema(db);
        assertAll(GroupingValidationTest.rejected().map(shape -> check(shape, query ->
            assertThat(SEMANTIC_ERRORS).contains(errorCode(db, new ClickHouseRenderer().render(query))))));
    }

    /** Mistakes the analyzer cannot be certain about. They fail on the server instead of returning wrong rows. */
    static Stream<Arguments> leftToServer() {
        return Stream.of(
            shape("plain column beside function() aggregate", select(ID, function("uniqExact", Long.class, N)).from(E)),
            shape("function() aggregate in WHERE", select(ID).from(E).where(function("sum", Boolean.class, N))),
            shape("function outside the built-in list", select(function("isNullable", Boolean.class, function("lower", String.class, S)), function("no_such_function", Long.class, N), count()).from(E)),
            shape("null check of a nullable column", select(function("isNull", Boolean.class, E.column("maybe", Long.class)), count()).from(E)),
            shape("operator and other function under one alias",
                select(ID.gt(N).as("m")).from(E).orderBy(new Sort(function("less", Boolean.class, ID, N).as("m"), SortDirection.DESC))),
            shape("other functions under one alias",
                select(function("trimBoth", String.class, S).as("m")).from(E).orderBy(new Sort(function("reverse", String.class, S).as("m"), SortDirection.DESC))),
            shape("name that belongs to an undeclared column of the first table",
                select(U.column("s", String.class), count()).from(E).innerJoin(U).on(ID, UID).groupBy(ref("s", String.class))),
            shape("aggregate as grouping key", select(count()).from(E).groupBy(count())),
            shape("position of an aggregate alone", select(count()).from(E).groupBy(literal(1, Integer.class))),
            shape("position out of range alone", select(count()).from(E).groupBy(literal(5, Integer.class))),
            shape("ungrouped column in ORDER BY", select(count()).from(E).orderBy(ID.asc())),
            shape("window function inside an aggregate", select(aggregateFunction("sum", Long.class, count().over(window()))).from(E)),
            shape("aggregate of an aggregate alias", select(sum(N).as("c"), sum(ref("c", Long.class))).from(E))
        );
    }

    @Test
    void serverRejectsWhatTheAnalyzerLeavesToIt(TestDatabase db) {
        createSchema(db);
        assertAll(leftToServer().map(shape -> check(shape, query -> assertThat(errorCode(db, renderValidatedQuery(query))).isPositive())));
    }

    @Test
    void groupedShapesReturnExpectedRowsEverywhere(TestDatabase db) {
        createSchema(db);
        assertEverywhere(db, () -> select(NAME.as("k"), count().as("c")).from(E).innerJoin(U).on(ID, UID).groupBy(ref("name", String.class)), row("x", 2), row("y", 1));
        assertEverywhere(db, () -> select(function("upper", String.class, S.as("a")).as("k"), count().as("c")).from(E).groupBy(ref("a", String.class)), row("A", 2), row("B", 1));
        assertEverywhere(db, () -> select(S.as("k"), count().as("c")).from(E).groupBy(literal(1, Integer.class)), row("a", 2), row("b", 1));
        assertEverywhere(db, () -> select(literal("all", String.class).as("k"), count().as("c")).from(E).groupBy().having(count().gt(literal(1L, Long.class))), row("all", 3));
        assertEverywhere(db, () -> select(function("toString", String.class, function("uniqExact", Long.class, S)).as("k"), function("max", Long.class, N).as("c")).from(E), row("2", 3));
        db.assertRows(select(count()).from(E).groupBy().having(count().gt(literal(3L, Long.class))).build());
    }

    @Test
    void containerParametersWithEqualContentAreOneGroupingKey(TestDatabase db) {
        createSchema(db);
        for (Object container : List.of(new Long[] {1L, 3L}, List.of(1L, 3L))) {
            db.assertRows(
                select(function("has", Integer.class, param(container, Object.class), N), count()).from(E)
                    .groupBy(function("has", Integer.class, param(new Long[] {1L, 3L}, Object.class), N)).build(),
                row(1, 2), row(0, 1)
            );
        }
    }

    @Test
    void parametricAggregatesReturnExpectedRows(TestDatabase db) {
        createSchema(db);
        db.assertRows(
            select(
                aggregateFunction("quantileExact", List.of(0.5), Long.class, N),
                aggregateFunction("groupArraySorted", List.of(2), List.class, N),
                aggregateFunction("groupConcat", List.of("|"), String.class, literal("x", String.class))
            ).from(E).build(),
            row(2, List.of(1, 2), "x|x|x")
        );
    }

    @Test
    void builtInFunctionNamesMatchTheServerCatalog(TestDatabase db) {
        List<String> aggregates = new ArrayList<>();
        for (List<Object> function : db.fetch(new RenderedQuery("SELECT name FROM system.functions WHERE is_aggregate", List.of()))) {
            String name = (String) function.get(0);
            aggregates.add(name);
            assertThat(BuiltInFunctions.isScalar(name)).as(name).isFalse();
            assertThat(BuiltInFunctions.isAggregate(name)).as(name).isTrue();
        }
        assertThat(aggregates).contains("sum", "uniqExact");

        for (List<Object> function : db.fetch(new RenderedQuery("SELECT name FROM system.functions WHERE NOT is_aggregate AND origin = 'System'", List.of()))) {
            assertThat(BuiltInFunctions.isAggregate((String) function.get(0))).as((String) function.get(0)).isFalse();
        }
    }

    @Test
    void functionsListedAsPairwiseDistinctNeverShareAnAlias(TestDatabase db) {
        db.execute("CREATE TABLE f (d DateTime, n Int64) ENGINE = MergeTree ORDER BY tuple()");
        List<String> names = List.copyOf(BuiltInFunctions.pairwiseDistinct());
        for (int i = 0; i < names.size(); i++) {
            for (String other : names.subList(i + 1, names.size())) {
                String column = names.get(i).startsWith("to") && other.startsWith("to") ? "d" : "n";
                String sql = "SELECT " + names.get(i) + "(" + column + ") AS x, " + other + "(" + column + ") AS x FROM f";
                // A pair without a common argument type fails with another error, which is no less certain.
                assertThat(outcome(db, sql)).as(sql).isNotZero();
            }
        }
    }

    private static final int TIMEOUT_EXCEEDED = 159;
    private static final String MANY_NUMBERS = "SELECT number AS x FROM numbers(1000000)";
    private static final String MANY_GROUPS = MANY_NUMBERS + " GROUP BY number";
    private static final String SLOW = "SELECT sleepEachRow(0.5) AS x FROM numbers(3)";
    private static final String DEEP = "SELECT number + 1 + 2 + 3 + 4 AS x FROM numbers(1)";

    /** Setting under test, CTE body, and settings of the outermost query that make a difference visible. */
    static Stream<Arguments> settings() {
        return Stream.of(
            Arguments.of("max_memory_usage = 1000000", MANY_GROUPS, ""),
            Arguments.of("max_temporary_data_on_disk_size_for_query = 1000", MANY_GROUPS,
                "max_threads = 1, max_bytes_before_external_group_by = 1000000, max_bytes_ratio_before_external_group_by = 0"),
            Arguments.of("max_execution_time = 0.2", SLOW, ""),
            Arguments.of("timeout_overflow_mode = 'break'", SLOW, "max_execution_time = 0.2"),
            Arguments.of("max_result_rows = 10", MANY_NUMBERS, ""),
            Arguments.of("max_result_bytes = 10", MANY_NUMBERS, ""),
            Arguments.of("result_overflow_mode = 'break'", MANY_NUMBERS, "max_result_rows = 10"),
            Arguments.of("max_temporary_columns = 1", "SELECT number + 1 AS x, number * 2 AS y, number + 3 AS z FROM numbers(1)", ""),
            Arguments.of("max_temporary_non_const_columns = 1", "SELECT number + 1 AS x, number * 2 AS y, number + 3 AS z FROM numbers(1)", ""),
            Arguments.of("query_plan_max_optimizations_to_apply = 1", MANY_GROUPS, ""),
            Arguments.of("max_ast_depth = 2", DEEP, ""),
            Arguments.of("max_ast_elements = 5", DEEP, ""),
            Arguments.of("max_rows_to_read = 10", MANY_NUMBERS, ""),
            Arguments.of("max_rows_to_group_by = 10", MANY_GROUPS, ""),
            Arguments.of("max_rows_to_sort = 10", MANY_NUMBERS + " ORDER BY number DESC", "")
        );
    }

    @Test
    void rejectedSettingsAreExactlyThoseTheServerIgnoresInsideCte(TestDatabase db) {
        Set<String> ignored = new HashSet<>();
        settings().map(Arguments::get).forEach(entry -> {
            String setting = (String) entry[0];
            String base = entry[2].equals("") ? "log_comment = 'base'" : (String) entry[2];
            int without = outcome(db, "WITH c AS (" + entry[1] + ") SELECT * FROM c SETTINGS " + base);
            int outermost = outcome(db, "WITH c AS (" + entry[1] + ") SELECT * FROM c SETTINGS " + base + ", " + setting);
            int inCte = outcome(db, "WITH c AS (" + entry[1] + " SETTINGS " + setting + ") SELECT * FROM c SETTINGS " + base);

            assertThat(outermost).as(setting + " on the outermost query").isNotEqualTo(without);
            if (inCte == without) {
                ignored.add(setting.substring(0, setting.indexOf(' ')));
            }
        });
        // Replaying these would also limit the tests that run in parallel as the same user.
        ignored.addAll(Set.of(
            "max_memory_usage_for_user", "max_concurrent_queries_for_user", "max_concurrent_queries_for_all_users", "max_sessions_for_user",
            "max_network_bandwidth_for_user", "max_network_bandwidth_for_all_users"
        ));
        assertThat(ignored).isEqualTo(SemanticAnalyzer.SETTINGS_NOT_APPLIED_IN_CTE);
    }

    /** Returns the server error code, or 0 when the query succeeds. */
    private static int outcome(TestDatabase db, String sql) {
        try {
            db.fetch(new RenderedQuery(sql, List.of()));
            return 0;
        } catch (QueryExecutionException failure) {
            // The driver drops the server code of a timeout.
            return failure.getCause() instanceof SQLTimeoutException ? TIMEOUT_EXCEEDED : ((SQLException) failure.getCause()).getErrorCode();
        }
    }

    @SafeVarargs
    private static void assertEverywhere(TestDatabase db, Supplier<BuildStep> shape, List<Object>... expected) {
        Query query = shape.get().build();
        Table c = Table.of("c");
        List<List<Object>> twice = new ArrayList<>(List.of(expected));
        twice.addAll(List.of(expected));

        db.assertRows(query, expected);
        db.assertRows(
            select(c.column("k", String.class), c.column("c", Long.class)).with(with("c", query)).from(c).build(),
            expected
        );
        assertThat(db.fetch(renderValidatedQuery(inUnionBranch(query)))).containsExactlyInAnyOrderElementsOf(twice);
    }

    private static void createSchema(TestDatabase db) {
        db.table("e", "id Int64, s String, n Int64, tags Array(String), maybe Nullable(Int64)")
            .insert("(1, 'a', 1, ['t'], NULL)", "(2, 'b', 2, ['t'], 1)", "(3, 'a', 3, [], 1)");
        db.table("u", "id Int64, name String, s String").insert("(1, 'x', 'q')", "(2, 'y', 'q')", "(3, 'x', 'q')");
        db.table("w", "id Int64, only_w Int64").insert("(1, 7)");
        db.table("ids", "s String").insert("('a')");
        db.table("db1.e2", "id Int64").insert("(1)");
        db.execute("CREATE DICTIONARY d (id UInt64, name String) PRIMARY KEY id "
            + "SOURCE(NULL()) LAYOUT(FLAT()) LIFETIME(0)");
        // User-defined functions are shared by the whole server, so every test defines the same ones.
        db.execute("CREATE OR REPLACE FUNCTION dsl_total AS (x) -> sum(x)");
        db.execute("CREATE OR REPLACE FUNCTION dsl_ratio AS (x, y) -> x / y");
    }

    private static Query inCte(Query query) {
        return select(count()).with(with("c", query)).from(Table.of("c")).build();
    }

    private static Query inUnionBranch(Query query) {
        return new Query(
            query.selections(), query.withClauses(), query.from(), query.joins(), query.arrayJoins(), query.sampleRatio(),
            query.prewhere(), query.where(), query.groupBy(), query.having(), query.orderBy(), query.limit(), query.settings(),
            List.of(new SetOperation(UnionType.ALL, query))
        );
    }

    private static int errorCode(TestDatabase db, RenderedQuery query) {
        QueryExecutionException failure = catchThrowableOfType(QueryExecutionException.class, () -> db.fetch(query));
        assertThat(failure).as("server accepted: " + query.sql()).isNotNull();
        return ((SQLException) failure.getCause()).getErrorCode();
    }

    private static Executable check(Arguments shape, Consumer<Query> check) {
        return () -> {
            try {
                check.accept((Query) shape.get()[1]);
            } catch (RuntimeException | AssertionError problem) {
                throw new AssertionError(shape.get()[0] + ": " + problem.getMessage(), problem);
            }
        };
    }

    private static Arguments shape(String name, BuildStep query) {
        return Arguments.of(name, query.build());
    }
}

package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.executor.SafeQueryExecutor;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcQueryFetcher;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcRenderedQueryExecutor;
import io.github.heonny.clickhousedsl.model.ArrayColumn;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.model.WindowSpec;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs each clause alone and combined with others.
 *
 * <p>{@code items} keeps the latest version per id: (1, a, 11, [x, y]), (2, a, 20, [x]), (3, b, 30, []).
 * {@code owners} holds an owner for ids 1 and 2.
 */
@ServerTest
class ClauseServerTest {

    private static final Table ITEMS = Table.of("items");
    private static final Table I = ITEMS.as("i");
    private static final Table O = Table.of("owners").as("o");
    private static final Column<Long> ID = I.column("id", Long.class);
    private static final Column<String> GRP = I.column("grp", String.class);
    private static final Column<Integer> V = I.column("v", Integer.class);
    private static final ArrayColumn<String> TAGS = I.arrayColumn("tags", String.class);
    private static final Table SPREAD = Table.of("spread").as("s");
    private static final Column<Long> SPREAD_ID = SPREAD.column("id", Long.class);
    private static final Column<Long> OWNER_ITEM = O.column("item_id", Long.class);
    private static final Column<String> OWNER = O.column("owner", String.class);

    @BeforeEach
    void createTables(TestDatabase db) {
        var items = db.table(
            "items",
            "id UInt64, grp String, v UInt32, tags Array(String), version UInt8",
            "ReplacingMergeTree(version) ORDER BY id"
        );
        db.execute("SYSTEM STOP MERGES items");
        items.insert("(1, 'a', 11, ['x', 'y'], 2)", "(2, 'a', 20, ['x'], 1)", "(3, 'b', 30, [], 1)").insert("(1, 'a', 10, ['old'], 1)");
        db.table("owners", "item_id UInt64, owner String").insert("(1, 'kim')", "(2, 'lee')");
    }

    @Test
    void finalWithoutAlias(TestDatabase db) {
        Table items = ITEMS.finalTable();

        db.assertRows(select(count()).from(ITEMS).build(), row(4));
        db.assertRows(select(items.column("v", Integer.class)).from(items).build(), row(11), row(20), row(30));
    }

    @Test
    @KnownDefect(code = 62, message = "(AS): AS `i`", reason = "Table renders FINAL before the alias")
    void finalWithAlias(TestDatabase db) {
        db.assertRows(select(V).from(I.finalTable()).build(), row(11), row(20), row(30));
    }

    @Test
    @KnownDefect(code = 62, message = "(AS): AS `i` ON", reason = "Table renders FINAL before the alias")
    void finalOnJoinedTable(TestDatabase db) {
        db.assertRows(
            select(OWNER, V).from(O).innerJoin(I.finalTable()).on(OWNER_ITEM, ID).build(),
            row("kim", 11), row("lee", 20)
        );
    }

    @Test
    void finalWithSample(TestDatabase db) {
        createSpreadTable(db);
        Table spread = Table.of("spread").finalTable();

        db.assertRows(select(spread.column("tags", List.class)).from(spread).sample(0.5).build(), row(List.of("x", "y")));
    }

    @Test
    void finalWithPrewhere(TestDatabase db) {
        Table items = ITEMS.finalTable();

        db.assertRows(select(count()).from(items).prewhere(items.column("id", Long.class).gt(1L)).build(), row(2));
    }

    @Test
    void sample(TestDatabase db) {
        createSpreadTable(db);

        db.assertRows(select(count()).from(SPREAD).sample(1.0).build(), row(3));
        db.assertRows(select(SPREAD_ID).from(SPREAD).sample(0.5).build(), row(1), row(1));
        db.assertRows(select(SPREAD_ID).from(SPREAD).sample(0.00001).build(), row(1), row(1));
    }

    @Test
    @KnownDefect(code = 62, message = "(SAMPLE): SAMPLE 0.5", reason = "SAMPLE is rendered after JOIN and ARRAY JOIN instead of after the FROM table")
    void sampleWithJoin(TestDatabase db) {
        createSpreadTable(db);

        db.assertRows(select(OWNER).from(SPREAD).leftJoin(O).on(SPREAD_ID, OWNER_ITEM).sample(0.5).build(), row("kim"), row("kim"));
    }

    @Test
    @KnownDefect(code = 62, message = "(SAMPLE): SAMPLE 0.5", reason = "SAMPLE is rendered after JOIN and ARRAY JOIN instead of after the FROM table")
    void sampleWithArrayJoin(TestDatabase db) {
        createSpreadTable(db);
        var tags = SPREAD.arrayColumn("tags", String.class);

        db.assertRows(select(tags).from(SPREAD).arrayJoin(tags).sample(0.5).build(), row("x"), row("y"), row("old"));
    }

    @Test
    void innerJoin(TestDatabase db) {
        db.assertRows(select(OWNER, V).from(I).innerJoin(O).on(ID, OWNER_ITEM).where(V.gt(10)).build(), row("kim", 11), row("lee", 20));
    }

    @Test
    void leftJoin(TestDatabase db) {
        db.assertRows(
            select(ID, OWNER).from(I).leftJoin(O).on(ID, OWNER_ITEM).where(V.gt(10)).build(),
            row(1, "kim"), row(2, "lee"), row(3, "")
        );
    }

    @Test
    void severalJoins(TestDatabase db) {
        Table other = Table.of("owners").as("o2");

        db.assertRows(
            select(OWNER, other.column("owner", String.class)).from(I)
                .innerJoin(O).on(ID, OWNER_ITEM)
                .leftJoin(other).on(ID, other.column("item_id", Long.class))
                .where(V.gt(10))
                .build(),
            row("kim", "kim"), row("lee", "lee")
        );
    }

    @Test
    void arrayJoin(TestDatabase db) {
        db.assertRows(select(ID, TAGS).from(I).arrayJoin(TAGS).build(), row(1, "x"), row(1, "y"), row(1, "old"), row(2, "x"));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: equal references are not recognized")
    void arrayJoinWithAlias(TestDatabase db) {
        assertRowsWithAndWithoutValidation(
            db,
            select(ref("tag", String.class), count()).from(I).arrayJoin(TAGS.as("tag")).groupBy(ref("tag", String.class)).build(),
            row("x", 2), row("y", 1), row("old", 1)
        );
    }

    @Test
    void joinWithArrayJoin(TestDatabase db) {
        db.assertRows(
            select(OWNER, TAGS).from(I).innerJoin(O).on(ID, OWNER_ITEM).arrayJoin(TAGS).where(V.gt(10)).build(),
            row("kim", "x"), row("kim", "y"), row("lee", "x")
        );
    }

    @Test
    void prewhere(TestDatabase db) {
        db.assertRows(select(V).from(I).prewhere(ID.gt(1L)).where(GRP.eq("a")).build(), row(20));
        db.assertRows(select(V).from(I).prewhereIfPresent(ID.eq(3L)).build(), row(30));
        db.assertRows(select(count()).from(I).prewhereIfPresent(null).build(), row(4));
    }

    @Test
    void prewhereWithJoinAndArrayJoin(TestDatabase db) {
        db.assertRows(
            select(OWNER, TAGS).from(I).innerJoin(O).on(ID, OWNER_ITEM).arrayJoin(TAGS).prewhere(V.gt(10)).where(GRP.eq("a")).build(),
            row("kim", "x"), row("kim", "y"), row("lee", "x")
        );
    }

    @Test
    void whereIfPresent(TestDatabase db) {
        db.assertRows(select(count()).from(I).whereIfPresent(null).build(), row(4));
        db.assertRows(select(count()).from(I).whereIfPresent(GRP.eq("b")).build(), row(1));
    }

    @Test
    void groupByAndHaving(TestDatabase db) {
        db.assertRows(select(GRP, count()).from(I).groupBy(GRP).having(count().gt(param(1L, Long.class))).build(), row("a", 3));
        db.assertRows(select(GRP).from(I).groupBy(GRP).havingIfPresent(null).build(), row("a"), row("b"));
        db.assertRows(select(GRP).from(I).groupBy(GRP).havingIfPresent(GRP.eq("b").and(count().gt(0L))).build(), row("b"));
    }

    @Test
    void groupByExpressionWithParameter(TestDatabase db) {
        var bucket = function("intDiv", Long.class, V, param(15, Integer.class));

        db.assertRows(select(bucket, count()).from(I).groupBy(bucket).build(), row(0, 2), row(1, 1), row(2, 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: an aliased group key")
    void groupByAliasedSelection(TestDatabase db) {
        assertRowsWithAndWithoutValidation(db, select(GRP.as("g"), count()).from(I).groupBy(GRP).build(), row("a", 3), row("b", 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: grouping by a selection alias")
    void groupByAliasReference(TestDatabase db) {
        assertRowsWithAndWithoutValidation(db, select(GRP.as("g"), count()).from(I).groupBy(ref("g", String.class)).build(), row("a", 3), row("b", 1));
    }

    @Test
    void groupBySameAliasedExpression(TestDatabase db) {
        var group = GRP.as("g");

        db.assertRows(select(group, count()).from(I).groupBy(group).build(), row("a", 3), row("b", 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: a literal selection")
    void groupedQueryWithLiteralSelection(TestDatabase db) {
        assertRowsWithAndWithoutValidation(db, select(GRP, literal(1, Integer.class), count()).from(I).groupBy(GRP).build(), row("a", 1, 3), row("b", 1, 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: a function of a group key")
    void groupedQueryWithFunctionOfGroupKey(TestDatabase db) {
        assertRowsWithAndWithoutValidation(db, select(function("upper", String.class, GRP), count()).from(I).groupBy(GRP).build(), row("A", 3), row("B", 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: a function over an aggregate")
    void functionOverAggregateInGroupedQuery(TestDatabase db) {
        assertRowsWithAndWithoutValidation(
            db,
            select(GRP, function("toString", String.class, count())).from(I).groupBy(GRP).build(),
            row("a", "3"), row("b", "1")
        );
    }

    @Test
    @KnownDefect(message = "[HAVING_EXPRESSION_NOT_GROUPED]", reason = "Validation rejects HAVING on an aggregate alias that the server accepts")
    void havingByAliasReference(TestDatabase db) {
        assertRowsWithAndWithoutValidation(
            db,
            select(GRP, count().as("c")).from(I).groupBy(GRP).having(ref("c", Long.class).gt(1L)).build(),
            row("a", 3)
        );
    }

    @Test
    void orderByAndLimit(TestDatabase db) {
        db.assertRowsInOrder(select(V).from(I).orderBy(V.desc()).limit(2).build(), row(30), row(20));
    }

    @Test
    @KnownDefect(code = 46, message = "function with name `rowNumber` does not exist", reason = "rowNumber renders rowNumber() instead of row_number()")
    void rowNumberWindow(TestDatabase db) {
        db.assertRows(
            select(V, rowNumber(window().partitionBy(GRP).orderBy(V.desc()))).from(I).build(),
            row(20, 1), row(11, 2), row(10, 3), row(30, 1)
        );
    }

    @Test
    void aggregateWindows(TestDatabase db) {
        db.assertRows(
            select(V, sum(V).over(window().partitionBy(GRP).orderBy(V.asc())), count().over(window().partitionBy(GRP)), sum(V).over(WindowSpec.empty())).from(I).build(),
            row(10, 10, 3, 71), row(11, 21, 3, 71), row(20, 41, 3, 71), row(30, 30, 1, 71)
        );
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation rejects a grouped query that the server accepts: a window function")
    void windowOverGroupedQuery(TestDatabase db) {
        assertRowsWithAndWithoutValidation(
            db,
            select(GRP, sum(count()).over(window().orderBy(GRP.asc()))).from(I).groupBy(GRP).build(),
            row("a", 3), row("b", 4)
        );
    }

    @Test
    void cte(TestDatabase db) {
        Query latest = select(ID.as("id"), V.as("v")).from(I).where(V.gt(10)).build();
        Query owned = select(OWNER_ITEM.as("id"), OWNER.as("owner")).from(O).build();
        Table l = Table.of("latest").as("l");
        Table w = Table.of("owned").as("w");

        db.assertRows(
            select(w.column("owner", String.class), l.column("v", Integer.class))
                .with(with("latest", latest), with("owned", owned))
                .from(l)
                .innerJoin(w).on(l.column("id", Long.class), w.column("id", Long.class))
                .where(l.column("v", Integer.class).lt(20))
                .build(),
            row("kim", 11)
        );
    }

    @Test
    @KnownDefect(code = 60, message = "Unknown table expression identifier 'inner_items'", reason = "WITH of a CTE query is dropped")
    void cteInsideCte(TestDatabase db) {
        Table inner = Table.of("inner_items");
        Table outer = Table.of("outer_items");
        Query innerQuery = select(ID.as("id")).from(I).where(V.gt(10)).build();
        Query outerQuery = select(inner.column("id", Long.class)).with(with("inner_items", innerQuery)).from(inner).build();

        db.assertRows(select(count()).with(with("outer_items", outerQuery)).from(outer).build(), row(3));
    }

    @Test
    @KnownDefect(message = "[[1]]", reason = "UNION ALL of a CTE query is dropped")
    void unionAllInsideCte(TestDatabase db) {
        Query both = select(ID.as("id")).from(I).where(ID.eq(2L)).unionAll(select(OWNER_ITEM).from(O).build()).build();

        db.assertRows(select(count()).with(with("both_ids", both)).from(Table.of("both_ids")).build(), row(3));
    }

    @Test
    void unionAll(TestDatabase db) {
        db.assertRows(
            select(ID).from(I).where(ID.eq(1L)).unionAll(select(OWNER_ITEM).from(O).build()).build(),
            row(1), row(1), row(1), row(2)
        );
    }

    @Test
    @KnownDefect(code = 558, message = "Expected ALL or DISTINCT after UNION", reason = "union renders UNION without DISTINCT")
    void unionDistinct(TestDatabase db) {
        db.assertRows(select(ID).from(I).union(select(OWNER_ITEM).from(O).build()).build(), row(1), row(2), row(3));
    }

    @Test
    @KnownDefect(message = "could not find the following elements:\n  [[2]]", reason = "UNION ALL of a UNION branch is dropped")
    void unionAllInsideBranch(TestDatabase db) {
        Query branch = select(OWNER_ITEM).from(O).where(OWNER_ITEM.eq(1L)).unionAll(select(OWNER_ITEM).from(O).where(OWNER_ITEM.eq(2L)).build()).build();

        db.assertRows(select(ID).from(I).where(ID.eq(3L)).unionAll(branch).build(), row(3), row(1), row(2));
    }

    @Test
    @KnownDefect(code = 60, message = "Unknown table expression identifier 'branch_ids'", reason = "WITH of a UNION branch is dropped")
    void cteInsideUnionBranch(TestDatabase db) {
        Table ids = Table.of("branch_ids");
        Query branch = select(ids.column("id", Long.class))
            .with(with("branch_ids", select(OWNER_ITEM.as("id")).from(O).build()))
            .from(ids)
            .build();

        db.assertRows(select(ID).from(I).where(ID.eq(3L)).unionAll(branch).build(), row(3), row(1), row(2));
    }

    @Test
    void settings(TestDatabase db) {
        var threads = function("toUInt64", Long.class, function("getSetting", Long.class, literal("max_threads", String.class)));
        var memory = function("getSetting", Long.class, literal("max_memory_usage", String.class));
        var cache = function("toUInt8", Integer.class, function("getSetting", Integer.class, literal("use_uncompressed_cache", String.class)));

        db.assertRows(
            select(threads, memory, cache).from(O).limit(1).settings(maxThreads(3), maxMemoryUsage(268_435_456L), useUncompressedCache(true)).build(),
            row(3, 268_435_456, 1)
        );
        db.assertRows(select(cache).from(O).limit(1).settings(useUncompressedCache(false)).build(), row(0));
    }

    @Test
    void stringSetting(TestDatabase db) {
        var overflowMode = function("toString", String.class, function("getSetting", String.class, literal("join_overflow_mode", String.class)));

        db.assertRows(select(overflowMode).from(O).limit(1).settings(Setting.of("join_overflow_mode", "break")).build(), row("break"));
    }

    @Test
    @KnownDefect(message = "elements not expected:\n  [[0]]", reason = "SETTINGS apply to the first UNION ALL branch only")
    void settingsWithUnionAll(TestDatabase db) {
        var memory = function("getSetting", Long.class, literal("max_memory_usage", String.class));
        Query other = select(memory).from(O).limit(1).build();

        db.assertRows(
            select(memory).from(O).limit(1).settings(maxMemoryUsage(268_435_456L)).unionAll(other).build(),
            row(268_435_456), row(268_435_456)
        );
    }

    @Test
    void everyStringRenderer(TestDatabase db) {
        Query query = select(OWNER).from(O).where(OWNER.eq("kim")).build();
        RenderOptions pretty = RenderOptions.pretty();

        for (String sql : List.of(
            render(query), render(query, pretty), renderValidated(query), renderValidated(query, pretty), renderValidatedQuery(query, pretty).sql()
        )) {
            db.assertRows(new RenderedQuery(sql, List.of("kim")), row("kim"));
        }
    }

    @Test
    void executorsWithTimeout(TestDatabase db) {
        Query query = select(OWNER).from(O).where(OWNER.eq("kim")).build();

        assertThat(new JdbcQueryFetcher(db.dataSource(), 5).fetch(query, (resultSet, rowNumber) -> resultSet.getString(1))).containsExactly("kim");
        new SafeQueryExecutor(new JdbcRenderedQueryExecutor(db.dataSource(), 5)).execute(query);
    }

    @Test
    void withAfterFromAndValidatedQuery(TestDatabase db) {
        Table ids = Table.of("ids");
        Query query = select(count()).with(with("ids", select(OWNER_ITEM.as("id")).from(O).build())).with().from(ids).with().build();

        assertThat(analyze(query).errors()).isEmpty();
        db.assertRows(validateOrThrow(query), row(2));
    }

    /** SAMPLE BY keeps the lowest part of the UInt64 range, so a sample of 0.5 drops the row with the highest id. */
    private static void createSpreadTable(TestDatabase db) {
        var spread = db.table("spread", "id UInt64, tags Array(String), version UInt8", "ReplacingMergeTree(version) ORDER BY id SAMPLE BY id");
        db.execute("SYSTEM STOP MERGES spread");
        spread.insert("(1, ['x', 'y'], 2)", "(18446744073709551615, ['z'], 1)").insert("(1, ['old'], 1)");
    }

    @SafeVarargs
    private static void assertRowsWithAndWithoutValidation(TestDatabase db, Query query, List<Object>... expected) {
        db.assertRows(new ClickHouseRenderer().render(query), expected);
        db.assertRows(query, expected);
    }
}

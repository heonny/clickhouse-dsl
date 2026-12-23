package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.ArrayColumn;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs table modifiers, aliased expressions, and join conditions in every place they can appear.
 *
 * <p>{@code items} keeps the latest version per id: (1, a, 11, [x, y]), (2, a, 20, [x]), and
 * (18446744073709551615, b, 30, [z]). The highest id is outside a sample of 0.5.
 */
@ServerTest
class RenderedClauseServerTest {

    private static final Table I = Table.of("items").as("i");
    private static final Table O = Table.of("owners").as("o");
    private static final Column<Long> ID = I.column("id", Long.class);
    private static final Column<String> GRP = I.column("grp", String.class);
    private static final Column<Integer> V = I.column("v", Integer.class);
    private static final ArrayColumn<String> TAGS = I.arrayColumn("tags", String.class);
    private static final Column<Long> OWNER_ITEM = O.column("item_id", Long.class);
    private static final Column<String> OWNER = O.column("owner", String.class);

    @BeforeEach
    void createTables(TestDatabase db) {
        var items = db.table(
            "items",
            "id UInt64, grp String, v UInt32, tags Array(String), version UInt8",
            "ReplacingMergeTree(version) ORDER BY id SAMPLE BY id"
        );
        db.execute("SYSTEM STOP MERGES items");
        items.insert("(1, 'a', 11, ['x', 'y'], 2)", "(2, 'a', 20, ['x'], 1)", "(18446744073709551615, 'b', 30, ['z'], 1)")
            .insert("(1, 'a', 10, ['old'], 1)");
        var owners = db.table("owners", "item_id UInt64, owner String, version UInt8", "ReplacingMergeTree(version) ORDER BY item_id");
        db.execute("SYSTEM STOP MERGES owners");
        owners.insert("(1, 'kim', 2)", "(2, 'lee', 1)").insert("(1, 'old', 1)");
    }

    @Test
    void finalOnBothJoinedTables(TestDatabase db) {
        Query query = select(OWNER, V).from(I.finalTable()).innerJoin(O.finalTable()).on(ID, OWNER_ITEM).build();

        db.assertRows(query, row("kim", 11), row("lee", 20));
    }

    @Test
    void finalReadsTheSameRowsWhicheverIsCalledFirst(TestDatabase db) {
        Table finalFirst = Table.of("items").finalTable().as("f");

        db.assertRows(select(finalFirst.column("v", Integer.class)).from(finalFirst).build(), row(11), row(20), row(30));
    }

    @Test
    void sampleAppliesToTheFromTableBeforeJoinAndArrayJoin(TestDatabase db) {
        Query query = select(OWNER, TAGS)
            .from(I.finalTable())
            .innerJoin(O.finalTable()).on(ID, OWNER_ITEM)
            .arrayJoin(TAGS)
            .sample(0.5)
            .build();

        db.assertRows(query, row("kim", "x"), row("kim", "y"), row("lee", "x"));
    }

    @Test
    void sampleRatioKeepsItsPlaceAmongParameters(TestDatabase db) {
        Query query = select(param("first", String.class), V)
            .with(with("unused", select(count()).from(O).where(OWNER_ITEM.eq(77L)).build()))
            .from(I.finalTable())
            .leftJoin(O.finalTable()).on(function("plus", Long.class, ID, param(1L, Long.class)), OWNER_ITEM)
            .arrayJoin(function("arrayConcat", List.class, TAGS, param(List.of("extra"), List.class)).as("tag"))
            .sample(0.5)
            .prewhere(ID.lt(100L))
            .where(ref("tag", String.class).eq("extra").and(OWNER.eq("lee")))
            .limit(5)
            .build();

        db.assertRows(query, row("first", 11));
        assertThat(renderValidatedQuery(query).parameters())
            .containsExactly(77L, "first", 0.5, 1L, List.of("extra"), 100L, "extra", "lee", 5);
    }

    @Test
    void rowNumberRestartsPerPartition(TestDatabase db) {
        Query query = select(V, rowNumber(window().partitionBy(GRP).orderBy(V.desc())).as("rank")).from(I.finalTable()).build();

        db.assertRows(query, row(20, 1), row(11, 2), row(30, 1));
    }

    @Test
    void aliasedExpressionInRowFilters(TestDatabase db) {
        var amount = V.as("amount");

        db.assertRows(select(amount).from(I.finalTable()).where(amount.gt(15)).build(), row(20), row(30));
        db.assertRows(select(amount).from(I).prewhere(amount.gt(10)).build(), row(11), row(20), row(30));
        db.assertRows(select(GRP).from(I).where(amount.eq(30)).build(), row("b"));
    }

    @Test
    void aliasedExpressionAsJoinKey(TestDatabase db) {
        Query query = select(OWNER, ID.as("key")).from(I.finalTable()).innerJoin(O.finalTable()).on(ID.as("key"), OWNER_ITEM.as("owner_key")).build();

        db.assertRows(query, row("kim", 1), row("lee", 2));
    }

    @Test
    void aliasedExpressionAsArgument(TestDatabase db) {
        var amount = V.as("amount");
        Query query = select(
                function("toString", String.class, amount),
                divide(amount, literal(2, Integer.class)),
                function("negate", Integer.class, function("negate", Integer.class, amount).as("inner"))
            )
            .from(I.finalTable())
            .where(ID.eq(2L))
            .build();

        db.assertRows(query, row("20", 10.0, 20));
    }

    @Test
    void aliasInsideASelectedFunctionIsReadByGroupBy(TestDatabase db) {
        ClickHouseRenderer renderer = new ClickHouseRenderer();

        db.assertRows(renderer.render(groupedByNestedAlias()), row("A", 2), row("B", 1));
        db.assertRows(renderer.render(groupedByNestedAlias(), RenderOptions.pretty()), row("A", 2), row("B", 1));
    }

    @Test
    @KnownDefect(message = "[GROUP_BY_MISMATCH]", reason = "Validation does not register an alias nested inside a selected function")
    void aliasInsideASelectedFunctionPassesValidation(TestDatabase db) {
        db.assertRows(groupedByNestedAlias(), row("A", 2), row("B", 1));
    }

    @Test
    void aliasInsideASelectedOperandIsReadByOtherItems(TestDatabase db) {
        var amount = V.as("amount");
        var large = V.gt(15).as("large");
        Query query = select(
                divide(amount, literal(2, Integer.class)),
                amount.gte(20),
                allOf(large, ID.eq(2L)),
                large.eq(literal(true, Boolean.class)),
                ref("amount", Integer.class),
                ref("large", Boolean.class)
            )
            .from(I.finalTable())
            .where(ID.lt(100L))
            .build();

        db.assertRows(query, row(5.5, 0, 0, 0, 11, 0), row(10.0, 1, 1, 1, 20, 1));
    }

    @Test
    void repeatedAliasInSelectKeepsOneDefinition(TestDatabase db) {
        var shifted = function("plus", Integer.class, V, param(100, Integer.class)).as("shifted");
        Query query = select(shifted, function("toString", String.class, shifted), divide(shifted, shifted))
            .from(I.finalTable()).where(shifted.gt(115)).build();

        db.assertRows(query, row(120, "120", 1.0), row(130, "130", 1.0));
    }

    @Test
    void aliasedExpressionInAggregateWindowAndSortKeys(TestDatabase db) {
        var amount = V.as("amount");
        var group = GRP.as("g");
        var total = sum(amount).as("total");

        db.assertRowsInOrder(
            select(group, total).from(I.finalTable()).groupBy(group).having(total.gt(literal(30, Integer.class)))
                .orderBy(new Sort(total, SortDirection.DESC)).build(),
            row("a", 31)
        );
        db.assertRowsInOrder(
            select(amount, sum(amount).over(window().partitionBy(group).orderBy(new Sort(amount, SortDirection.ASC))))
                .from(I.finalTable()).orderBy(new Sort(amount, SortDirection.DESC)).build(),
            row(30, 30), row(20, 31), row(11, 11)
        );
    }

    @Test
    void aliasedExpressionBindsItsParametersAtEveryUse(TestDatabase db) {
        var shifted = function("plus", Integer.class, V, param(100, Integer.class)).as("shifted");
        Query query = select(shifted).from(I.finalTable()).where(shifted.gt(115)).orderBy(new Sort(shifted, SortDirection.DESC)).build();

        db.assertRowsInOrder(query, row(130), row(120));
    }

    @Test
    void aliasNamedLikeItsColumnStillReadsTheColumn(TestDatabase db) {
        var half = divide(V, literal(2, Integer.class)).as("v");

        db.assertRows(select(half).from(I.finalTable()).where(half.gt(9.0)).build(), row(10.0), row(15.0));
    }

    @Test
    void repeatedNondeterministicExpressionKeepsOneValuePerRow(TestDatabase db) {
        var random = function("rand", Long.class).as("r");
        Table numbers = Table.of("many");
        db.table("many", "n UInt32").insertSelect("SELECT number FROM numbers(10000)");
        Query filtered = select(random).from(numbers).where(random.lt(1_000_000_000L)).build();
        Table result = Table.of("filtered");

        db.assertRows(
            select(count()).with(with("filtered", filtered)).from(result).where(result.column("r", Long.class).gte(1_000_000_000L)).build(),
            row(0)
        );
    }

    @Test
    void groupByDefinesAnAliasThatOtherClausesRead(TestDatabase db) {
        Query query = select(ref("g", String.class), count()).from(I.finalTable()).groupBy(GRP.as("g")).orderBy(ref("g", String.class).asc()).build();

        db.assertRowsInOrder(query, row("a", 2), row("b", 1));
    }

    @Test
    void booleanJoinKeysKeepTheirGrouping(TestDatabase db) {
        db.table("l", "a UInt8, b UInt8").insert("(1, 1)", "(1, 2)");
        db.table("r", "c UInt8, d UInt8").insert("(5, 5)", "(0, 3)");
        Table l = Table.of("l");
        Table r = Table.of("r");
        var a = l.column("a", Integer.class);
        var c = r.column("c", Integer.class);
        var leftKey = a.eq(l.column("b", Integer.class));
        var rightKey = c.eq(r.column("d", Integer.class));

        db.assertRows(select(l.column("b", Integer.class), c).from(l).innerJoin(r).on(leftKey, rightKey).build(), row(1, 5), row(2, 0));
        db.assertRows(
            select(l.column("b", Integer.class), c).from(l).innerJoin(r).on(leftKey.as("lk"), rightKey.as("rk")).build(),
            row(1, 5), row(2, 0)
        );
    }

    @Test
    void unionBranchSettingsAreRejectedAndOuterSettingsCoverEveryBranch(TestDatabase db) {
        var memory = function("getSetting", Long.class, literal("max_memory_usage", String.class));
        Query plain = select(memory).from(O).limit(1).build();
        Query limited = select(memory).from(O).limit(1).settings(maxMemoryUsage(268_435_456L)).build();
        ClickHouseRenderer renderer = new ClickHouseRenderer();

        Query settingsOnBranch = select(memory).from(O).limit(1).unionAll(limited).build();
        assertThatThrownBy(() -> renderer.render(settingsOnBranch)).hasMessageContaining("UNION branch must not declare SETTINGS");
        assertThatThrownBy(() -> renderer.render(settingsOnBranch, RenderOptions.pretty())).hasMessageContaining("UNION branch must not declare SETTINGS");
        assertThatThrownBy(() -> render(explain(ExplainType.PLAN, settingsOnBranch)))
            .hasMessageContaining("UNION branch must not declare SETTINGS");

        Query outer = select(memory).from(O).limit(1).settings(maxMemoryUsage(268_435_456L)).unionAll(plain).unionAll(plain).build();
        db.assertRows(renderer.render(outer), row(268_435_456), row(268_435_456), row(268_435_456));
    }

    private static Query groupedByNestedAlias() {
        return select(function("upper", String.class, GRP.as("u")), count())
            .from(I.finalTable())
            .groupBy(ref("u", String.class))
            .build();
    }
}

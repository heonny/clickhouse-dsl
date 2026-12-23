package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Join;
import io.github.heonny.clickhousedsl.model.JoinType;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Fixes what an alias means for every pair of places that can define and read it.
 *
 * <p>Queries are rendered without validation, so that a cell shows what the server does.
 * {@code t} holds (1, a, 10, [3, 1]), (2, a, 20, [2]), and (3, b, 30, []).
 */
@ServerTest
class AliasServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Long> ID = T.column("id", Long.class);
    private static final Column<Long> V = T.column("v", Long.class);
    private static final Column<String> S = T.column("s", String.class);
    private static final Column<List> A = T.column("a", List.class);
    private static final Expression<Long> NEGATED = negate(V);
    private static final Setting PREFER_COLUMNS = Setting.of("prefer_column_name_to_alias", 1);

    /** A place that can hold an expression. */
    enum Place {
        SELECT_ITEM, SELECT_ARGUMENT, SELECT_OPERAND, SELECT_RIGHT_OPERAND, WHERE, PREWHERE, JOIN_ON, JOIN_ON_RIGHT, ARRAY_JOIN_ARGUMENT, GROUP_BY, HAVING, ORDER_BY,
        WINDOW_PARTITION, WINDOW_ORDER
    }

    @BeforeEach
    void createTables(TestDatabase db) {
        db.table("t", "id Int64, s String, v Int64, a Array(Int64)", "MergeTree ORDER BY id")
            .insert("(1, 'a', 10, [3, 1])", "(2, 'a', 20, [2])", "(3, 'b', 30, [])");
        // 20 and 30 match rows only if a key named v reads the column instead of the alias.
        db.table("o", "k Int64").insert("(-10)", "(-20)", "(20)", "(30)");
    }

    /** The alias object is used twice, so the query must return what it returns without any alias. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void sameObjectInTwoPlaces(Place first, TestDatabase db) {
        SoftAssertions cells = new SoftAssertions();
        for (Place second : Place.values()) {
            for (Expression<Long> alias : List.of(V_NEGATED_AS_N, V_NEGATED_AS_V)) {
                assertSameAsWithoutAlias(cells, db, first, alias, second, alias);
            }
        }
        cells.assertAll();
    }

    /** One place defines the alias and the other reads it by name. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void referenceByName(Place definition, TestDatabase db) {
        SoftAssertions cells = new SoftAssertions();
        for (Place reader : Place.values()) {
            if (definition == Place.ARRAY_JOIN_ARGUMENT && (reader == Place.JOIN_ON || reader == Place.JOIN_ON_RIGHT)) {
                continue; // See joinConditionCannotReadAnAliasFromArrayJoin.
            }
            assertSameAsWithoutAlias(cells, db, definition, V_NEGATED_AS_N, reader, ref("n", Long.class));
            assertSameAsWithoutAlias(cells, db, definition, V_NEGATED_AS_V, reader, ref("v", Long.class));
        }
        cells.assertAll();
    }

    /** The server option makes a bare name read the column, but the alias object still means its own expression. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void sameObjectWhenTheServerPrefersColumnNames(Place first, TestDatabase db) {
        SoftAssertions cells = new SoftAssertions();
        for (Place second : Place.values()) {
            for (Expression<Long> alias : List.of(V_NEGATED_AS_N, V_NEGATED_AS_V)) {
                assertSameAsWithoutAlias(cells, db, first, alias, second, alias, PREFER_COLUMNS);
            }
        }
        cells.assertAll();
    }

    private static final Expression<Long> V_NEGATED_AS_N = NEGATED.as("n");
    private static final Expression<Long> V_NEGATED_AS_V = negate(ref("v", Long.class)).as("v");

    @Test
    void aliasReusesItsColumnName(TestDatabase db) {
        var half = divide(ref("v", Long.class), literal(2L, Long.class)).as("v");
        assertRows(db, select(half).from(T).where(half.gt(7.0)).build(), row(10.0), row(15.0));

        var bucket = function("intDiv", Long.class, ref("v", Long.class), literal(20L, Long.class)).as("v");
        assertRows(db, select(bucket, count()).from(T).groupBy(bucket).build(), row(0, 1), row(1, 2));

        var marked = function("concat", String.class, ref("s", String.class), literal("!", String.class)).as("s");
        assertRows(db, select(marked).from(T).where(marked.eq("a!")).build(), row("a!"), row("a!"));

        var total = negate(sum(ref("v", Long.class))).as("v");
        assertRows(db, select(S, total).from(T).groupBy(S).having(total.lt(-29L)).build(), row("a", -30), row("b", -30));
    }

    @Test
    void groupByAnAliasThatReusesItsColumnName(TestDatabase db) {
        var bucket = function("intDiv", Long.class, ref("v", Long.class), literal(20L, Long.class)).as("v");

        for (Setting[] settings : List.of(new Setting[0], new Setting[] {PREFER_COLUMNS})) {
            assertRows(db, select(bucket, count()).from(T).groupBy(bucket).settings(settings).build(), row(0, 1), row(1, 2));
        }
    }

    @Test
    void bareNameReadsTheColumnWhenTheServerPrefersColumnNames(TestDatabase db) {
        var half = divide(ref("v", Long.class), literal(2L, Long.class)).as("v");
        Query byName = select(half).from(T).where(ref("v", Long.class).gt(15L)).settings(PREFER_COLUMNS).build();

        assertRows(db, byName, row(10.0), row(15.0));
        assertRows(db, select(half).from(T).where(ref("v", Long.class).gt(14L)).build(), row(15.0));
    }

    /** Without the parentheses, ClickHouse gives the name to everything before it in the operation. */
    @Test
    void aliasOfALaterOperandNamesOnlyThatOperand(TestDatabase db) {
        var name = V.as("n");
        Expression<Boolean> large = V.gt(15L).as("large");

        assertRows(
            db, select(divide(literal(60L, Long.class), name), ref("n", Long.class)).from(T).build(),
            row(6.0, 10), row(3.0, 20), row(2.0, 30)
        );
        assertRows(db, select(ID.eq(name), ref("n", Long.class)).from(T).build(), row(0, 10), row(0, 20), row(0, 30));
        assertRows(db, select(ID, ref("large", Boolean.class)).from(T).where(anyOf(ID.eq(1L), large)).build(), row(1, 0), row(2, 1), row(3, 1));
        assertRows(db, select(ID, ref("large", Boolean.class)).from(T).where(allOf(ID.gt(0L), large)).build(), row(2, 1), row(3, 1));
        assertRows(db, select(ID).from(T).where(allOf(large, ID.lt(3L))).build(), row(2));
        assertRows(db, select(ID).from(T).where(allOf(ID.gt(1L), name.gt(25L))).build(), row(3));
        assertRows(
            db, select(ID, ref("large", Boolean.class)).from(T).where(anyOf(ID.eq(3L), large, ID.eq(1L))).build(),
            row(1, 0), row(2, 1), row(3, 1)
        );
    }

    @Test
    void aggregateAlias(TestDatabase db) {
        var group = S.as("g");
        var total = sum(V).as("total");

        assertRowsInOrder(
            db,
            select(group, total).from(T).groupBy(group).having(total.gt(5L)).orderBy(desc(total), desc(group)).build(),
            row("b", 30), row("a", 30)
        );
        assertRejected(db, select(count().as("c")).from(T).where(ref("c", Long.class).gt(1L)).build(), 184);
        var counted = count().as("c");
        assertRejected(db, select(counted).from(T).where(counted.gt(1L)).build(), 184);
        var position = rowNumber(window()).as("p");
        assertRejected(db, select(position).from(T).where(position.eq(1L)).build(), 184);
        assertRejected(db, select(S, rowNumber(window().orderBy(S.asc())).as("p")).from(T).groupBy(S).having(ref("p", Long.class).eq(1L)).build(), 184);
    }

    @Test
    void aliasDefinedOnlyInsideASelectedFunction(TestDatabase db) {
        Query query = select(function("upper", String.class, S.as("u")), count()).from(T).groupBy(ref("u", String.class)).build();

        assertRows(db, query, row("A", 2), row("B", 1));
    }

    @Test
    void sortKeyAliasTakesTheNameOfAColumn(TestDatabase db) {
        // The name s means the sort key in the whole query, as it does in ClickHouse.
        assertRowsInOrder(db, select(ref("s", Long.class)).from(T).orderBy(desc(V.as("s"))).build(), row(30), row(20), row(10));
        assertRows(db, select(ref("s", Long.class)).from(T).where(V.as("s").gt(15L)).build(), row(20), row(30));
    }

    @Test
    void sameObjectTwiceInSelect(TestDatabase db) {
        var shifted = function("plus", Long.class, V, param(5L, Long.class)).as("n");
        assertRows(
            db,
            select(shifted, function("toString", String.class, shifted), divide(shifted, shifted)).from(T).where(shifted.gt(20L)).build(),
            row(25, "25", 1.0), row(35, "35", 1.0)
        );

        var random = function("rand", Long.class).as("r");
        Query query = select(random.eq(random), ref("r", Long.class).lt(3_000_000_000L)).from(T).where(random.lt(3_000_000_000L)).build();
        assertThat(db.fetch(new ClickHouseRenderer().render(query))).allSatisfy(values -> assertThat(values).isEqualTo(row(1, 1)));
    }

    @Test
    void onlyTheOutermostOfTwoAliasesExists(TestDatabase db) {
        var renamed = V.as("a1").as("b1");

        assertRows(db, select(renamed).from(T).where(ref("b1", Long.class).gt(25L)).build(), row(30));
        assertRows(db, select(negate(renamed), ref("b1", Long.class)).from(T).where(renamed.gt(25L)).build(), row(-30, 30));
        assertRejected(db, select(renamed, ref("a1", Long.class)).from(T).build(), 47);
    }

    @Test
    void oneNameForDifferentExpressionsIsRejected(TestDatabase db) {
        assertRejected(db, select(V.as("x")).from(T).where(ID.as("x").gt(1L)).build(), 179);
        assertRejected(db, select(V.as("x"), ID.as("x")).from(T).build(), 179);
        assertRejected(db, select(V.as("x")).from(T).orderBy(desc(ID.as("x"))).build(), 179);
        assertRejected(db, select(function("toString", String.class, V.as("x")).as("x")).from(T).build(), 179);
    }

    @Test
    void equalExpressionsMayShareAName(TestDatabase db) {
        assertRowsInOrder(db, select(V.as("x")).from(T).where(V.as("x").gt(15L)).orderBy(desc(V.as("x"))).build(), row(30), row(20));
    }

    /** ARRAY JOIN gives its alias to the elements, while the alias object still means the array it wraps. */
    @Test
    void arrayJoinAlias(TestDatabase db) {
        var element = A.as("x");
        Expression<Long> elementName = ref("x", Long.class);
        Expression<Long> length = function("length", Long.class, element);

        assertRowsInOrder(db, select(ID, elementName).from(T).arrayJoin(element).orderBy(desc(elementName)).build(), row(1, 3), row(2, 2), row(1, 1));
        assertRows(db, select(ID).from(T).arrayJoin(element).where(elementName.gt(1L)).build(), row(1), row(2));
        assertRows(db, select(element).from(T).arrayJoin(element).build(), row(List.of(3, 1)), row(List.of(3, 1)), row(List.of(2)));
        assertRows(db, select(ID).from(T).arrayJoin(element).where(length.eq(2L)).build(), row(1), row(1));
        assertRows(db, select(element, count()).from(T).arrayJoin(element).groupBy(element).build(), row(List.of(3, 1), 2), row(List.of(2), 1));
        assertRows(db, select(negate(V).as("x")).from(T).arrayJoin(element).build(), row(-10), row(-10), row(-20));
        // Another expression with the same name wins over the element, and the server does not object.
        assertRows(db, select(V.as("x"), elementName).from(T).arrayJoin(element).build(), row(10, 10), row(10, 10), row(20, 20));
    }

    @Test
    void aliasInsideAnArrayJoinItem(TestDatabase db) {
        Query query = select(ref("m", List.class), ref("y", Long.class)).from(T).arrayJoin(function("arraySort", List.class, A.as("m")).as("y")).build();

        assertRows(db, query, row(List.of(3, 1), 1), row(List.of(3, 1), 3), row(List.of(2), 2));
    }

    @Test
    void joinConditionCannotReadAnAliasFromArrayJoin(TestDatabase db) {
        assertRejected(db, query(Place.ARRAY_JOIN_ARGUMENT, V_NEGATED_AS_N, Place.JOIN_ON, ref("n", Long.class)), 47);
    }

    @Test
    void cteAndOuterQueryUseTheSameName(TestDatabase db) {
        var name = NEGATED.as("n");
        Table c = Table.of("c");
        var inner = c.column("n", Long.class);
        Query cte = select(name).from(T).where(name.lt(-15L)).build();

        assertRows(db, select(negate(inner).as("n")).with(with("c", cte)).from(c).where(negate(inner).as("n").gt(25L)).build(), row(30));
        assertRows(db, select(name, count()).with(with("c", cte)).from(T).innerJoin(c).on(name, inner).groupBy(name).build(), row(-20, 1), row(-30, 1));
        assertRejected(db, select(ref("n", Long.class)).with(with("c", cte)).from(T).build(), 47);
    }

    @Test
    void unionBranchesHaveTheirOwnAliases(TestDatabase db) {
        var name = NEGATED.as("n");
        Query second = select(ID.as("n")).from(T).where(ID.as("n").gt(2L)).build();
        Query repeated = select(name).from(T).where(name.lt(-25L)).build();

        assertRows(db, select(name).from(T).where(name.gt(-15L)).unionAll(second).unionAll(repeated).build(), row(-10), row(3), row(-30));
        assertRejected(db, select(name).from(T).unionAll(select(ref("n", Long.class)).from(T).build()).build(), 47);
    }

    @Test
    void parametersFollowTheirPlaceholders(TestDatabase db) {
        var shifted = function("plus", Long.class, V, param(100L, Long.class)).as("n");
        Query query = select(param("first", String.class), shifted).from(T)
            .prewhere(shifted.gt(105L)).where(shifted.lt(125L).and(S.eq("a"))).orderBy(desc(shifted)).limit(1).build();

        assertRowsInOrder(db, query, row("first", 120));
        for (RenderOptions options : List.of(RenderOptions.compact(), RenderOptions.pretty())) {
            RenderedQuery rendered = new ClickHouseRenderer().render(query, options);

            // The parameter of the alias is bound again at every use.
            assertThat(rendered.parameters()).containsExactly("first", 100L, 100L, 105L, 100L, 125L, "a", 100L, 1);
            assertThat(db.fetch(new RenderedQuery(rendered.debugSql(), List.of()))).containsExactly(row("first", 120));
            assertThat(rendered.maskedDebugSql()).isEqualTo(rendered.sql().replace("?", "***"));
        }
    }

    private static void assertSameAsWithoutAlias(
        SoftAssertions cells, TestDatabase db, Place first, Expression<Long> firstUse, Place second, Expression<Long> secondUse, Setting... settings
    ) {
        List<List<Object>> expected = db.fetch(new ClickHouseRenderer().render(query(first, NEGATED, second, NEGATED, settings)));
        cells.assertThat(expected).as("%s, %s without alias", first, second).isNotEmpty();
        RenderedQuery compact = new ClickHouseRenderer().render(query(first, firstUse, second, secondUse, settings));
        RenderedQuery pretty = new ClickHouseRenderer().render(query(first, firstUse, second, secondUse, settings), RenderOptions.pretty());
        for (RenderedQuery rendered : List.of(compact, pretty)) {
            cells.assertThatCode(() -> {
                List<List<Object>> rows = db.fetch(rendered);
                assertThat(rows).containsExactlyInAnyOrderElementsOf(expected);
                if (first == Place.ORDER_BY || second == Place.ORDER_BY) {
                    // Only ids, because rows that tie on the sort key may swap their row numbers.
                    assertThat(rows.stream().map(List::getFirst)).containsExactlyElementsOf(expected.stream().map(List::getFirst).toList());
                }
            }).as("%s, then %s: %s", first, second, rendered.sql()).doesNotThrowAnyException();
        }
    }

    private static Query query(Place first, Expression<Long> firstUse, Place second, Expression<Long> secondUse, Setting... settings) {
        QueryParts parts = new QueryParts();
        parts.add(first, firstUse);
        parts.add(second, secondUse);
        return parts.build(List.of(settings));
    }

    /** Collects uses by clause, because the two places may be in the same clause or in any order. */
    private static final class QueryParts {
        private final List<Expression<?>> selections = new ArrayList<>(List.of(ID));
        private final List<Join> joins = new ArrayList<>();
        private final List<Expression<?>> arrayJoins = new ArrayList<>();
        private final List<Expression<Boolean>> prewhere = new ArrayList<>();
        private final List<Expression<Boolean>> where = new ArrayList<>();
        private final List<Expression<?>> groupBy = new ArrayList<>();
        private final List<Expression<Boolean>> having = new ArrayList<>();
        private final List<Sort> orderBy = new ArrayList<>();

        void add(Place place, Expression<Long> use) {
            switch (place) {
                case SELECT_ITEM -> selections.add(use);
                case SELECT_ARGUMENT -> selections.add(function("toString", String.class, use));
                case SELECT_OPERAND -> selections.add(divide(use, literal(4L, Long.class)));
                case SELECT_RIGHT_OPERAND -> selections.add(divide(literal(600L, Long.class), use));
                case WHERE -> where.add(use.lt(-15L));
                case PREWHERE -> prewhere.add(use.lt(-15L));
                case JOIN_ON -> joins.add(new Join(JoinType.INNER, nextJoinTable(), use, nextJoinTable().column("k", Long.class)));
                case JOIN_ON_RIGHT -> joins.add(new Join(JoinType.INNER, nextJoinTable(), nextJoinTable().column("k", Long.class), use));
                case ARRAY_JOIN_ARGUMENT -> {
                    String element = "y" + arrayJoins.size();
                    arrayJoins.add(function("array", List.class, use, use).as(element));
                    selections.add(ref(element, Long.class));
                }
                case GROUP_BY -> groupBy.add(use);
                case HAVING -> having.add(use.lt(-15L));
                case ORDER_BY -> orderBy.add(new Sort(use, SortDirection.ASC));
                case WINDOW_PARTITION -> selections.add(count().over(window().partitionBy(use.lt(-15L))));
                case WINDOW_ORDER -> selections.add(rowNumber(window().orderBy(new Sort(use, SortDirection.ASC))));
            }
        }

        Query build(List<Setting> settings) {
            if (!having.isEmpty() && groupBy.isEmpty()) {
                groupBy.add(V);
            }
            if (!groupBy.isEmpty()) {
                groupBy.add(ID);
                for (int index = 0; index < arrayJoins.size(); index++) {
                    groupBy.add(ref("y" + index, Long.class));
                }
            }
            return new Query(
                selections, List.of(), T, joins, arrayJoins, null, combined(prewhere), combined(where), groupBy, combined(having), orderBy,
                null, settings, List.of()
            );
        }

        private Table nextJoinTable() {
            return Table.of("o").as("o" + joins.size());
        }

        @SuppressWarnings("unchecked")
        private static Expression<Boolean> combined(List<Expression<Boolean>> conditions) {
            return allOf(conditions.toArray(new Expression[0]));
        }
    }

    private static Expression<Long> negate(Expression<Long> value) {
        return function("negate", Long.class, value);
    }

    private static Sort desc(Expression<?> expression) {
        return new Sort(expression, SortDirection.DESC);
    }

    @SafeVarargs
    private static void assertRows(TestDatabase db, Query query, List<Object>... expected) {
        assertThat(db.fetch(new ClickHouseRenderer().render(query))).containsExactlyInAnyOrder(expected);
        assertThat(db.fetch(new ClickHouseRenderer().render(query, RenderOptions.pretty()))).containsExactlyInAnyOrder(expected);
    }

    @SafeVarargs
    private static void assertRowsInOrder(TestDatabase db, Query query, List<Object>... expected) {
        assertThat(db.fetch(new ClickHouseRenderer().render(query))).containsExactly(expected);
        assertThat(db.fetch(new ClickHouseRenderer().render(query, RenderOptions.pretty()))).containsExactly(expected);
    }

    private static void assertRejected(TestDatabase db, Query query, int code) {
        assertThatThrownBy(() -> db.fetch(new ClickHouseRenderer().render(query))).rootCause().hasMessageContaining("Code: " + code);
    }
}

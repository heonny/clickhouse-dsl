package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;

import io.github.heonny.clickhousedsl.model.AggregateState;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Expressions;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs every expression factory and expression method. Rows of {@code t}: (1, a, 10), (2, a, 20), (3, b, 30). */
@ServerTest
class ExpressionServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Long> ID = T.column("id", Long.class);
    private static final Column<String> GRP = T.column("grp", String.class);
    private static final Column<Integer> V = T.column("v", Integer.class);

    @BeforeEach
    void createTable(TestDatabase db) {
        db.table("t", "id UInt64, grp String, v Int32", "MergeTree ORDER BY id").insert("(1, 'a', 10)", "(2, 'a', 20)", "(3, 'b', 30)");
    }

    @Test
    void columnComparisonsWithValues(TestDatabase db) {
        db.assertRows(idsWhere(V.eq(20)), row(2));
        db.assertRows(idsWhere(V.gt(20)), row(3));
        db.assertRows(idsWhere(V.gte(20)), row(2), row(3));
        db.assertRows(idsWhere(V.lt(20)), row(1));
        db.assertRows(idsWhere(V.lte(20)), row(1), row(2));
    }

    @Test
    void columnComparisonsWithExpressions(TestDatabase db) {
        Expression<Integer> twenty = literal(20, Integer.class);

        db.assertRows(idsWhere(V.eq(twenty)), row(2));
        db.assertRows(idsWhere(V.gt(twenty)), row(3));
        db.assertRows(idsWhere(V.gte(twenty)), row(2), row(3));
        db.assertRows(idsWhere(V.lt(twenty)), row(1));
        db.assertRows(idsWhere(V.lte(twenty)), row(1), row(2));
    }

    @Test
    void expressionComparisonsWithValues(TestDatabase db) {
        Expression<Integer> negated = function("negate", Integer.class, V);

        db.assertRows(idsWhere(negated.eq(-20)), row(2));
        db.assertRows(idsWhere(negated.gt(-20)), row(1));
        db.assertRows(idsWhere(negated.gte(-20)), row(1), row(2));
        db.assertRows(idsWhere(negated.lt(-20)), row(3));
        db.assertRows(idsWhere(negated.lte(-20)), row(2), row(3));
    }

    @Test
    void expressionComparisonsWithExpressions(TestDatabase db) {
        Expression<Integer> negated = function("negate", Integer.class, V);
        Expression<Integer> other = literal(-20, Integer.class);

        db.assertRows(idsWhere(negated.eq(other)), row(2));
        db.assertRows(idsWhere(negated.gt(other)), row(1));
        db.assertRows(idsWhere(negated.gte(other)), row(1), row(2));
        db.assertRows(idsWhere(negated.lt(other)), row(3));
        db.assertRows(idsWhere(negated.lte(other)), row(2), row(3));
    }

    @Test
    void logicalCombinationsKeepGrouping(TestDatabase db) {
        var first = ID.eq(1L);
        var second = ID.eq(2L);
        var small = V.lt(15);

        db.assertRows(idsWhere(first.or(second).and(small)), row(1));
        db.assertRows(idsWhere(first.or(second.and(small))), row(1));
        db.assertRows(idsWhere(first.and(small).or(second)), row(1), row(2));
        db.assertRows(idsWhere(Expressions.and(first, small)), row(1));
        db.assertRows(idsWhere(Expressions.or(first, second)), row(1), row(2));
        db.assertRows(idsWhere(allOf(null, V.gt(10), V.lt(30))), row(2));
        db.assertRows(idsWhere(anyOf(null, first, ID.eq(3L))), row(1), row(3));
    }

    @Test
    @KnownDefect(message = "[[0]]", reason = "A comparison operand is rendered without parentheses")
    void comparisonOperandIsAComparison(TestDatabase db) {
        db.table("flags", "flag UInt8, a UInt8, b UInt8").insert("(0, 1, 2)", "(1, 1, 2)", "(2, 0, 0)");
        Table flags = Table.of("flags");
        Column<Boolean> flag = flags.column("flag", Boolean.class);
        Column<Integer> b = flags.column("b", Integer.class);

        // flag = (a = b) holds for the first row only.
        db.assertRows(select(b).from(flags).where(flag.eq(flags.column("a", Integer.class).eq(b))).build(), row(2));
    }

    @Test
    void stringLiterals(TestDatabase db) {
        db.assertRows(selectOne(literal("it's", String.class)), row("it's"));
        db.assertRows(selectOne(literal("a?b", String.class), param(1, Integer.class)), row("a?b", 1));
        db.assertRows(selectOne(literal('x', Character.class)), row("x"));
        db.assertRows(selectOne(literal("한글", String.class)), row("한글"));
    }

    @Test
    @KnownDefect(message = "[[\"a\nb\"]]", reason = "Backslash is not escaped in string literals")
    void stringLiteralWithBackslash(TestDatabase db) {
        db.assertRows(selectOne(literal("a\\nb", String.class)), row("a\\nb"));
    }

    @Test
    @KnownDefect(message = "Missing quote: '", reason = "Backslash is not escaped in string literals, so the literal does not end")
    void stringLiteralWithTrailingBackslash(TestDatabase db) {
        db.assertRows(selectOne(literal("a\\", String.class)), row("a\\"));
    }

    @Test
    @KnownDefect(message = "a\n    b", reason = "Pretty rendering indents line breaks inside string literals of a CTE")
    void prettyRenderingKeepsLineBreakInsideCteLiteral(TestDatabase db) {
        Query inner = select(literal("a\nb", String.class).as("text")).from(T).limit(1).build();
        Table lines = Table.of("lines");

        db.assertRows(select(lines.column("text", String.class)).with(with("lines", inner)).from(lines).build(), row("a\nb"));
    }

    @Test
    void numericAndNullLiterals(TestDatabase db) {
        db.assertRows(
            selectOne(literal(-7, Integer.class), literal(1.5d, Double.class), literal(true, Boolean.class), literal(null, String.class)),
            row(-7, 1.5, 1, null)
        );
    }

    @Test
    @KnownDefect(message = "[[\"2021\"]]", reason = "A LocalDate literal renders as the subtraction 2026-04-01")
    void dateLiteral(TestDatabase db) {
        db.assertRows(selectOne(function("toString", String.class, literal(LocalDate.of(2026, 4, 1), LocalDate.class))), row("2026-04-01"));
    }

    @Test
    @KnownDefect(code = 62, message = "(:): :15))", reason = "A LocalDateTime literal renders without quotes")
    void dateTimeLiteral(TestDatabase db) {
        Expression<LocalDateTime> literal = literal(LocalDateTime.of(2026, 4, 1, 12, 30, 15), LocalDateTime.class);

        db.assertRows(selectOne(function("toYYYYMMDDhhmmss", Long.class, function("toDateTime", LocalDateTime.class, literal))), row(20260401123015L));
    }

    @Test
    @KnownDefect(code = 47, message = "Unknown expression or function identifier `x`", reason = "A List literal renders its elements without quotes")
    void arrayLiteral(TestDatabase db) {
        db.assertRows(selectOne(function("has", Integer.class, literal(List.of("x", "y"), List.class), literal("x", String.class))), row(1));
    }

    @Test
    void stringParameters(TestDatabase db) {
        for (String value : List.of("it's", "a?b", "a\\nb", "a\\", "a\nb", "한글", "")) {
            db.assertRows(selectOne(param(value, String.class)), row(value));
        }
    }

    @Test
    void numericBooleanAndNullParameters(TestDatabase db) {
        db.assertRows(
            selectOne(
                param(Long.MAX_VALUE, Long.class),
                param(1.5d, Double.class),
                function("toString", String.class, param(new BigDecimal("12.34"), BigDecimal.class)),
                function("toUInt8", Integer.class, param(true, Boolean.class)),
                param(null, String.class)
            ),
            row(Long.MAX_VALUE, 1.5, "12.34", 1, null)
        );
    }

    @Test
    void localDateParameter(TestDatabase db) {
        db.table("days", "id UInt8, day Date").insert("(1, '2026-04-01')", "(2, '2026-04-02')");
        Table days = Table.of("days");

        db.assertRows(
            select(days.column("id", Integer.class)).from(days).where(days.column("day", LocalDate.class).eq(LocalDate.of(2026, 4, 1))).build(),
            row(1)
        );
    }

    @Test
    @KnownDefect(message = "could not find the following elements", reason = "setObject moves a LocalDateTime from the JVM time zone to the server time zone")
    void localDateTimeParameter(TestDatabase db) {
        db.table("times", "id UInt8, at DateTime('UTC')").insert("(1, '2026-04-01 12:30:15')", "(2, '2026-04-02 00:00:00')");
        Table times = Table.of("times");
        LocalDateTime at = LocalDateTime.of(2026, 4, 1, 12, 30, 15);

        db.assertRows(
            select(times.column("id", Integer.class)).from(times).where(times.column("at", LocalDateTime.class).eq(at)).build(),
            row(1)
        );
    }

    @Test
    void arrayParameter(TestDatabase db) {
        db.assertRows(selectOne(function("has", Integer.class, param(List.of("x", "y"), List.class), literal("x", String.class))), row(1));
    }

    @Test
    void countAndSum(TestDatabase db) {
        db.assertRows(select(count(), sum(V)).from(T).build(), row(3, 60));
        db.assertRows(select(GRP, sum(V).as("total")).from(T).groupBy(GRP).build(), row("a", 30), row("b", 30));
    }

    @Test
    void aggregateComparisons(TestDatabase db) {
        db.assertRows(select(GRP).from(T).groupBy(GRP).having(count().eq(literal(2L, Long.class))).build(), row("a"));
        db.assertRows(select(GRP).from(T).groupBy(GRP).having(count().gt(literal(1L, Long.class))).build(), row("a"));
        db.assertRows(select(GRP).from(T).groupBy(GRP).having(count().lt(2L)).build(), row("b"));
    }

    @Test
    void customFunctions(TestDatabase db) {
        db.assertRows(
            select(function("upper", String.class, GRP), function("plus", Integer.class, V, literal(1, Integer.class))).from(T).where(ID.eq(3L)).build(),
            row("B", 31)
        );
        db.assertRows(
            select(aggregateFunction("max", Integer.class, V), aggregateFunction("uniqExact", Long.class, GRP)).from(T).build(),
            row(30, 2)
        );
    }

    @Test
    void divideColumnsAndAggregates(TestDatabase db) {
        db.assertRows(select(divide(V, literal(4, Integer.class))).from(T).where(ID.eq(1L)).build(), row(2.5));
        db.assertRows(select(divide(sum(V), count())).from(T).build(), row(20.0));
    }

    @Test
    @KnownDefect(message = "[[1.0]]", reason = "A nested division is rendered without parentheses")
    void divideByAQuotient(TestDatabase db) {
        // 100 / (20 / 5) is 25, and 100 / 20 / 5 is 1.
        db.assertRows(selectOne(divide(literal(100, Integer.class), divide(literal(20, Integer.class), literal(5, Integer.class)))), row(25.0));
    }

    @Test
    void sumStateReadThroughCte(TestDatabase db) {
        Query states = select(GRP, sumState(V).as("state")).from(T).groupBy(GRP).build();
        Table cte = Table.of("states");

        db.assertRows(
            select(sumMerge(cte.stateColumn("state", Integer.class), Integer.class)).with(with("states", states)).from(cte).build(),
            row(60)
        );
    }

    @Test
    @KnownDefect(code = 184, message = "is found inside another aggregate function", reason = "sumMerge(sumState(...)) nests aggregate functions")
    void sumMergeOfSumState(TestDatabase db) {
        db.assertRows(select(sumMerge(sumState(V))).from(T).build(), row(60));
    }

    @Test
    void mergesStoredStates(TestDatabase db) {
        db.table("states", "c AggregateFunction(count), ci AggregateFunction(countIf, UInt8), u AggregateFunction(uniq, String), s AggregateFunction(sum, Int32)")
            .insertSelect("SELECT countState(), countIfState(v > 10), uniqState(grp), sumState(v) FROM t")
            .insertSelect("SELECT countState(), countIfState(v > 10), uniqState(grp), sumState(v) FROM t");
        Table states = Table.of("states");

        db.assertRows(
            select(
                countMerge(states.stateColumn("c", Long.class)),
                countIfMerge(states.stateColumn("ci", Long.class)),
                uniqMerge(states.stateColumn("u", Long.class)),
                sumMerge(states.stateColumn("s", Integer.class), Integer.class)
            ).from(states).build(),
            row(6, 4, 2, 120)
        );
    }

    @Test
    void mergesStateThroughReference(TestDatabase db) {
        db.table("states", "s AggregateFunction(sum, Int32)").insertSelect("SELECT sumState(v) FROM t");
        @SuppressWarnings("unchecked")
        Class<AggregateState<Integer>> stateType = (Class<AggregateState<Integer>>) (Class<?>) AggregateState.class;

        db.assertRows(select(sumMerge(ref("s", stateType), Integer.class)).from(Table.of("states")).build(), row(60));
    }

    @Test
    void sortsByColumnReferenceAndExpression(TestDatabase db) {
        db.assertRowsInOrder(select(ID).from(T).orderBy(ID.desc()).build(), row(3), row(2), row(1));
        db.assertRowsInOrder(select(ID).from(T).orderBy(GRP.desc(), ID.asc()).build(), row(3), row(1), row(2));
        db.assertRowsInOrder(select(ID.as("k")).from(T).orderBy(ref("k", Long.class).desc()).build(), row(3), row(2), row(1));
        db.assertRowsInOrder(select(ID.as("k")).from(T).orderBy(ref("k", Long.class).asc()).build(), row(1), row(2), row(3));
        db.assertRowsInOrder(
            select(GRP).from(T).groupBy(GRP).orderBy(new Sort(count(), SortDirection.ASC)).build(),
            row("b"), row("a")
        );
    }

    @Test
    void filtersByAliasReference(TestDatabase db) {
        db.assertRows(select(V.as("amount")).from(T).where(ref("amount", Integer.class).gt(20)).build(), row(30));
    }

    @Test
    @KnownDefect(code = 62, message = "(>): > 20", reason = "An aliased expression used as an operand renders its AS clause")
    void filtersByAliasedExpression(TestDatabase db) {
        var amount = V.as("amount");

        db.assertRows(select(amount).from(T).where(amount.gt(20)).build(), row(30));
    }

    @Test
    @KnownDefect(code = 62, message = "(/): / 4", reason = "An aliased expression used as an operand renders its AS clause")
    void dividesAliasedExpression(TestDatabase db) {
        var amount = V.as("amount");

        db.assertRows(select(amount, divide(amount, literal(4, Integer.class))).from(T).where(ID.eq(1L)).build(), row(10, 2.5));
    }

    @Test
    void sortsByAliasedExpression(TestDatabase db) {
        var amount = V.as("amount");

        db.assertRowsInOrder(select(amount).from(T).orderBy(new Sort(amount, SortDirection.DESC)).build(), row(30), row(20), row(10));
    }

    @Test
    void debugSqlReturnsTheSameRows(TestDatabase db) {
        Query query = select(ID, param("it's", String.class)).from(T).where(V.gt(10).and(GRP.eq("a"))).limit(5).build();

        db.assertRows(debugSql(query), row(2, "it's"));
    }

    @Test
    @KnownDefect(message = "[[\"a\nb\"]]", reason = "Backslash is not escaped in debugSql")
    void debugSqlWithBackslash(TestDatabase db) {
        db.assertRows(debugSql(selectOne(param("a\\nb", String.class))), row("a\\nb"));
    }

    private static Query idsWhere(Expression<Boolean> condition) {
        return select(ID).from(T).where(condition).build();
    }

    private static Query selectOne(Expression<?>... expressions) {
        return select(expressions).from(T).limit(1).build();
    }

    private static RenderedQuery debugSql(Query query) {
        return new RenderedQuery(renderValidatedQuery(query).debugSql(), List.of());
    }
}

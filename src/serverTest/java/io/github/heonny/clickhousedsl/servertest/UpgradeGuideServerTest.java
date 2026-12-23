package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.executor.jdbc.JdbcRenderedQueryExecutor;
import io.github.heonny.clickhousedsl.explain.ExplainSummary;
import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.KnownDefect;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import io.github.heonny.clickhousedsl.validate.ValidationError;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the replacement code of the upgrade section in {@code docs/guide.md} that no other server test covers. */
@ServerTest
class UpgradeGuideServerTest {

    private enum Status { ACTIVE }

    private static final Table T = Table.of("t");
    private static final Column<Integer> V = T.column("v", Integer.class);
    private static final Column<String> STATUS = T.column("status", String.class);
    private static final Column<LocalDate> DAY = T.column("day", LocalDate.class);

    @BeforeEach
    void createTable(TestDatabase db) {
        db.table("t", "v UInt32, status String, day Date").insert("(10, 'ACTIVE', '2026-04-01')", "(20, 'CLOSED', '2026-04-02')");
    }

    @Test
    void unionIsDistinctWhateverTheServerDefaultIs(TestDatabase db) {
        Query same = select(V).from(T).where(V.eq(10)).build();
        Setting unionAllByDefault = Setting.of("union_default_mode", "ALL");

        db.assertRows(
            new RenderedQuery("SELECT v FROM t WHERE v = 10 UNION SELECT v FROM t WHERE v = 10 SETTINGS union_default_mode = 'ALL'", List.of()),
            row(10), row(10)
        );
        db.assertRows(select(V).from(T).where(V.eq(10)).settings(unionAllByDefault).union(same).build(), row(10));
        db.assertRows(select(V).from(T).where(V.eq(10)).unionAll(same).build(), row(10), row(10));
    }

    @Test
    @KnownDefect(message = "toDateTime64(?, 9)", reason = "Merge the value and executor change first")
    void wallClockTimeMeansTheSameAsParameterAndLiteral(TestDatabase db) {
        LocalDateTime noon = LocalDateTime.of(2026, 4, 1, 12, 0, 0, 500_000_000);
        Query parameter = select(function("toString", String.class, param(noon, LocalDateTime.class))).from(T).limit(1).build();
        Query literal = select(function("toString", String.class, literal(noon, LocalDateTime.class))).from(T).limit(1).build();

        assertThat(render(parameter)).contains("toDateTime64(?, 9)");
        assertThat(render(literal)).contains("toDateTime64('2026-04-01 12:00:00.5', 9)");
        db.assertRows(parameter, row("2026-04-01 12:00:00.500000000"));
        db.assertRows(literal, row("2026-04-01 12:00:00.500000000"));
    }

    @Test
    @KnownDefect(message = "Expecting code to raise a throwable", reason = "Merge the value and executor change first")
    void numbersAndTimesThatWouldChangeAreRejected() {
        assertThatThrownBy(() -> param(new BigDecimal("12345678901234567.89"), BigDecimal.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> literal(new BigInteger("18446744073709551617"), BigInteger.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(new BigDecimal("12345678901234567.00"), BigDecimal.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(new BigDecimal("1E+23"), BigDecimal.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param("a\uD800", String.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(LocalDateTime.of(2263, 1, 1, 0, 0, 0, 1), LocalDateTime.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(Instant.parse("2400-06-01T00:00:00Z"), Instant.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(LocalDateTime.of(1899, 12, 31, 0, 0), LocalDateTime.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(LocalDateTime.of(2300, 1, 1, 0, 0), LocalDateTime.class)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @KnownDefect(message = "hasJoin", reason = "Merge the value and executor change first")
    void explainFlagsIgnoreNames() {
        ExplainSummary summary = analyze(ExplainType.PLAN, "Expression\n  ArrayJoin (ARRAY JOIN)\n    ReadFromMergeTree (default.join_log)").summary();

        assertThat(summary.hasJoin()).as("hasJoin").isFalse();
        assertThat(summary.readsFromStorage()).as("readsFromStorage").isTrue();
    }

    @Test
    void roundingToFifteenDigitsIsAccepted(TestDatabase db) {
        db.table("amounts", "amount Decimal(38, 4)").insert("(1234567890123.4567)", "(1234567890124)");
        Table amounts = Table.of("amounts");
        Column<BigDecimal> amount = amounts.column("amount", BigDecimal.class);
        BigDecimal rounded = new BigDecimal("1234567890123.4567").round(new MathContext(15));

        db.assertRows(select(count()).from(amounts).where(amount.gt(rounded)).build(), row(1));
        for (int integerDigits = 1; integerDigits <= 15; integerDigits++) {
            BigDecimal value = new BigDecimal("9".repeat(integerDigits) + ".87654321987654321").round(new MathContext(15));
            assertThatCode(() -> param(value, BigDecimal.class)).doesNotThrowAnyException();
        }
    }

    @Test
    @KnownDefect(message = "elements not found", reason = "Merge the value and executor change first")
    void wallClockTimeAgainstAColumnInAnotherZone(TestDatabase db) {
        db.table("events", "id UInt8, at DateTime('Asia/Seoul')").insert("(1, '2026-04-01 11:00:00')", "(2, '2026-04-01 20:00:00')");
        Table events = Table.of("events");
        Column<Integer> id = events.column("id", Integer.class);
        Column<LocalDateTime> at = events.column("at", LocalDateTime.class);
        LocalDateTime value = LocalDateTime.of(2026, 4, 1, 11, 0);
        Instant inSeoul = value.atZone(ZoneId.of("Asia/Seoul")).toInstant();

        db.assertRows(select(id).from(events).where(at.eq(value)).build(), row(2));
        db.assertRows(select(id).from(events).where(events.column("at", Instant.class).eq(inSeoul)).build(), row(1));
        db.assertRows(select(id).from(events).where(at.eq(value)).settings(Setting.of("session_timezone", "Asia/Seoul")).build(), row(1));
    }

    @Test
    @KnownDefect(message = "toDateTime64('2026-04-01 11:00:00', 9)", reason = "Merge the value and executor change first")
    void debugSqlShowsTheValueThatIsSent() {
        LocalDateTime wallClock = LocalDateTime.of(2026, 4, 1, 11, 0);
        assertThat(debugValue(wallClock)).isEqualTo("toDateTime64('2026-04-01 11:00:00', 9)");
        assertThat(debugValue(Timestamp.valueOf(wallClock))).isEqualTo("toDateTime64('2026-04-01 11:00:00', 9)");
        Instant instant = Instant.parse("2026-04-01T11:00:00Z");
        for (Object time : List.of(instant, instant.atOffset(ZoneOffset.UTC), instant.atZone(ZoneOffset.UTC))) {
            assertThat(debugValue(time)).isEqualTo("fromUnixTimestamp64Nano(1775041200000000000)");
        }
        assertThat(debugValue(LocalTime.of(11, 0))).isEqualTo("'11:00:00'");
        assertThat(debugValue(Duration.ofMinutes(90))).isEqualTo("'1:30:00.000000000'");
        assertThat(debugValue(List.of("x", "y"))).isEqualTo("['x', 'y']");
        assertThat(debugValue(new int[] {1, 2})).isEqualTo("[1, 2]");
        assertThat(debugValue(new byte[] {1, 2})).isEqualTo("unhex('0102')");
    }

    @Test
    @KnownDefect(message = "Expecting code to raise a throwable", reason = "Merge the value and executor change first")
    void executorPassesJdbcEscapesToTheServer(TestDatabase db) {
        JdbcRenderedQueryExecutor executor = new JdbcRenderedQueryExecutor(db.dataSource());
        for (String expression : List.of("{fn upper(status)}", "{d '2026-04-01'}", "{ts '2026-04-01 11:00:00'}")) {
            assertThatThrownBy(() -> executor.execute(new RenderedQuery("SELECT " + expression + " FROM t", List.of())))
                .rootCause().hasMessageContaining("Code: 62.");
        }
        db.assertRows(
            new RenderedQuery("SELECT upper(status), toString(toDate('2026-04-01')), toString(toDateTime('2026-04-01 11:00:00')) FROM t LIMIT 1", List.of()),
            row("ACTIVE", "2026-04-01", "2026-04-01 11:00:00")
        );
    }

    @Test
    void farFutureColumnSaturatesWhenItSharesATypeWithAWallClockValue(TestDatabase db) {
        db.table("plans", "expires_at DateTime64(3)").insert("('2299-12-31 00:00:00')");
        Table plans = Table.of("plans");
        Column<LocalDateTime> expiresAt = plans.column("expires_at", LocalDateTime.class);
        Expression<LocalDateTime> now = param(LocalDateTime.of(2026, 4, 1, 11, 0), LocalDateTime.class);

        for (Expression<LocalDateTime> merged : List.of(
            function("greatest", LocalDateTime.class, expiresAt, now),
            function("if", LocalDateTime.class, literal(0, Integer.class), now, expiresAt)
        )) {
            db.assertRows(select(function("toYear", Integer.class, merged)).from(plans).build(), row(2262));
        }
        Table rows = Table.of("rows");
        Query union = select(expiresAt.as("at")).from(plans).unionAll(select(now).from(plans).build()).build();
        db.assertRows(
            select(function("toYear", Integer.class, rows.column("at", LocalDateTime.class))).with(with("rows", union)).from(rows).build(),
            row(2262), row(2026)
        );
        db.assertRows(select(count()).from(plans).where(expiresAt.gt(now)).build(), row(1));
    }

    @Test
    void plainNumberAgainstAWideDecimalColumn(TestDatabase db) {
        db.table("wide", "d0 Decimal(38, 0), d10 Decimal(38, 10), d18 Decimal(38, 18), i Int128, u UInt256")
            .insert("('100000000000000000001', '123456789012345', '598.39', '100000000000000000001', '100000000000000000001')");
        Table wide = Table.of("wide");
        BigInteger power = BigInteger.TEN.pow(20);

        db.assertRows(select(count()).from(wide).where(wide.column("d0", BigInteger.class).eq(power)).build(), row(1));
        db.assertRows(select(count()).from(wide).where(wide.column("i", BigInteger.class).eq(power)).build(), row(0));
        db.assertRows(select(count()).from(wide).where(wide.column("u", BigInteger.class).eq(power)).build(), row(0));
        db.assertRows(select(count()).from(wide).where(wide.column("d10", BigDecimal.class).eq(new BigDecimal("123456789012345.000"))).build(), row(0));
        db.assertRows(select(count()).from(wide).where(wide.column("d18", BigDecimal.class).eq(new BigDecimal("598.39"))).build(), row(0));
    }

    @Test
    void inDropsTheTimeForADateColumn(TestDatabase db) {
        LocalDateTime afternoon = LocalDateTime.of(2026, 4, 1, 15, 0);
        db.table("days", "day Date, day32 Date32").insert("('2026-04-01', '2026-04-01')");
        Table days = Table.of("days");

        for (String name : List.of("day", "day32")) {
            Column<Object> day = days.column(name, Object.class);
            Expression<List> values = param(List.of(afternoon), List.class);
            db.assertRows(select(count()).from(days).where(function("in", Boolean.class, day, values)).build(), row(1));
            db.assertRows(select(count()).from(days).where(function("has", Boolean.class, values, day)).build(), row(0));
            db.assertRows(select(count()).from(days).where(day.eq(param(afternoon, Object.class))).build(), row(0));
            db.assertRows(select(count()).from(days).where(function("in", Boolean.class, day, param(List.of(LocalDate.of(2026, 4, 1)), List.class))).build(), row(1));
        }
    }

    @Test
    @KnownDefect(message = "Expecting code to raise a throwable", reason = "Merge the value and executor change first")
    void containerLimits() {
        List<Integer> million = Collections.nCopies(1_000_000, 1);
        assertThatCode(() -> param(million, List.class)).doesNotThrowAnyException();
        assertThatCode(() -> param(new byte[1_000_001], byte[].class)).doesNotThrowAnyException();
        assertThatCode(() -> param(new int[1_000_001], int[].class)).doesNotThrowAnyException();

        assertThatThrownBy(() -> param(Collections.nCopies(1_000_001, 1), List.class)).isInstanceOf(IllegalArgumentException.class);
        byte[] repeated = new byte[600_000];
        assertThatThrownBy(() -> param(List.of(repeated, repeated, repeated), List.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(List.of(LocalDateTime.of(2026, 4, 1, 11, 0), 1), List.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(LocalDate.of(10_000, 1, 1), LocalDate.class)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enumBindsItsName(TestDatabase db) {
        db.assertRows(select(V).from(T).where(STATUS.eq(param(Status.ACTIVE.name(), String.class))).build(), row(10));
    }

    @Test
    void parametricAggregate(TestDatabase db) {
        db.assertRows(select(FunctionExpression.parametricAggregate("quantileExact", List.of(0.95), Double.class, V)).from(T).build(), row(20));
    }

    @Test
    void dateAndStringLiterals(TestDatabase db) {
        db.assertRows(select(V).from(T).where(DAY.eq(literal(LocalDate.of(2026, 4, 1), LocalDate.class))).build(), row(10));
        db.assertRows(select(literal("C:\\logs", String.class)).from(T).limit(1).build(), row("C:\\logs"));
    }

    @Test
    void aliasDefinedInSelectAndReadByAnotherItem(TestDatabase db) {
        db.assertRows(
            select(V.as("n"), function("toString", String.class, ref("n", Integer.class))).from(T).where(V.gt(10)).build(),
            row(20, "20")
        );
    }

    @Test
    void unsupportedTypesFailWhereTheExpressionIsBuilt() {
        assertThatThrownBy(() -> literal(Status.ACTIVE, Status.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(Status.ACTIVE, Status.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param('x', Character.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Setting.of("max_threads", Status.ACTIVE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BinaryArithmeticExpression<>(V, "DIV", V, Integer.class, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Table.of("events.")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> aggregateFunction("quantile(0.95)", Double.class, V)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sqlTextThatChanges(TestDatabase db) {
        Table finalTable = Table.of("t").as("a").finalTable();
        assertThat(render(select(count()).from(finalTable).build())).endsWith("FROM `t` AS `a` FINAL");
        assertThat(render(select(count()).from(T).arrayJoin(literal(List.of(1), List.class).as("x")).sample(0.5).build()))
            .contains("FROM `t` SAMPLE ? ARRAY JOIN");
        assertThat(render(select(rowNumber(window())).from(T).build())).startsWith("SELECT row_number() OVER ()");
        assertThat(render(select(divide(V, V)).from(T).where(allOf(V.gt(1), V.gt(2), V.gt(3))).build()))
            .isEqualTo("SELECT (`t`.`v` / `t`.`v`) FROM `t` WHERE (`t`.`v` > ? AND `t`.`v` > ? AND `t`.`v` > ?)");

        var amount = V.as("n");
        Query query = select(divide(amount, literal(4, Integer.class))).from(T).where(amount.gt(10)).build();
        assertThat(render(query)).isEqualTo("SELECT ((`t`.`v` AS `n`) / 4) FROM `t` WHERE (`t`.`v` AS `n`) > ?");
        db.assertRows(query, row(5.0));
        Query trailing = select(divide(literal(60, Integer.class), amount), ref("n", Integer.class)).from(T).build();
        assertThat(render(trailing)).isEqualTo("SELECT (60 / (`t`.`v` AS `n`)), `n` FROM `t`");
        db.assertRows(trailing, row(6.0, 10), row(3.0, 20));
        Query whole = select(divide(literal(60, Integer.class), V).as("n")).from(T).build();
        db.assertRows(whole, row(6.0), row(3.0));
        Query laterCondition = select(V).from(T).where(allOf(STATUS.eq("ACTIVE"), amount.gt(5))).build();
        assertThat(render(laterCondition)).endsWith("WHERE (`t`.`status` = ? AND (`t`.`v` AS `n`) > ?)");
        db.assertRows(laterCondition, row(10));
        db.assertRows(new RenderedQuery("SELECT v FROM t WHERE (status = 'ACTIVE' AND v AS n > 5)", List.of()));
        assertThat(render(select(V.as("a").as("b")).from(T).build())).isEqualTo("SELECT `t`.`v` AS `b` FROM `t`");
    }

    @Test
    void validationCoversCtesAndUnionBranches() {
        Query invalid = select(V, count()).from(T).build();

        assertThat(codes(select(count()).with(with("c", invalid)).from(Table.of("c")).build())).contains("GROUP_BY_REQUIRED");
        assertThat(codes(select(V, V).from(T).unionAll(invalid).build())).contains("GROUP_BY_REQUIRED");
    }

    @Test
    @KnownDefect(message = "Expecting code to raise a throwable", reason = "Merge the validation and builder change first")
    void clausesAfterAUnionAreRejected(TestDatabase db) {
        Query other = select(V).from(T).build();

        assertThatThrownBy(() -> select(V).from(T).unionAll(other).orderBy(V.asc())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> select(V).from(T).union(other).limit(1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> select(V).from(T).unionAll(other).whereIfPresent(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sortingAUnionThroughACte(TestDatabase db) {
        Query both = select(V.as("v")).from(T).unionAll(select(V).from(T).build()).build();
        Table rows = Table.of("rows");
        Column<Integer> value = rows.column("v", Integer.class);

        db.assertRowsInOrder(select(value).with(with("rows", both)).from(rows).orderBy(value.desc()).limit(3).build(), row(20), row(20), row(10));
    }

    @Test
    @KnownDefect(message = "NESTED_AGGREGATE", reason = "Merge the validation and builder change first")
    void nestedAggregateIsRejected() {
        assertThat(codes(select(sum(count())).from(T).build())).containsExactly("NESTED_AGGREGATE");
    }

    @Test
    @KnownDefect(message = "ALIAS_REDEFINED", reason = "Merge the validation and builder change first")
    void oneAliasForTwoExpressionsIsRejected() {
        assertThat(codes(select(V.as("x"), STATUS.as("x")).from(T).build())).containsExactly("ALIAS_REDEFINED");
    }

    @Test
    @KnownDefect(message = "CTE_SETTING_NOT_APPLIED", reason = "Merge the validation and builder change first")
    void resourceLimitInsideACteIsRejected(TestDatabase db) {
        Table c = Table.of("c");
        Query limited = select(V.as("v")).from(T).settings(maxMemoryUsage(268_435_456L)).build();
        assertThat(codes(select(count()).with(with("c", limited)).from(c).build())).containsExactly("CTE_SETTING_NOT_APPLIED");

        Query plain = select(V.as("v")).from(T).build();
        db.assertRows(select(count()).with(with("c", plain)).from(c).settings(maxMemoryUsage(268_435_456L)).build(), row(2));
    }

    @Test
    @KnownDefect(message = "HAVING_REQUIRES_GROUP_BY", reason = "Merge the validation and builder change first")
    void havingWithoutGroupBy(TestDatabase db) {
        db.assertRows(select(count()).from(T).groupBy().having(count().gt(1L)).build(), row(2));
        db.assertRows(select(count()).from(T).groupBy().having(count().gt(5L)).build());
    }

    @Test
    @KnownDefect(message = "Expecting actual throwable to be an instance of", reason = "Merge the value and executor change first")
    void executorChecksParametersOfAHandwrittenQuery(TestDatabase db) {
        RenderedQuery handwritten = new RenderedQuery("SELECT v FROM t WHERE status = ?", List.of(Status.ACTIVE));

        assertThatThrownBy(() -> new JdbcRenderedQueryExecutor(db.dataSource()).execute(handwritten)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String debugValue(Object value) {
        String sql = renderValidatedQuery(select(param(value, Object.class)).from(T).build()).debugSql();
        return sql.substring("SELECT ".length(), sql.length() - " FROM `t`".length());
    }

    private static List<String> codes(Query query) {
        return analyze(query).errors().stream().map(ValidationError::code).toList();
    }
}

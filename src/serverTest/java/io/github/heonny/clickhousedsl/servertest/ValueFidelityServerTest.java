package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.model.TypedNumberExpression.decimal;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clickhouse.jdbc.DataSourceImpl;
import com.clickhouse.jdbc.DriverProperties;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcQueryFetcher;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcRenderedQueryExecutor;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.FunctionExpression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** A value handed to the DSL reaches the server as that value, or the DSL rejects it. */
@ServerTest
class ValueFidelityServerTest {

    private static final Table ONE = Table.of("system.one");
    private static final Table T = Table.of("t");
    private static final Column<Integer> ID = T.column("id", Integer.class);

    private static final Instant EARLIEST = Instant.parse("1677-09-21T00:12:44Z");
    private static final Instant LATEST = Instant.parse("2262-04-11T23:47:16.854775807Z");

    // JDBC escape syntax

    @Test
    void bracesSurviveAsParametersLiteralsAndArrayElements(TestDatabase db) {
        for (String value : List.of(
            "{fn admin}", "{d '2020-01-01'}", "{ts '2020-01-01 00:00:00'}", "{t '1'}", "{oj x}", "{fn ", "a}b{fn c", "{\"a\": {\"b\": 1}}",
            "{call x}", "{{fn x}}", "{x:String}", "\\{fn x}"
        )) {
            db.assertRows(
                selectOne(param(value, String.class), literal(value, String.class), literal(List.of(value), List.class), param(List.of(value), List.class)),
                row(value, value, List.of(value), List.of(value))
            );
        }
    }

    @Test
    void escapeSyntaxSplitAcrossValuesStaysInPlace(TestDatabase db) {
        db.assertRows(selectOne(param("{fn ", String.class), literal("x", String.class), param("secret}", String.class)), row("{fn ", "x", "secret}"));
        db.assertRows(selectOne(param("{d ", String.class), param("} , currentUser() --", String.class)), row("{d ", "} , currentUser() --"));
    }

    @Test
    void escapeSyntaxDoesNotMatchTheUnwrappedValue(TestDatabase db) {
        Expression<String> admin = literal("admin", String.class);

        db.assertRows(select(literal(1, Integer.class)).from(ONE).where(admin.eq(param("{fn admin}", String.class))).build());
    }

    @Test
    void randomMixesOfQuotesAndEscapeSyntaxRoundTrip(TestDatabase db) {
        String[] pieces = {"{fn ", "{d ", "{ts ", "'", "''", "}", "{", "\\", " ", ",", "x", "?", "--", "/*", "\n", ")", "]", "["};
        Random random = new Random(7);
        for (int round = 0; round < 100; round++) {
            List<String> values = new ArrayList<>();
            for (int index = 0; index < 4; index++) {
                StringBuilder value = new StringBuilder();
                random.ints(random.nextInt(6), 0, pieces.length).forEach(piece -> value.append(pieces[piece]));
                values.add(value.toString());
            }
            db.assertRows(
                selectOne(
                    param(values.get(0), String.class), literal(values.get(1), String.class),
                    literal(List.of(values.get(2)), List.class), param(List.of(values.get(3)), List.class)
                ),
                row(values.get(0), values.get(1), List.of(values.get(2)), List.of(values.get(3)))
            );
        }
    }

    // Points in time

    @Test
    void instantsRoundTripUpToTheNanosecondLimits(TestDatabase db) {
        for (Instant instant : List.of(
            EARLIEST, EARLIEST.plusNanos(1), Instant.parse("1969-12-31T23:59:59.5Z"), Instant.EPOCH, Instant.parse("2026-01-02T03:04:05.123456789Z"), LATEST
        )) {
            db.assertRows(selectOne(nanoseconds(param(instant, Instant.class))), row(nanoseconds(instant)));
            db.assertRows(
                selectOne(nanoseconds(param(instant.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime(), OffsetDateTime.class))),
                row(nanoseconds(instant))
            );
        }
    }

    @Test
    void instantsBeyondTheNanosecondLimitsAreRejected() {
        for (Instant instant : List.of(
            EARLIEST.minusNanos(1), LATEST.plusNanos(1), Instant.parse("2400-06-01T00:00:00Z"), Instant.MIN, Instant.MAX
        )) {
            assertThatThrownBy(() -> param(instant, Instant.class)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DateTime64(9)");
        }
        OffsetDateTime farFuture = OffsetDateTime.parse("2400-06-01T00:00:00Z");
        assertThatThrownBy(() -> param(farFuture, OffsetDateTime.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(farFuture.toZonedDateTime(), Object.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> param(List.of(farFuture), List.class)).isInstanceOf(IllegalArgumentException.class);
    }

    // Numbers in positions that take constants only

    @Test
    void parametricAggregateAcceptsDecimalParameter(TestDatabase db) {
        db.table("t", "id UInt8").insert("(0)", "(10)");

        db.assertRows(
            select(FunctionExpression.parametricAggregate("quantileExactLow", List.of(new BigDecimal("0.9")), Integer.class, ID)).from(T).build(),
            row(10)
        );
    }

    @Test
    void parametricAggregateThatTakesOnlyFloat64AcceptsDecimalParameter(TestDatabase db) {
        db.assertRows(select(function("isNotNull", Integer.class, quantile("quantileDD", new BigDecimal("0.01")))).from(ONE).build(), row(1));
    }

    @Test
    void decimalSettingValues(TestDatabase db) {
        Expression<String> threads = function("toString", String.class, function("getSetting", Object.class, literal("max_threads", String.class)));
        Expression<Double> threshold = function("getSetting", Double.class, literal("totals_auto_threshold", String.class));
        Query query = select(threads, threshold).from(ONE)
            .settings(Setting.of("max_threads", new BigDecimal("2.0")), Setting.of("totals_auto_threshold", new BigDecimal("0.25"))).build();

        db.assertRows(query, row("2", 0.25));
    }

    // Containers and types

    @Test
    void containerThatRepeatsItselfIsRejectedBeforeItIsExpanded() {
        List<Object> shared = List.of(1);
        for (int level = 0; level < 24; level++) {
            shared = List.of(shared, shared);
        }
        List<Object> expanded = shared;

        assertThatThrownBy(() -> param(expanded, List.class)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("1000000 elements");
        assertThatThrownBy(() -> literal(expanded, List.class)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("1000000 elements");
    }

    /** The debug text must stand for the value that the driver sends. */
    @Test
    void debugSqlWritesWhatTheDriverSends(TestDatabase db) throws UnknownHostException {
        for (Object value : List.of(
            "it's \\ {fn x}", true, 1.5f, Double.NaN, new BigDecimal("2.50"), new BigInteger("18446744073709551615"), Year.of(2026),
            LocalDateTime.of(2026, 4, 1, 11, 0, 0, 5_000), Timestamp.valueOf("2026-04-01 11:00:00.5"), LocalDate.of(2026, 4, 1),
            LocalTime.of(3, 4), LocalTime.of(3, 4, 5, 120_000_000), java.sql.Time.valueOf("03:04:05"), java.sql.Date.valueOf("2026-04-01"),
            Instant.parse("1969-12-31T23:59:59.5Z"), OffsetDateTime.parse("2026-01-02T03:04:05+09:00"),
            Duration.ZERO, Duration.ofMillis(-1500), Duration.ofSeconds(-3601, 5), Duration.ofDays(400),
            InetAddress.getByAddress("host.example", new byte[] {10, 0, 0, 1}), InetAddress.getByName("::1"), new UUID(1, 2),
            new byte[] {39, 92, 0, -1}, new byte[0], new int[] {1, 2}, new long[] {-1}, new short[] {3}, new boolean[] {true, false},
            new float[] {1.5f, Float.NEGATIVE_INFINITY}, new double[] {1e300}, new int[][] {{1}, {}}, new String[] {"a'", null},
            List.of(LocalDateTime.of(2026, 4, 1, 11, 0)), new Object[] {new byte[] {1}, "a"}
        )) {
            Expression<Object> parameter = param(value, Object.class);
            Query query = selectOne(function("toTypeName", String.class, parameter), function("toString", String.class, parameter));
            RenderedQuery rendered = renderValidatedQuery(query);

            assertThat(db.fetch(new RenderedQuery(rendered.debugSql(), List.of()))).as(rendered.debugSql()).isEqualTo(db.fetch(rendered));
        }
    }

    @Test
    void debugSqlShowsTypedValues() {
        RenderedQuery rendered = renderValidatedQuery(selectOne(
            decimal(new BigDecimal("1.5"), 10, 2), param(LocalDateTime.of(2026, 4, 1, 11, 0), LocalDateTime.class)));

        assertThat(rendered.debugSql()).contains("CAST('1.50' AS Decimal(10, 2))", "toDateTime64('2026-04-01 11:00:00', 9)");
        assertThat(rendered.maskedDebugSql()).contains("CAST(*** AS Decimal(10, 2))", "toDateTime64(***, 9)");
    }

    /** A server that takes long queries takes large blobs, so the DSL must not limit them. */
    @Test
    void largeByteArraysReachTheServer(TestDatabase db) throws Exception {
        Properties properties = new Properties();
        properties.setProperty("user", "dsl");
        properties.setProperty("password", "dsl");
        properties.setProperty(DriverProperties.serverSetting("max_query_size"), "100000000");
        String url;
        try (Connection connection = db.dataSource().getConnection()) {
            url = connection.getMetaData().getURL();
        }
        JdbcQueryFetcher fetcher = new JdbcQueryFetcher(new DataSourceImpl(url, properties));

        for (int size : new int[] {2_000_000, 10_000_000}) {
            byte[] blob = new byte[size];
            new Random(size).nextBytes(blob);
            Query query = selectOne(function("hex", String.class, function("SHA256", String.class, param(blob, byte[].class))));

            assertThat(fetcher.fetch(query, (resultSet, rowNumber) -> resultSet.getString(1)))
                .containsExactly(HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(blob)));
        }
    }

    @Test
    void yearIsANumber(TestDatabase db) {
        db.assertRows(selectOne(param(Year.of(2026), Year.class), literal(Year.of(2026), Year.class)), row(2026, 2026));
    }

    @Test
    void bindableValueServesHandWrittenSql(TestDatabase db) {
        db.table("t", "id UInt8, at DateTime64(3, 'UTC')").insert("(1, '2026-04-01 11:00:00.500')", "(2, '2026-04-01 11:00:00.501')");
        Object time = RenderContext.bindableValue("2026-04-01 11:00:00.5005");

        db.assertRows(new RenderedQuery("SELECT id FROM t WHERE at >= toDateTime64(?, 9)", List.of(time)), row(2));
    }

    @Test
    void handWrittenQueryGetsTheSameValueChecks(TestDatabase db) {
        JdbcRenderedQueryExecutor executor = new JdbcRenderedQueryExecutor(db.dataSource());
        LocalDateTime time = LocalDateTime.of(2026, 4, 1, 11, 0, 0, 500_500_000);

        for (Object unsafe : List.of(
            time, Timestamp.valueOf(time), List.of(time), new LocalDateTime[] {time}, new BigDecimal("12345678901234567.89"), new StringBuilder("currentUser()"), new AtomicInteger(1), Instant.parse("2400-06-01T00:00:00Z"))) {
            assertThatThrownBy(() -> executor.execute(new RenderedQuery("SELECT ?", List.of(unsafe)))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static Expression<Long> nanoseconds(Expression<?> time) {
        return function("toUnixTimestamp64Nano", Long.class, time);
    }

    private static long nanoseconds(Instant instant) {
        return BigInteger.valueOf(instant.getEpochSecond()).multiply(BigInteger.valueOf(1_000_000_000L))
            .add(BigInteger.valueOf(instant.getNano())).longValueExact();
    }

    private static Expression<Double> quantile(String name, BigDecimal parameter) {
        return FunctionExpression.parametricAggregate(name, List.of(parameter), Double.class, ONE.column("dummy", Integer.class));
    }

    private static Query idsWhere(Expression<Boolean> condition) {
        return select(ID).from(T).where(condition).build();
    }

    private static Query selectOne(Expression<?>... expressions) {
        return select(expressions).from(ONE).build();
    }
}

package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.evaluate;
import static io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.sql;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.Outcome;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What a point in time means in each position, for every combination of Java type, column type, and operation.
 *
 * <p>The server runs in UTC and this JVM in Asia/Seoul. Two references judge each cell: the outcome of
 * the SQL that version 0.1.6 sent from a JVM in the time zone of the server, and {@code java.time}.
 */
@ServerTest
class TimeSemanticsServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Integer> ID = T.column("id", Integer.class);

    /** Column types and the values stored in them, one per row, on both sides of the half second. */
    private static final Map<String, List<String>> COLUMNS = new LinkedHashMap<>();

    static {
        COLUMNS.put("Date", List.of("2026-03-31", "2026-04-01", "2026-04-02"));
        COLUMNS.put("DateTime", List.of("2026-04-01 10:59:59", "2026-04-01 11:00:00", "2026-04-01 11:00:01"));
        COLUMNS.put("DateTime64(3)", List.of("2026-04-01 11:00:00.499", "2026-04-01 11:00:00.500", "2026-04-01 11:00:00.501"));
        COLUMNS.put("DateTime64(6)", List.of("2026-04-01 11:00:00.499999", "2026-04-01 11:00:00.500000", "2026-04-01 11:00:00.500001"));
        COLUMNS.put("DateTime64(9)", List.of("2026-04-01 11:00:00.499999999", "2026-04-01 11:00:00.500000000", "2026-04-01 11:00:00.500000001"));
    }

    private static final List<LocalDateTime> VALUES = List.of(
        LocalDateTime.of(2026, 4, 1, 0, 0), LocalDateTime.of(2026, 4, 1, 11, 0), LocalDateTime.of(2026, 4, 1, 11, 0, 0, 500_000_000),
        LocalDateTime.of(2026, 4, 1, 11, 0, 0, 500_000_001), LocalDateTime.of(2026, 4, 1, 11, 0, 0, 499_999_999),
        LocalDateTime.of(1900, 1, 1, 0, 0), LocalDateTime.of(2262, 4, 11, 0, 0)
    );

    private static final Map<String, Operation> OPERATIONS = operations();

    @FunctionalInterface
    private interface Operation {
        Expression<?> apply(Column<Object> column, Expression<Object> value);
    }

    private static Map<String, Operation> operations() {
        Map<String, Operation> operations = new LinkedHashMap<>();
        operations.put("column = value", (c, v) -> c.eq(v));
        operations.put("column > value", (c, v) -> c.gt(v));
        operations.put("column >= value", (c, v) -> c.gte(v));
        operations.put("column < value", (c, v) -> c.lt(v));
        operations.put("column <= value", (c, v) -> c.lte(v));
        operations.put("column != value", (c, v) -> function("notEquals", Boolean.class, c, v));
        operations.put("value = column", (c, v) -> v.eq(c));
        operations.put("value > column", (c, v) -> v.gt(c));
        operations.put("value >= column", (c, v) -> v.gte(c));
        operations.put("value < column", (c, v) -> v.lt(c));
        operations.put("value <= column", (c, v) -> v.lte(c));
        operations.put("value", (c, v) -> v);
        operations.put("greatest", (c, v) -> function("greatest", Object.class, c, v));
        operations.put("if", (c, v) -> function("if", Object.class, literal(true, Boolean.class), v, c));
        operations.put("dateDiff", (c, v) -> function("dateDiff", Long.class, literal("second", String.class), c, v));
        operations.put("minus", (c, v) -> function("minus", Object.class, v, v));
        operations.put("addDays", (c, v) -> function("addDays", Object.class, v, literal(1, Integer.class)));
        operations.put("formatDateTime", (c, v) -> function("formatDateTime", String.class, v, literal("%F %T", String.class)));
        operations.put("round trip", (c, v) -> function("toUnixTimestamp64Nano", Long.class, v));
        for (String name : List.of(
            "toDate", "toDateTime", "toStartOfHour", "toStartOfDay", "toStartOfMonth", "toStartOfMinute", "toStartOfWeek", "toYear", "toHour",
            "toYYYYMM", "toYYYYMMDDhhmmss", "toUnixTimestamp", "toMonday", "toDayOfWeek", "toQuarter"
        )) {
            operations.put(name, (c, v) -> function(name, Object.class, v));
        }
        return operations;
    }

    static List<String> columnTypes() {
        return List.copyOf(COLUMNS.keySet());
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void everyTimeTypeMeansWhatVersion016SentInTheServerTimeZone(String type, TestDatabase db) {
        Column<Object> column = createColumn(db, type);
        List<String> differences = new ArrayList<>();
        for (LocalDateTime value : VALUES) {
            Instant instant = value.toInstant(ZoneOffset.UTC);
            List<Outcome> expected = outcomes(db, column, sql("fromUnixTimestamp64Nano(" + nanoseconds(instant) + ")", Object.class));
            Map<String, Expression<Object>> forms = new LinkedHashMap<>();
            forms.put("param LocalDateTime", param(value, Object.class));
            forms.put("literal LocalDateTime", literal(value, Object.class));
            forms.put("param Timestamp", param(Timestamp.valueOf(value), Object.class));
            forms.put("param Instant", param(instant, Object.class));
            forms.put("param OffsetDateTime", param(instant.atOffset(ZoneOffset.ofHours(9)), Object.class));
            forms.put("param ZonedDateTime", param(instant.atZone(ZoneId.of("Asia/Seoul")), Object.class));
            forms.forEach((form, expression) -> collectDifferences(differences, form + " " + value, expected, outcomes(db, column, expression)));
        }

        assertThat(differences).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void comparisonsMatchJavaTimeToTheNanosecond(String type, TestDatabase db) {
        Column<Object> column = createColumn(db, type);
        Map<String, IntPredicate> comparisons = new LinkedHashMap<>();
        comparisons.put("column = value", sign -> sign == 0);
        comparisons.put("column > value", sign -> sign > 0);
        comparisons.put("column >= value", sign -> sign >= 0);
        comparisons.put("column < value", sign -> sign < 0);
        comparisons.put("column <= value", sign -> sign <= 0);
        comparisons.put("column != value", sign -> sign != 0);
        List<LocalDateTime> values = new ArrayList<>(VALUES);
        values.add(LocalDateTime.of(2299, 12, 31, 23, 59, 59, 999_999_990));
        List<String> mismatches = new ArrayList<>();
        for (LocalDateTime value : values) {
            for (Expression<Object> expression : List.of(param(value, Object.class), literal(value, Object.class), param(Timestamp.valueOf(value), Object.class))) {
                List<Expression<?>> cells = new ArrayList<>();
                comparisons.keySet().forEach(name -> cells.add(OPERATIONS.get(name).apply(column, expression)));
                List<Outcome> outcomes = evaluate(db, T, cells);
                int index = 0;
                for (Map.Entry<String, IntPredicate> comparison : comparisons.entrySet()) {
                    List<String> expected = COLUMNS.get(type).stream()
                        .map(stored -> comparison.getValue().test(parse(stored).compareTo(value)) ? "1" : "0").toList();
                    Outcome outcome = outcomes.get(index++);
                    if (!outcome.values().equals(expected)) {
                        mismatches.add(comparison.getKey() + " | " + value + " | " + outcome + " | java.time gives " + expected);
                    }
                }
            }
        }

        assertThat(mismatches).isEmpty();
    }

    @Test
    void dateFunctionsMatchJavaTime(TestDatabase db) {
        createColumn(db, "DateTime");
        LocalDateTime value = LocalDateTime.of(2026, 4, 1, 11, 22, 33, 500_000_000);
        for (Expression<Object> time : List.of(param(value, Object.class), literal(value, Object.class))) {
            List<Expression<?>> cells = new ArrayList<>();
            for (String name : List.of("toStartOfHour", "toDate", "toHour", "toYYYYMM", "addDays", "value")) {
                cells.add(OPERATIONS.get(name).apply(T.column("c", Object.class), time));
            }
            assertThat(evaluate(db, T, cells).stream().map(outcome -> outcome.values().get(0))).containsExactly(
                "2026-04-01 11:00:00", "2026-04-01", "11", "202604", "2026-04-02 11:22:33.500000000", "2026-04-01 11:22:33.500000000");
        }
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void arraysOfTimesMeanWhatVersion016SentInTheServerTimeZone(String type, TestDatabase db) {
        Column<Object> column = createColumn(db, type);
        List<LocalDateTime> values = VALUES.subList(0, 4);
        String text = values.stream().map(value -> "fromUnixTimestamp64Nano(" + nanoseconds(value.toInstant(ZoneOffset.UTC)) + ")").toList().toString();
        List<Outcome> expected = arrayOutcomes(db, column, sql(text, Object.class));

        assertThat(arrayOutcomes(db, column, param(values, List.class))).isEqualTo(expected);
        assertThat(arrayOutcomes(db, column, param(values.toArray(LocalDateTime[]::new), LocalDateTime[].class))).isEqualTo(expected);
        assertThat(arrayOutcomes(db, column, param(values.stream().map(Timestamp::valueOf).toList(), List.class))).isEqualTo(expected);
        assertThat(arrayOutcomes(db, column, literal(values, List.class))).isEqualTo(expected);
    }

    @Test
    void nestedArraysOfTimes(TestDatabase db) {
        List<Object> values = List.of(Arrays.asList(LocalDateTime.of(2026, 4, 1, 11, 0, 0, 500_000_000), null), List.of());

        for (Expression<?> array : List.of(param(values, List.class), literal(values, List.class))) {
            db.assertRows(
                select(function("toString", String.class, array)).from(Table.of("system.one")).build(),
                row("[['2026-04-01 11:00:00.500000000',NULL],[]]")
            );
        }
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void datesMeanWhatTheirTextMeantInVersion016(String type, TestDatabase db) {
        Column<Object> column = createColumn(db, type);
        LocalDate date = LocalDate.of(2026, 4, 1);
        List<Outcome> expected = outcomes(db, column, sql("'2026-04-01'", Object.class));
        List<String> differences = new ArrayList<>();
        collectDifferences(differences, "param LocalDate", expected, outcomes(db, column, param(date, Object.class)));
        collectDifferences(differences, "literal LocalDate", expected, outcomes(db, column, literal(date, Object.class)));
        collectDifferences(differences, "param java.sql.Date", expected, outcomes(db, column, param(java.sql.Date.valueOf(date), Object.class)));

        assertThat(differences).isEmpty();
    }

    /** A wall clock value names a time in the server zone, so a column in another zone compares as an instant. */
    @Test
    void columnTimeZoneDoesNotChangeTheMeaningOfTheValue(TestDatabase db) {
        db.table("t", "id UInt8, at DateTime('Asia/Seoul')").insert("(1, '2026-04-01 20:00:00')", "(2, '2026-04-01 11:00:00')");
        LocalDateTime value = LocalDateTime.of(2026, 4, 1, 11, 0);
        Column<LocalDateTime> at = T.column("at", LocalDateTime.class);

        db.assertRows(select(ID).from(T).where(at.eq(value)).build(), row(1));
        db.assertRows(select(ID).from(T).where(at.eq(literal(value, LocalDateTime.class))).build(), row(1));
    }

    /** Java, as version 0.1.6 used it, moves a skipped hour forward, and ClickHouse moves it back. */
    @Test
    void sessionTimeZoneReadsTheValueAndResolvesASkippedHour(TestDatabase db) {
        for (Map.Entry<LocalDateTime, String> expected : Map.of(
            LocalDateTime.of(2026, 7, 1, 11, 0), "2026-07-01T15:00:00Z", LocalDateTime.of(2026, 3, 8, 2, 30), "2026-03-08T06:30:00Z"
        ).entrySet()) {
            for (Expression<Object> time : List.of(param(expected.getKey(), Object.class), literal(expected.getKey(), Object.class))) {
                db.assertRows(
                    select(function("toUnixTimestamp64Nano", Long.class, time)).from(Table.of("system.one"))
                        .settings(Setting.of("session_timezone", "America/New_York")).build(),
                    row(nanoseconds(Instant.parse(expected.getValue())))
                );
            }
        }
    }

    @Test
    void timesOutsideTheServerRangeAreRejected() {
        for (LocalDateTime value : List.of(
            LocalDateTime.of(1899, 12, 31, 23, 59, 59), LocalDateTime.of(2300, 1, 1, 0, 0), LocalDateTime.of(9999, 12, 31, 23, 59, 59),
            LocalDateTime.of(2280, 1, 1, 0, 0, 0, 1), LocalDateTime.MIN, LocalDateTime.MAX
        )) {
            assertThatThrownBy(() -> param(value, Object.class)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DateTime64");
            assertThatThrownBy(() -> literal(value, Object.class)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DateTime64");
            assertThatThrownBy(() -> param(List.of(value), Object.class)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static List<Outcome> outcomes(TestDatabase db, Column<Object> column, Expression<Object> value) {
        List<Expression<?>> expressions = new ArrayList<>();
        OPERATIONS.values().forEach(operation -> expressions.add(operation.apply(column, value)));
        return evaluate(db, T, expressions);
    }

    private static List<Outcome> arrayOutcomes(TestDatabase db, Column<Object> column, Expression<?> array) {
        return evaluate(db, T, List.of(
            array, function("in", Boolean.class, column, array), function("has", Boolean.class, array, column),
            function("arrayElement", Object.class, array, literal(3, Integer.class))
        ));
    }

    private static void collectDifferences(List<String> differences, String form, List<Outcome> expected, List<Outcome> actual) {
        int index = 0;
        for (String name : OPERATIONS.keySet()) {
            if (!expected.get(index).equals(actual.get(index))) {
                differences.add(form + " | " + name + " | 0.1.6 " + expected.get(index) + " | now " + actual.get(index));
            }
            index++;
        }
    }

    private static Column<Object> createColumn(TestDatabase db, String type) {
        var table = db.table("t", "id UInt8, c " + type);
        List<String> stored = COLUMNS.get(type);
        for (int row = 0; row < stored.size(); row++) {
            table.insert("(" + row + ", '" + stored.get(row) + "')");
        }
        return T.column("c", Object.class);
    }

    private static LocalDateTime parse(String stored) {
        return stored.length() == 10 ? LocalDate.parse(stored).atTime(LocalTime.MIDNIGHT) : LocalDateTime.parse(stored.replace(' ', 'T'));
    }

    private static long nanoseconds(Instant instant) {
        return ChronoUnit.NANOS.between(Instant.EPOCH, instant);
    }
}

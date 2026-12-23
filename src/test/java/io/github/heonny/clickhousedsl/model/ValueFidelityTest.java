package io.github.heonny.clickhousedsl.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.net.URI;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ValueFidelityTest {

    private static final BigInteger MAX_UINT64 = new BigInteger("18446744073709551615");

    static Stream<Arguments> convertedParameters() {
        LocalDateTime time = LocalDateTime.of(2026, 1, 2, 3, 4);
        return Stream.of(
            Arguments.of(new BigDecimal("12.340"), "?", new BigDecimal("12.340")),
            Arguments.of(new BigDecimal("1E+3"), "?", new BigDecimal("1E+3")),
            Arguments.of(BigDecimal.ZERO.setScale(400), "?", BigDecimal.ZERO.setScale(400)),
            Arguments.of(MAX_UINT64, "?", MAX_UINT64),
            Arguments.of(BigInteger.valueOf(Long.MIN_VALUE), "?", BigInteger.valueOf(Long.MIN_VALUE)),
            Arguments.of(BigInteger.TEN.pow(20), "?", BigInteger.TEN.pow(20)),
            Arguments.of(time, "toDateTime64(?, 9)", "2026-01-02 03:04:00"),
            Arguments.of(time.plusNanos(6_000), "toDateTime64(?, 9)", "2026-01-02 03:04:00.000006"),
            Arguments.of(LocalDateTime.of(2262, 4, 11, 0, 0), "toDateTime64(?, 9)", "2262-04-11 00:00:00"),
            Arguments.of(LocalDateTime.of(2262, 4, 11, 0, 0, 1), "toDateTime64(?, 8)", "2262-04-11 00:00:01"),
            Arguments.of(Timestamp.valueOf("2026-01-02 03:04:05.5"), "toDateTime64(?, 9)", "2026-01-02 03:04:05.5"),
            Arguments.of(new Time(Time.valueOf("01:02:03").getTime() + 500), "?", LocalTime.of(1, 2, 3, 500_000_000)),
            Arguments.of(Time.valueOf("01:02:03"), "?", Time.valueOf("01:02:03")),
            Arguments.of("\uD83D\uDE00", "?", "\uD83D\uDE00"),
            Arguments.of(Year.of(2026), "?", 2026),
            Arguments.of(Arrays.asList(time, null), "CAST(?, 'Array(Nullable(DateTime64(9)))')", Arrays.asList("2026-01-02 03:04:00", null)),
            Arguments.of(Set.of(time.withYear(2299)), "CAST(?, 'Array(DateTime64(8))')", List.of("2299-01-02 03:04:00")),
            Arguments.of(
                List.of(List.of(), List.of(Timestamp.valueOf(time))),
                "CAST(?, 'Array(Array(DateTime64(9)))')", List.of(List.of(), List.of("2026-01-02 03:04:00")))
        );
    }

    @ParameterizedTest
    @MethodSource("convertedParameters")
    void bindsAFormThatKeepsTheValue(Object value, String sql, Object bound) {
        RenderContext context = new RenderContext();

        assertThat(Expressions.param(value, Object.class).render(context)).isEqualTo(sql);
        assertThat(context.parameters()).containsExactly(bound);
    }

    static Stream<Arguments> unrepresentableValues() {
        LocalDateTime time = LocalDateTime.of(2026, 1, 2, 3, 4);
        return Stream.of(
            Arguments.of(new BigDecimal("1234567890123456.7"), "ClickHouseDsl.decimal(value, precision, scale)"),
            Arguments.of(MAX_UINT64.add(BigInteger.ONE), "int256(value)"),
            Arguments.of("a\uD800b", "unpaired surrogate"),
            Arguments.of("a\uDC00", "unpaired surrogate"),
            Arguments.of(List.of("\uD800"), "unpaired surrogate"),
            Arguments.of(LocalDateTime.MAX, "DateTime64"),
            Arguments.of(LocalDateTime.of(1899, 12, 31, 23, 59, 59, 999_999_999), "DateTime64"),
            Arguments.of(LocalDateTime.of(2280, 1, 1, 0, 0, 0, 1), "DateTime64"),
            Arguments.of(List.of(time.plusNanos(1), time.withYear(2280)), "common DateTime64"),
            Arguments.of(List.of(time, "a"), "java.lang.String"),
            Arguments.of(List.of(time, List.of(time)), "nest evenly"),
            Arguments.of(LocalDate.MAX, "year")
        );
    }

    @ParameterizedTest
    @MethodSource("unrepresentableValues")
    void rejectsValuesThatCannotArriveUnchanged(Object value, String message) {
        assertThatThrownBy(() -> Expressions.param(value, Object.class))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
        assertThatThrownBy(() -> Expressions.literal(value, Object.class))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }

    @Test
    void rejectsSqlDatesOutsideFourDigitYears() {
        for (long time : new long[] {-100_000_000_000_000L, 400_000_000_000_000L}) {
            assertThatThrownBy(() -> Expressions.param(new java.sql.Date(time), Object.class)).hasMessageContaining("year");
            assertThatThrownBy(() -> Expressions.param(new Timestamp(time), Object.class)).hasMessageContaining("year");
        }
    }

    @Test
    void rejectsUnpairedSurrogateCharacterAndSetting() {
        assertThatThrownBy(() -> Expressions.literal('\uD800', Character.class)).hasMessageContaining("surrogate");
        assertThatThrownBy(() -> Setting.of("a", "\uD800")).hasMessageContaining("surrogate");
    }

    static Stream<Arguments> replacementHints() {
        return Stream.of(
            Arguments.of(new AtomicInteger(1), "number it holds"),
            Arguments.of(new AtomicLong(1), "number it holds"),
            Arguments.of(new LongAdder(), "number it holds"),
            Arguments.of(new StringBuilder("a"), "a String"),
            Arguments.of(new Date(0), "toInstant()"),
            Arguments.of(Calendar.getInstance(), "toInstant()"),
            Arguments.of(YearMonth.of(2026, 1), "LocalDate"),
            Arguments.of(OffsetTime.parse("01:02:03+09:00"), "LocalTime"),
            Arguments.of(Optional.of(1), "value it holds"),
            Arguments.of(new ArrayDeque<>(List.of(1)), "a List"),
            Arguments.of(Map.of(1, 2), "keys and values"),
            Arguments.of(URI.create("x:y"), "a String, a number, or a java.time value")
        );
    }

    @ParameterizedTest
    @MethodSource("replacementHints")
    void rejectionNamesTheReplacement(Object value, String hint) {
        assertThatThrownBy(() -> Expressions.param(value, Object.class))
            .hasMessageContaining(value.getClass().getName()).hasMessageContaining(hint);
        assertThatThrownBy(() -> Expressions.literal(value, Object.class))
            .hasMessageContaining(value.getClass().getName()).hasMessageContaining(hint);
    }

    @Test
    void literalRejectionPointsBindableTypesToParam() {
        for (Object value : List.of(Instant.EPOCH, new UUID(1, 2))) {
            assertThatThrownBy(() -> Expressions.literal(value, Object.class)).hasMessageContaining("param()");
        }
    }

    @Test
    void elementLimitCountsEveryNestedElement() {
        List<Integer> full = Collections.nCopies(1_000_000, 1);

        assertThat(Expressions.param(full, List.class).value()).hasSize(1_000_000);
        for (Object value : List.of(new byte[3_000_000], new long[1_500_000], List.of(new byte[2_000_000], new byte[2_000_000]))) {
            assertThat(Expressions.param(value, Object.class).value()).isSameAs(value);
        }
        for (Object value : List.of(
            List.of(full), Collections.nCopies(3, new int[600_000]), Collections.nCopies(3, new byte[600_000]), new Object[] {full}, Collections.nCopies(1_000_001, 1)
        )) {
            assertThatThrownBy(() -> Expressions.param(value, Object.class)).hasMessageContaining("1000000 elements");
        }
    }

    @Test
    void barePlaceholderRejectsTimesThatNeedAType() {
        LocalDateTime time = LocalDateTime.of(2026, 1, 2, 3, 4);

        for (Object value : List.of(time, Timestamp.valueOf(time), List.of(1, List.of(time)), new LocalDateTime[] {time})) {
            assertThatThrownBy(() -> RenderContext.bindableValue(value))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("toDateTime64(?, 9)");
        }
        assertThat(RenderContext.bindableValue(RenderContext.bindableValue(List.of("a", 1)))).isEqualTo(List.of("a", 1));
    }

    @Test
    void literalArrayOfTimesSharesOneCast() {
        assertThat(Expressions.literal(List.of(LocalDateTime.of(2026, 1, 2, 3, 4)), List.class).render(new RenderContext()))
            .isEqualTo("CAST(['2026-01-02 03:04:00'], 'Array(DateTime64(9))')");
    }

    static Stream<Arguments> rejectedNumbers() {
        return Stream.of(
            Arguments.of(new BigDecimal("1234567890123456.7"), true),
            Arguments.of(new BigDecimal("0.12345678901234567890"), true),
            Arguments.of(new BigDecimal("999999999999999.99"), true),
            Arguments.of(new BigDecimal("-12345678901234567.89"), true),
            Arguments.of(new BigDecimal("123456789012345678901234.5"), false),
            Arguments.of(new BigDecimal("1E+23"), false),
            Arguments.of(BigInteger.TEN.pow(23), false),
            Arguments.of(new BigDecimal("1E+400"), false),
            Arguments.of(new BigDecimal("1E-400"), false),
            Arguments.of(new BigDecimal(BigInteger.TEN.pow(20).add(BigInteger.ONE), Integer.MIN_VALUE), false)
        );
    }

    @ParameterizedTest
    @MethodSource("rejectedNumbers")
    void rejectionSuggestsRoundingOnlyWhenTheRoundedValueIsAccepted(Number value, boolean roundingHelps) {
        var rejection = assertThatThrownBy(() -> Expressions.param(value, Object.class))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ClickHouseDsl.").hasMessageNotContaining("doubleValue()");

        if (roundingHelps) {
            rejection.hasMessageContaining("value.round(new MathContext(15))");
            assertThat(Expressions.param(((BigDecimal) value).round(new MathContext(15)), BigDecimal.class)).isNotNull();
        } else {
            rejection.hasMessageNotContaining("rounding");
        }
    }

    /** Fifteen whole digits are the most for which the advice to round always works. */
    @Test
    void roundingAlwaysHelpsUpToFifteenIntegerDigits() {
        Random random = new Random(11);
        for (int round = 0; round < 100_000; round++) {
            int scale = 1 + random.nextInt(40);
            BigInteger digits = new BigInteger(1 + random.nextInt(180), random).mod(BigInteger.TEN.pow(15 + scale));
            BigDecimal value = new BigDecimal(random.nextBoolean() ? digits : digits.negate(), scale);
            Expressions.param(value.round(new MathContext(15)), BigDecimal.class);
        }
    }

    @Test
    void settingFollowsTheRuleForNumbers() {
        assertThat(Setting.of("a", new BigDecimal("0.25")).value()).isEqualTo(new BigDecimal("0.25"));
        for (Object value : List.of(new BigDecimal("0.1234567890123456789"), MAX_UINT64.add(BigInteger.ONE))) {
            assertThatThrownBy(() -> Setting.of("a", value)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ClickHouseDsl.");
        }
    }

    @Test
    void typedNumbersBindTheirDigits() {
        RenderContext context = new RenderContext();

        assertThat(TypedNumberExpression.decimal(new BigDecimal("1.5"), 10, 2).render(context)).isEqualTo("CAST(? AS Decimal(10, 2))");
        assertThat(TypedNumberExpression.decimal(new BigDecimal("1E+3"), 4, 0).render(context)).isEqualTo("CAST(? AS Decimal(4, 0))");
        assertThat(TypedNumberExpression.decimal(new BigDecimal("0.00"), 1, 1).render(context)).isEqualTo("CAST(? AS Decimal(1, 1))");
        assertThat(TypedNumberExpression.int256(BigInteger.TWO.pow(255).negate()).render(context)).isEqualTo("CAST(? AS Int256)");
        assertThat(TypedNumberExpression.uint256(BigInteger.TEN).render(context)).isEqualTo("CAST(? AS UInt256)");
        assertThat(context.parameters()).containsExactly("1.50", "1000", "0.0", BigInteger.TWO.pow(255).negate().toString(), "10");
        assertThat(TypedNumberExpression.uint256(BigInteger.TEN).type()).isEqualTo(BigInteger.class);
    }

    @Test
    void typedNumbersRejectWhatTheTypeCannotHold() {
        BigDecimal value = new BigDecimal("12.345");
        for (int[] type : new int[][] {{0, 0}, {77, 2}, {10, -1}, {5, 6}, {4, 3}, {10, 2}}) {
            assertThatThrownBy(() -> TypedNumberExpression.decimal(value, type[0], type[1])).isInstanceOf(IllegalArgumentException.class);
        }
        for (int scale : new int[] {Integer.MIN_VALUE, 100_000_000, Integer.MAX_VALUE}) {
            BigDecimal extreme = new BigDecimal(BigInteger.valueOf(100), scale);
            assertThatThrownBy(() -> TypedNumberExpression.decimal(extreme, 76, 10)).isInstanceOf(IllegalArgumentException.class);
        }
        for (BigInteger integer : List.of(BigInteger.TWO.pow(255), BigInteger.TWO.pow(255).negate().subtract(BigInteger.ONE))) {
            assertThatThrownBy(() -> TypedNumberExpression.int256(integer)).isInstanceOf(IllegalArgumentException.class);
        }
        for (BigInteger integer : List.of(BigInteger.TWO.pow(256), BigInteger.ONE.negate())) {
            assertThatThrownBy(() -> TypedNumberExpression.uint256(integer)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}

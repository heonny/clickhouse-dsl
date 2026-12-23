package io.github.heonny.clickhousedsl.model;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.render.RenderOptions;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class LiteralExpressionSecurityTest {

    private static final Table EVENTS = Table.of("events").as("e");
    private static final Column<Long> ID = EVENTS.column("id", Long.class);
    private static final Column<String> NAME = EVENTS.column("name", String.class);
    private static final String QUERY_PREFIX = "SELECT `e`.`id` FROM `events` AS `e` WHERE ";

    static Stream<Arguments> hostileStrings() {
        return Stream.of(
            Arguments.of("", "''"),
            Arguments.of("\\", "'\\\\'"),
            Arguments.of("'", "''''"),
            Arguments.of("\\'", "'\\\\'''"),
            Arguments.of("'\\", "'''\\\\'"),
            Arguments.of("\\\\'", "'\\\\\\\\'''"),
            Arguments.of("\\' OR 1=1 --", "'\\\\'' OR 1=1 --'"),
            Arguments.of("a\nb", "'a\\nb'"),
            Arguments.of("a\0b", "'a\\0b'"),
            Arguments.of("?", "'?'"),
            Arguments.of("\\'?", "'\\\\''?'"),
            Arguments.of("'?\\", "'''?\\\\'"),
            Arguments.of("\\'\n\0?", "'\\\\''\\n\\0?'"),
            Arguments.of("\0001", "'\\01'"),
            Arguments.of("\\n", "'\\\\n'")
        );
    }

    @ParameterizedTest
    @MethodSource("hostileStrings")
    void rendersStringAsOneLiteralThatDecodesToTheInput(String value, String expected) {
        String sql = render(value, String.class);

        assertThat(sql).isEqualTo(expected);
        assertThat(decodeWholeLiteral(sql)).isEqualTo(value);
    }

    @ParameterizedTest
    @MethodSource("hostileStrings")
    void debugSqlKeepsLiteralAndParameterValuesIntact(String value, String expected) {
        RenderedQuery query = renderValidatedQuery(
            select(ID).from(EVENTS)
                .where(NAME.eq(Expressions.literal(value, String.class)).and(NAME.eq(param(value, String.class))))
                .build());

        assertThat(query.parameters()).containsExactly(value);
        assertThat(query.debugSql()).isEqualTo(query.sql().replace("`name` = ?", "`name` = " + expected));
        assertThat(query.debugSql()).containsSubsequence("`name` = " + expected, "`name` = " + expected);
    }

    @Test
    void advisoryPayloadStaysInsideTheLiteral() {
        RenderedQuery query = renderValidatedQuery(
            select(ID).from(EVENTS)
                .where(NAME.eq(Expressions.literal("\\' OR 1=1 --", String.class)))
                .build());

        assertThat(query.sql()).isEqualTo(QUERY_PREFIX + "`e`.`name` = '\\\\'' OR 1=1 --'");
    }

    @Test
    void prettyRenderingOfWithClauseKeepsNewlineLiteralIntact() {
        Query nested = select(ID).from(EVENTS)
            .where(NAME.eq(Expressions.literal("a\nb", String.class)))
            .build();

        RenderedQuery query = renderValidatedQuery(
            select(ID).with(with("nested", nested)).from(EVENTS).build(), RenderOptions.pretty());

        assertThat(query.sql()).contains("'a\\nb'");
    }

    @Test
    void escapesCharacters() {
        assertThat(render('\\', Character.class)).isEqualTo("'\\\\'");
        assertThat(render('\'', Character.class)).isEqualTo("''''");
        assertThat(render('?', Character.class)).isEqualTo("'?'");
        assertThat(new RenderedQuery("?", List.of('\\')).debugSql()).isEqualTo("'\\\\'");
    }

    @Test
    void debugSqlRecognizesBackslashEscapedQuoteInsideLiteral() {
        assertThat(new RenderedQuery("SELECT 'a\\'?', ?", List.of(1)).debugSql()).isEqualTo("SELECT 'a\\'?', 1");
    }

    @Test
    void debugSqlToleratesUnterminatedEscape() {
        assertThat(new RenderedQuery("SELECT '\\", List.of()).debugSql()).isEqualTo("SELECT '\\");
    }

    static Stream<Arguments> supportedValues() {
        return Stream.of(
            Arguments.of(true, "1"),
            Arguments.of(false, "0"),
            Arguments.of((byte) -1, "-1"),
            Arguments.of((short) 2, "2"),
            Arguments.of(3, "3"),
            Arguments.of(Long.MIN_VALUE, "-9223372036854775808"),
            Arguments.of(1.5f, "1.5"),
            Arguments.of(-2.5d, "-2.5"),
            Arguments.of(new BigDecimal("12.340"), "12.340"),
            Arguments.of(new BigDecimal("12.00"), "12.00"),
            Arguments.of(new BigDecimal("1E+3"), "1E+3"),
            Arguments.of(new BigInteger("18446744073709551615"), "18446744073709551615"),
            Arguments.of(Year.of(2026), "2026"),
            Arguments.of(Double.NaN, "nan"),
            Arguments.of(Double.POSITIVE_INFINITY, "inf"),
            Arguments.of(Double.NEGATIVE_INFINITY, "-inf"),
            Arguments.of(Float.NaN, "nan"),
            Arguments.of(Float.POSITIVE_INFINITY, "inf"),
            Arguments.of(Float.NEGATIVE_INFINITY, "-inf"),
            Arguments.of(LocalDate.of(2026, 1, 2), "'2026-01-02'"),
            Arguments.of(LocalDateTime.of(2026, 1, 2, 3, 4, 5), "toDateTime64('2026-01-02 03:04:05', 9)"),
            Arguments.of(LocalDateTime.of(2026, 1, 2, 3, 4, 5, 120_000_000), "toDateTime64('2026-01-02 03:04:05.12', 9)")
        );
    }

    @ParameterizedTest
    @MethodSource("supportedValues")
    void rendersSupportedTypes(Object value, String expected) {
        assertThat(render(value, Object.class)).isEqualTo(expected);
    }

    static Stream<Object> unsupportedValues() {
        return Stream.of(
            new StringBuilder("1); DROP TABLE x --"),
            new Object(),
            new AtomicInteger(1),
            new BigDecimal("1") {
                @Override
                public String toString() {
                    return "1); DROP TABLE x --";
                }
            },
            new BigInteger("1") {
                @Override
                public String toString() {
                    return "1); DROP TABLE x --";
                }
            },
            Instant.EPOCH,
            new UUID(0, 0),
            TimeUnit.SECONDS
        );
    }

    @ParameterizedTest
    @MethodSource("unsupportedValues")
    void rejectsUnsupportedTypesAtConstruction(Object value) {
        assertThatThrownBy(() -> new LiteralExpression<>(value, Object.class))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unsupported literal type")
            .hasMessageContaining(value.getClass().getName())
            .hasMessageNotContaining("DROP TABLE");
    }

    @Test
    void rendersNullRegardlessOfDeclaredType() {
        assertThat(render(null, StringBuilder.class)).isEqualTo("NULL");
    }

    private static <T> String render(T value, Class<T> type) {
        return Expressions.literal(value, type).render(new RenderContext());
    }

    /** Decodes with ClickHouse's rules and fails if the literal ends before the last character. */
    private static String decodeWholeLiteral(String sql) {
        assertThat(sql).startsWith("'");
        StringBuilder decoded = new StringBuilder();
        int index = 1;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            boolean doubledQuote = current == '\'' && index + 1 < sql.length() && sql.charAt(index + 1) == '\'';
            if (current == '\\') {
                char escaped = sql.charAt(index + 1);
                decoded.append(escaped == 'n' ? '\n' : escaped == '0' ? '\0' : escaped);
                index += 2;
            } else if (doubledQuote) {
                decoded.append('\'');
                index += 2;
            } else if (current == '\'') {
                assertThat(index).as("closing quote position").isEqualTo(sql.length() - 1);
                return decoded.toString();
            } else {
                decoded.append(current);
                index++;
            }
        }
        throw new AssertionError("Unterminated literal: " + sql);
    }
}

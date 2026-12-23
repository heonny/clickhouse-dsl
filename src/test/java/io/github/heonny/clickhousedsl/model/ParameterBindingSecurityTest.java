package io.github.heonny.clickhousedsl.model;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ParameterBindingSecurityTest {

    private static final Table NUMBERS = Table.of("system.numbers");
    private static final Column<Long> NUMBER = NUMBERS.column("number", Long.class);

    private record UserId(String value) {
        @Override
        public String toString() {
            return value;
        }
    }

    private enum Status {
        ACTIVE {
            @Override
            public String toString() {
                return "1 OR 1=1";
            }
        },
        DELETED
    }

    static Stream<Object> unsafeValues() {
        return Stream.of(
            new UserId("5 OR 1"),
            new StringBuilder("1 + 41"),
            new BigDecimal("1") {
                @Override
                public String toString() {
                    return "1 + 41";
                }
            },
            new Timestamp(0) {
                @Override
                public String toString() {
                    return "1 + 41";
                }
            },
            Status.ACTIVE,
            Status.DELETED,
            'a',
            new char[] {'a'},
            Optional.of("a"),
            Map.of("a", 1),
            URI.create("x:1+41"),
            List.of(new UserId("version()")),
            Set.of(new UserId("version()")),
            new Object[] {new UserId("version()")},
            new UserId[] {new UserId("version()")},
            List.of(List.of(1), List.of(Set.of(new UserId("version()")))),
            List.of('a')
        );
    }

    @ParameterizedTest
    @MethodSource("unsafeValues")
    void parameterRejectsUnsafeValueAtConstruction(Object value) {
        assertThatThrownBy(() -> Expressions.param(value, Object.class))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unsupported parameter type")
            .hasMessageNotContaining("version()")
            .hasMessageNotContaining("1 + 41");
    }

    @ParameterizedTest
    @MethodSource("unsafeValues")
    void renderContextRejectsUnsafeValueFromCustomExpressions(Object value) {
        RenderContext context = new RenderContext();

        assertThatThrownBy(() -> context.addParameter(value)).isInstanceOf(IllegalArgumentException.class);
        assertThat(context.parameters()).isEmpty();
    }

    @Test
    void typedColumnComparisonRejectsValueObject() {
        Column<UserId> id = NUMBERS.column("number", UserId.class);

        assertThatThrownBy(() -> id.eq(new UserId("5 OR 1"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectionTellsCallerHowToBindEnumsAndCharacters() {
        assertThatThrownBy(() -> Expressions.param(Status.ACTIVE, Status.class)).hasMessageContaining("name()");
        assertThatThrownBy(() -> Expressions.param('a', Character.class)).hasMessageContaining("String");
    }

    static Stream<Object> safeValues() {
        Instant instant = Instant.parse("2026-01-02T03:04:05.123456789Z");
        return Stream.of(
            "a'\\?", true, (byte) 1, (short) 1, 1, 1L, 1.5f, Double.NaN,
            new BigDecimal("1.50"), new BigInteger("18446744073709551615"),
            LocalDate.of(2026, 1, 2), LocalTime.of(3, 4, 5), LocalDateTime.of(2026, 1, 2, 3, 4, 5),
            instant, OffsetDateTime.parse("2026-01-02T03:04:05+09:00"),
            ZonedDateTime.parse("2026-01-02T03:04:05+09:00[Asia/Seoul]"),
            java.sql.Date.valueOf("2026-01-02"), Timestamp.from(instant), new UUID(1, 2),
            Duration.ofSeconds(5), Time.valueOf("03:04:05"), address("10.0.0.1"), address("::1"),
            List.of(), List.of("a", "b"), Arrays.asList(1, null), List.of(List.of(1), List.of()),
            new LinkedHashSet<>(List.of(3, 1, 2)),
            new byte[] {1}, new int[] {1, 2}, new short[] {1}, new long[] {1},
            new float[] {1f}, new double[] {1d}, new boolean[] {true}, new String[] {"a", null}, new int[][] {{1}, {}}
        );
    }

    @ParameterizedTest
    @MethodSource("safeValues")
    void bindsSupportedValueUnchanged(Object value) {
        RenderContext context = new RenderContext();

        assertThat(Expressions.param(value, Object.class).render(context)).isEqualTo("?");
        assertThat(context.parameters()).hasSize(1);
        assertThat(Arrays.deepEquals(context.parameters().toArray(), new Object[] {value})).isTrue();
    }

    private static InetAddress address(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    @Test
    void rejectsContainersThatContainThemselves() {
        List<Object> list = new ArrayList<>();
        list.add(list);
        Object[] array = new Object[1];
        array[0] = array;

        assertThatThrownBy(() -> Expressions.param(list, List.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Expressions.param(array, Object[].class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Expressions.literal(list, List.class)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bindsNull() {
        RenderContext context = new RenderContext();

        Expressions.param(null, UserId.class).render(context);

        assertThat(context.parameters()).containsExactly((Object) null);
    }

    @Test
    void containersCannotChangeAfterTheyWereChecked() {
        List<Object> list = new ArrayList<>(List.of(1));
        Object[] array = {1};
        RenderContext context = new RenderContext();
        context.addParameter(list);
        context.addParameter(array);

        list.set(0, new UserId("version()"));
        array[0] = new UserId("version()");

        assertThat(context.parameters().get(0)).isEqualTo(List.of(1));
        assertThat((Object[]) context.parameters().get(1)).containsExactly(1);
    }

    @Test
    void containerMutatedBetweenConstructionAndRenderingIsCheckedAgain() {
        List<Object> list = new ArrayList<>(List.of(1));
        ParameterExpression<?> parameter = Expressions.param(list, List.class);
        list.set(0, new UserId("version()"));

        assertThatThrownBy(() -> parameter.render(new RenderContext())).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Object> unsafeSettingValues() {
        return Stream.of(
            new StringBuilder("1, max_block_size = 7"), new UserId("1"), Status.DELETED, '1',
            List.of(1), new int[] {1}, LocalDate.of(2026, 1, 2)
        );
    }

    @ParameterizedTest
    @MethodSource("unsafeSettingValues")
    void settingRejectsAnythingButStringsBooleansAndNumbers(Object value) {
        assertThatThrownBy(() -> Setting.of("max_threads", value))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unsupported setting value type")
            .hasMessageContaining("max_threads");
    }

    @Test
    void settingAcceptsStringsBooleansAndNumbers() {
        for (Object value : List.of("a'\\", true, 4, 4L, 0.25, new BigDecimal("4"), BigInteger.TEN)) {
            assertThat(Setting.of("max_threads", value).value()).isEqualTo(value);
        }
    }

    @Test
    void limitSampleAndSettingsStillRender() {
        assertThatCode(() -> {
            RenderedQuery query = renderValidatedQuery(
                select(NUMBER).from(NUMBERS).sample(0.5).limit(4).settings(Setting.of("max_threads", 2)).build());
            assertThat(query.parameters()).containsExactly(0.5, 4, 2);
        }).doesNotThrowAnyException();
    }
}

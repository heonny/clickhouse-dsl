package io.github.heonny.clickhousedsl.validate;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.explain;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.maxThreads;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.render;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidated;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedExplain;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedExplainQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.heonny.clickhousedsl.explain.ExplainQuery;
import io.github.heonny.clickhousedsl.explain.ExplainType;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Expressions;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class NestedQueryValidationTest {

    private static final Table EVENTS = Table.of("events");
    private static final Column<Long> ID = EVENTS.column("id", Long.class);

    private final SemanticAnalyzer analyzer = new SemanticAnalyzer();

    @Test
    void rejectsInvalidCteAndNamesItsAlias() {
        Query query = select(ID).with(with("c", invalidQuery())).from(EVENTS).build();

        assertThatThrownBy(() -> renderValidated(query))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("GROUP_BY_REQUIRED")
            .hasMessageContaining("CTE c: ");
    }

    @Test
    void rejectsInvalidUnionBranchAndNamesItsPosition() {
        Query query = select(ID, ID).from(EVENTS).unionAll(validPair()).unionAll(invalidQuery()).build();

        assertThatThrownBy(() -> renderValidated(query)).isInstanceOf(QueryValidationException.class);
        assertThat(analyzer.validate(query).errors()).singleElement().satisfies(error -> {
            assertThat(error.code()).isEqualTo("GROUP_BY_REQUIRED");
            assertThat(error.clause()).isEqualTo(ValidationClause.SELECT);
            assertThat(error.detail()).startsWith("UNION branch 2: ");
        });
    }

    @Test
    void reportsFullPathForQueriesNestedMoreThanOnce() {
        Query branch = select(ID).with(with("inner", invalidQuery())).from(EVENTS).build();
        Query cte = select(ID).from(EVENTS).unionAll(branch).build();
        Query query = select(ID).with(with("outer", cte)).from(EVENTS).build();

        assertThat(analyzer.validate(query).errors()).singleElement()
            .extracting(ValidationError::detail).asString()
            .startsWith("CTE outer > UNION branch 1 > CTE inner: ");
    }

    @Test
    void reportsTopLevelErrorsFirstAndWithoutLocationPrefix() {
        Query query = select(ID, count()).with(with("c", invalidQuery())).from(EVENTS).build();

        assertThat(analyzer.validate(query).errors()).extracting(ValidationError::detail)
            .satisfiesExactly(
                first -> assertThat(first).startsWith("Found at least one aggregate"),
                second -> assertThat(second).startsWith("CTE c: Found at least one aggregate")
            );
    }

    @Test
    void acceptsValidNestedQueries() {
        Query query = select(ID, ID).with(with("c", validPair())).from(EVENTS).unionAll(validPair()).build();

        assertThat(analyzer.validate(query).valid()).isTrue();
    }

    @Test
    void validatedExplainRejectsInvalidQueryWhilePlainRenderStillAcceptsIt() {
        ExplainQuery explainQuery = explain(ExplainType.PLAN, invalidQuery());

        assertThatThrownBy(() -> renderValidatedExplain(explainQuery))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("GROUP_BY_REQUIRED");
        assertThatThrownBy(() -> renderValidatedExplainQuery(explainQuery)).isInstanceOf(QueryValidationException.class);
        assertThat(render(explainQuery)).startsWith("EXPLAIN PLAN SELECT ");
    }

    @Test
    void validatedExplainMatchesPlainRenderForValidQuery() {
        ExplainQuery explainQuery = explain(ExplainType.PLAN, select(ID).from(EVENTS).where(ID.eq(7L)).build());

        assertThat(renderValidatedExplain(explainQuery)).isEqualTo(render(explainQuery));
        assertThat(renderValidatedExplainQuery(explainQuery).parameters()).containsExactly(7L);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -3, Integer.MIN_VALUE})
    void rejectsNonPositiveLimitFromQueryConstructor(int limit) {
        Query query = constructed(null, limit);

        assertThatThrownBy(() -> renderValidated(query))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("LIMIT_OUT_OF_RANGE");
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0d, -0.5d, 1.0001d, 5.0d, Double.NaN, Double.POSITIVE_INFINITY})
    void rejectsOutOfRangeSampleRatioFromQueryConstructor(double ratio) {
        Query query = constructed(ratio, null);

        assertThatThrownBy(() -> renderValidated(query))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("SAMPLE_RATIO_OUT_OF_RANGE");
    }

    @Test
    void reportsBothRangeErrorsTogether() {
        assertThat(analyzer.validate(constructed(5.0d, -3)).errors())
            .extracting(ValidationError::code)
            .containsExactly("SAMPLE_RATIO_OUT_OF_RANGE", "LIMIT_OUT_OF_RANGE");
    }

    @Test
    void acceptsBoundaryLimitAndSampleRatio() {
        assertThatCode(() -> renderValidated(constructed(1.0d, 1))).doesNotThrowAnyException();
        assertThatCode(() -> renderValidated(constructed(Double.MIN_VALUE, Integer.MAX_VALUE))).doesNotThrowAnyException();
    }

    @Test
    void acceptsNestingAtLimitAndRejectsDeeperNesting() {
        assertThat(analyzer.validate(nestedCtes(99)).valid()).isTrue();
        assertThat(analyzer.validate(nestedCtes(100)).errors())
            .extracting(ValidationError::code)
            .containsExactly("QUERY_NESTING_TOO_DEEP");
    }

    @Test
    void rejectsVeryDeepNestingWithoutStackOverflow() {
        Query unions = select(ID).from(EVENTS).build();
        for (int i = 0; i < 100_000; i++) {
            unions = select(ID).from(EVENTS).unionAll(unions).build();
        }
        Query query = unions;

        assertThatThrownBy(() -> renderValidated(query))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("QUERY_NESTING_TOO_DEEP");
    }

    @ParameterizedTest
    @MethodSource("unionTypePairs")
    void acceptsUnionTypesWithCommonClickHouseType(Class<?> left, Class<?> right, boolean compatible) {
        for (List<Class<?>> pair : List.of(List.<Class<?>>of(left, right), List.<Class<?>>of(right, left))) {
            Query union = select(literal(null, pair.get(0))).from(EVENTS)
                .unionAll(select(literal(null, pair.get(1))).from(EVENTS).build())
                .build();
            Query nested = select(ID).with(with("c", union)).from(EVENTS).build();

            for (Query query : List.of(union, nested)) {
                assertThat(analyzer.validate(query).errors()).extracting(ValidationError::code)
                    .isEqualTo(compatible ? List.of() : List.of("UNION_SELECTION_TYPE_MISMATCH"));
            }
        }
    }

    @Test
    void requiresOneCommonTypeAcrossAllUnionBranches() {
        assertThat(analyzer.validate(unionOf(Integer.class, Long.class, BigInteger.class)).valid()).isTrue();
        assertThat(analyzer.validate(unionOf(Integer.class, Short.class, Double.class)).valid()).isTrue();
        for (Query query : List.of(
            unionOf(Integer.class, BigInteger.class, Double.class),
            unionOf(Boolean.class, Long.class, Double.class),
            unionOf(Integer.class, BigDecimal.class, Float.class)
        )) {
            assertThat(analyzer.validate(query).errors()).singleElement()
                .satisfies(error -> assertThat(error.code()).isEqualTo("UNION_SELECTION_TYPE_MISMATCH"));
        }
    }

    private static Query unionOf(Class<?> primary, Class<?>... branches) {
        var query = select(literal(null, primary)).from(EVENTS);
        for (Class<?> branch : branches) {
            query = query.unionAll(select(literal(null, branch)).from(EVENTS).build());
        }
        return query.build();
    }

    static Stream<Arguments> unionTypePairs() {
        return Stream.of(
            Arguments.of(Long.class, Integer.class, true),
            Arguments.of(Short.class, Byte.class, true),
            Arguments.of(BigInteger.class, Long.class, true),
            Arguments.of(BigDecimal.class, Long.class, true),
            Arguments.of(Boolean.class, Long.class, true),
            Arguments.of(Boolean.class, Double.class, true),
            Arguments.of(Integer.class, Double.class, true),
            Arguments.of(Integer.class, Float.class, true),
            Arguments.of(LocalDate.class, LocalDateTime.class, true),
            Arguments.of(LocalDateTime.class, Instant.class, true),
            Arguments.of(Long.class, Double.class, false),
            Arguments.of(BigInteger.class, Double.class, false),
            Arguments.of(BigDecimal.class, Double.class, false),
            Arguments.of(BigDecimal.class, BigInteger.class, false),
            Arguments.of(String.class, Long.class, false),
            Arguments.of(String.class, Boolean.class, false),
            Arguments.of(String.class, LocalDate.class, false),
            Arguments.of(LocalDate.class, Long.class, false),
            Arguments.of(List.class, Long.class, false)
        );
    }

    @Test
    void rejectsSettingsOnUnionBranchAndPointsToOuterQuery() {
        Query branch = select(ID).from(EVENTS).settings(maxThreads(1)).build();
        Query query = select(ID).from(EVENTS).unionAll(select(ID).from(EVENTS).build()).union(branch).build();

        assertThatThrownBy(() -> renderValidated(query))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("UNION_BRANCH_SETTINGS_NOT_ALLOWED")
            .hasMessageContaining("outer query")
            .hasMessageContaining("UNION branch 2");
    }

    @Test
    void acceptsSettingsOnOuterUnionQueryAndInsideCte() {
        Query plain = select(ID).from(EVENTS).build();
        Query cte = select(ID).from(EVENTS).settings(maxThreads(1)).build();
        Query unionInCte = select(ID).from(EVENTS).unionAll(plain).settings(maxThreads(1)).build();
        Query branchWithCte = select(ID).with(with("d", cte)).from(EVENTS).build();
        Query query = select(ID).with(with("a", cte), with("b", unionInCte)).from(EVENTS)
            .unionAll(branchWithCte).settings(maxThreads(2)).build();

        assertThat(analyzer.validate(query).errors()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"max_memory_usage", "max_execution_time", "max_result_rows", "result_overflow_mode"})
    void rejectsSettingThatClickHouseDoesNotApplyInsideCte(String name) {
        Query limited = select(ID).from(EVENTS).settings(maxThreads(1), Setting.of(name, 1)).build();
        Query nested = select(ID).with(with("inner", limited)).from(EVENTS).build();

        assertThatThrownBy(() -> renderValidated(select(ID).with(with("c", limited)).from(EVENTS).build()))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("CTE_SETTING_NOT_APPLIED")
            .hasMessageContaining("outermost query")
            .hasMessageContaining("CTE c declares " + name);
        assertThat(analyzer.validate(select(ID).from(EVENTS).unionAll(nested).build()).errors()).singleElement()
            .extracting(ValidationError::detail).isEqualTo("UNION branch 1: CTE inner declares " + name + ".");
        assertThat(analyzer.validate(limited).valid()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"max_rows_to_read", "max_rows_to_group_by", "max_block_size", "unknown_setting"})
    void acceptsAppliedOrUnknownSettingInsideCte(String name) {
        Query cte = select(ID).from(EVENTS).settings(Setting.of(name, 1)).build();

        assertThat(analyzer.validate(select(ID).with(with("c", cte)).from(EVENTS).build()).errors()).isEmpty();
    }

    @Test
    void rejectsSettingsOnUnionBranchInsideCte() {
        Query branch = select(ID).from(EVENTS).settings(maxThreads(1)).build();
        Query query = select(ID).with(with("c", select(ID).from(EVENTS).unionAll(branch).build())).from(EVENTS).build();

        assertThat(analyzer.validate(query).errors()).singleElement().satisfies(error -> {
            assertThat(error.code()).isEqualTo("UNION_BRANCH_SETTINGS_NOT_ALLOWED");
            assertThat(error.clause()).isEqualTo(ValidationClause.SETTINGS);
            assertThat(error.detail()).startsWith("CTE c: UNION branch 1 ");
        });
    }

    @Test
    void rejectsReusedNodesThatExpandBeyondLimit() {
        Expression<Boolean> condition = ID.eq(1L);
        for (int i = 0; i < 60; i++) {
            condition = Expressions.and(condition, condition);
        }
        Query plain = select(ID).from(EVENTS).build();
        Query union = plain;
        for (int i = 0; i < 60; i++) {
            union = select(ID).from(EVENTS).unionAll(union).unionAll(union).build();
        }
        for (Query query : List.of(select(ID).from(EVENTS).where(condition).build(), union)) {
            assertTimeoutPreemptively(Duration.ofSeconds(20), () ->
                assertThat(analyzer.validate(query).errors())
                    .extracting(ValidationError::code)
                    .containsExactly("QUERY_TOO_LARGE"));
        }
    }

    @Test
    void acceptsModestReuseOfTheSameNodes() {
        Query shared = select(ID).from(EVENTS).where(ID.eq(1L)).build();
        Query query = select(ID).with(with("a", shared), with("b", shared)).from(EVENTS).unionAll(shared).build();

        assertThat(analyzer.validate(query).valid()).isTrue();
    }

    private static Query nestedCtes(int levels) {
        Query query = select(ID).from(EVENTS).build();
        for (int i = 0; i < levels; i++) {
            query = select(ID).with(with("c", query)).from(EVENTS).build();
        }
        return query;
    }

    private static Query invalidQuery() {
        return select(ID, count()).from(EVENTS).build();
    }

    private static Query validPair() {
        return select(ID, ID).from(EVENTS).build();
    }

    private static Query constructed(Double sampleRatio, Integer limit) {
        return new Query(
            List.of(ID), List.of(), EVENTS, List.of(), List.of(), sampleRatio,
            null, null, List.of(), null, List.of(), limit, List.of(), List.of()
        );
    }
}

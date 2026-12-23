package io.github.heonny.clickhousedsl.validate;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.allOf;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.ref;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sum;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sumState;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.window;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl.BuildStep;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Expected outcomes match ClickHouse 26.10 and 26.12 for a table {@code e (id Int64, s String, n Int64)}.
 */
class GroupingValidationTest {

    private static final Table E = Table.of("e");
    private static final Table T = Table.of("e").as("t");
    private static final Column<Long> ID = E.column("id", Long.class);
    private static final Column<String> S = E.column("s", String.class);
    private static final Column<Long> N = E.column("n", Long.class);

    private final SemanticAnalyzer analyzer = new SemanticAnalyzer();

    static Stream<Arguments> accepted() {
        return Stream.of(
            args("alias, grouped by expression", select(ID.as("k"), count()).from(E).groupBy(ID)),
            args("alias, grouped by alias reference", select(ID.as("k"), count()).from(E).groupBy(ref("k", Long.class))),
            args("alias named like its column", select(ID.as("id"), count()).from(E).groupBy(ref("id", Long.class))),
            args("column, grouped by unqualified name", select(ID, count()).from(E).groupBy(ref("id", Long.class))),
            args("unqualified name, grouped by column", select(ref("id", Long.class), count()).from(E).groupBy(ID)),
            args("qualified name, grouped by column", select(ref("e.id", Long.class), count()).from(E).groupBy(ID)),
            args("column behind a grouped alias", select(ID.as("k"), ID, count()).from(E).groupBy(ref("k", Long.class))),
            args("aliased grouping key", select(S, count()).from(E).groupBy(S.as("z"))),
            args("literal with aggregate", select(literal("all", String.class), count()).from(E)),
            args("aliased literal with aggregate", select(literal("all", String.class).as("a"), count()).from(E)),
            args("parameter with aggregate", select(param("all", String.class), count()).from(E)),
            args("literal in grouped query", select(literal("all", String.class), S, count()).from(E).groupBy(S)),
            args("function of literal", select(round(literal(1.5d, Double.class)), count()).from(E)),
            args("function of aggregate, grouped", select(S, round(sum(N))).from(E).groupBy(S)),
            args("function of aggregate, ungrouped", select(round(sum(N)), count()).from(E)),
            args("comparison of aggregate, grouped", select(S, sum(N).gt(literal(0L, Long.class))).from(E).groupBy(S)),
            args("comparison of aggregate, ungrouped", select(sum(N).gt(literal(0L, Long.class)), count()).from(E)),
            args("aggregate combined with grouped column", select(S, plus(sum(N), length(S))).from(E).groupBy(S)),
            args("function of grouped column", select(lower(S), count()).from(E).groupBy(S)),
            args("arithmetic on grouped column", select(divide(ID, literal(2L, Long.class)), count()).from(E).groupBy(ID)),
            args("equal function built twice", select(lower(S), count()).from(E).groupBy(lower(S))),
            args("function around grouped function", select(upper(lower(S)), count()).from(E).groupBy(lower(S))),
            args("equal function with literal", select(concat(S, "x"), count()).from(E).groupBy(concat(S, "x"))),
            args("function behind grouped alias", select(lower(S).as("k"), lower(S), count()).from(E).groupBy(ref("k", String.class))),
            args("alias shadowing its source column", select(lower(S).as("s"), count()).from(E).groupBy(S)),
            args("reference to aggregate alias", select(S, sum(N).as("total"), ref("total", Long.class).gt(literal(0L, Long.class))).from(E).groupBy(S)),
            args("reference to grouped alias", select(S.as("k"), lower(ref("k", String.class)), count()).from(E).groupBy(S)),
            args("reference to literal alias", select(literal("x", String.class).as("k"), ref("k", String.class), count()).from(E)),
            args("window over grouped column", select(S, count().over(window().partitionBy(S))).from(E).groupBy(S)),
            args("window ordered by aggregate", select(S, count().over(window().orderBy(desc(sum(N))))).from(E).groupBy(S)),
            args("window over aggregate", select(S, sum(sum(N)).over(window())).from(E).groupBy(S)),
            args("empty window beside aggregate", select(count().over(window()), count()).from(E)),
            args("window without aggregation", select(ID, sum(N).over(window().partitionBy(S))).from(E)),
            args("HAVING on aggregate alias", select(S, count().as("c")).from(E).groupBy(S).having(ref("c", Long.class).gt(literal(0L, Long.class)))),
            args("HAVING on grouped alias", select(ID.as("k"), count()).from(E).groupBy(ref("k", Long.class)).having(ref("k", Long.class).gt(literal(0L, Long.class)))),
            args("HAVING on column behind grouped alias", select(ID.as("k"), count()).from(E).groupBy(ref("k", Long.class)).having(ID.gt(literal(0L, Long.class)))),
            args("HAVING on equal function", select(lower(S), count()).from(E).groupBy(lower(S)).having(lower(S).eq(literal("a", String.class)))),
            args("name inside function, grouped by column function", select(lower(ref("s", String.class)), count()).from(E).groupBy(lower(S))),
            args("column function, grouped by name inside function", select(lower(S), count()).from(E).groupBy(lower(ref("s", String.class)))),
            args("alias inside function, grouped by column function", select(S.as("k"), lower(ref("k", String.class)), count()).from(E).groupBy(S, lower(S))),
            args("alias hiding the column it reads, grouped by column", select(lower(ref("s", String.class)).as("s"), count()).from(E).groupBy(S)),
            args("alias hiding the column it reads, grouped by name", select(lower(ref("s", String.class)).as("s"), count()).from(E).groupBy(ref("s", String.class))),
            args("alias declared in GROUP BY", select(ref("z", String.class), count()).from(E).groupBy(S.as("z"))),
            args("join grouped by qualified column", select(T.column("id", Long.class), count()).from(E).innerJoin(T).on(ID, T.column("id", Long.class)).groupBy(T.column("id", Long.class)))
        );
    }

    static Stream<Arguments> rejected() {
        return Stream.of(
            args("column with aggregate", "GROUP_BY_REQUIRED", select(ID, count()).from(E)),
            args("aliased column with aggregate", "GROUP_BY_REQUIRED", select(ID.as("k"), count()).from(E)),
            args("function of column with aggregate", "GROUP_BY_REQUIRED", select(lower(S), count()).from(E)),
            args("function of column with function of aggregate", "GROUP_BY_REQUIRED", select(lower(S), round(sum(N))).from(E)),
            args("column inside aggregate arithmetic", "GROUP_BY_REQUIRED", select(divide(sum(N), ID)).from(E)),
            args("column with aggregate state", "GROUP_BY_REQUIRED", select(ID, sumState(N)).from(E)),
            args("reference to plain alias", "GROUP_BY_REQUIRED", select(ID.as("k"), ref("k", Long.class), count()).from(E)),
            args("column with window ordered by aggregate", "GROUP_BY_REQUIRED", select(ID, count().over(window().orderBy(desc(sum(N))))).from(E)),
            args("column missing from GROUP BY", "GROUP_BY_MISMATCH", select(ID, count()).from(E).groupBy(S)),
            args("aliased column missing from GROUP BY", "GROUP_BY_MISMATCH", select(ID.as("k"), count()).from(E).groupBy(S)),
            args("column behind grouped function", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(lower(S))),
            args("function with different literal", "GROUP_BY_MISMATCH", select(concat(S, "y"), count()).from(E).groupBy(concat(S, "x"))),
            args("column inside aggregate function call", "GROUP_BY_MISMATCH", select(S, plus(sum(N), ID)).from(E).groupBy(S)),
            args("column compared with aggregate", "GROUP_BY_MISMATCH", select(S, sum(N).gt(ID)).from(E).groupBy(S)),
            args("column in logical aggregate condition", "GROUP_BY_MISMATCH",
                select(S, allOf(sum(N).gt(literal(0L, Long.class)), ID.gt(literal(0L, Long.class)))).from(E).groupBy(S)),
            args("reference to ungrouped alias", "GROUP_BY_MISMATCH", select(ID.as("k"), ref("k", Long.class), S).from(E).groupBy(S)),
            args("window argument not grouped", "GROUP_BY_MISMATCH", select(S, sum(N).over(window().partitionBy(S))).from(E).groupBy(S)),
            args("window order not grouped", "GROUP_BY_MISMATCH", select(S, count().over(window().orderBy(ID.desc()))).from(E).groupBy(S)),
            args("different name inside grouped function", "GROUP_BY_MISMATCH", select(round(ref("id", Long.class)), count()).from(E).groupBy(round(N))),
            args("only a literal is grouped", "GROUP_BY_MISMATCH", select(ID, count()).from(E).groupBy(literal("x", String.class))),
            args("alias captures the grouping name", "GROUP_BY_MISMATCH", select(ID.as("s"), S, count()).from(E).groupBy(ref("s", String.class))),
            args("alias shadows the grouped column", "GROUP_BY_MISMATCH", select(ID.as("s"), ref("s", Long.class), count()).from(E).groupBy(S)),
            args("joined column with ambiguous name", "GROUP_BY_MISMATCH",
                select(T.column("id", Long.class), count()).from(E).innerJoin(T).on(ID, T.column("id", Long.class)).groupBy(ref("id", Long.class))),
            args("HAVING on ungrouped column", "HAVING_EXPRESSION_NOT_GROUPED", select(S, count()).from(E).groupBy(S).having(ID.gt(literal(0L, Long.class)))),
            args("HAVING on column inside aggregate arithmetic", "HAVING_EXPRESSION_NOT_GROUPED",
                select(S).from(E).groupBy(S).having(divide(sum(N), ID).gt(literal(1.0d, Double.class))))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    void acceptsAtTopLevelInCteAndInUnionBranch(String name, Query query) {
        assertThat(analyzer.validate(query).errors()).isEmpty();
        assertThat(analyzer.validate(inCte(query)).errors()).isEmpty();
        assertThat(analyzer.validate(inUnionBranch(query)).errors()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejected")
    void rejectsAtTopLevelInCteAndInUnionBranch(String name, Query query, String code) {
        for (Query located : List.of(query, inCte(query), inUnionBranch(query))) {
            assertThat(analyzer.validate(located).errors()).extracting(ValidationError::code).containsExactly(code);
        }
    }

    @Test
    void terminatesOnReferenceCyclesAndLongAliasChains() {
        Query cycle = select(ref("b", Long.class).as("a"), ref("a", Long.class).as("b"), count()).from(E).build();
        assertThat(analyzer.validate(cycle).errors()).extracting(ValidationError::code).containsExactly("GROUP_BY_REQUIRED");

        Expression<?>[] chain = new Expression<?>[50_001];
        chain[0] = count();
        for (int i = 1; i < chain.length; i++) {
            chain[i] = plus(ref("a" + (i + 1), Long.class), ref("a" + (i + 1), Long.class)).as("a" + i);
        }
        assertTimeoutPreemptively(Duration.ofSeconds(20), () ->
            assertThat(analyzer.validate(select(chain).from(E).build()).errors())
                .extracting(ValidationError::code)
                .containsExactly("GROUP_BY_REQUIRED"));
    }

    @Test
    void comparesLargeGroupingKeysInReasonableTime() {
        Expression<?>[] arguments = new Expression<?>[100_000];
        Arrays.fill(arguments, literal(1L, Long.class));
        Expression<Long> wide = function("f", Long.class, arguments);
        Expression<Long> deep = wide;
        for (int i = 0; i < 990; i++) {
            deep = function("f", Long.class, deep);
        }
        Expression<?>[] references = new Expression<?>[20_000];
        Arrays.setAll(references, i -> ref("w", Long.class));

        Query deepOverWide = select(deep, count()).from(E).groupBy(lower(S)).build();
        Query repeatedKeys = select(wide.as("w"), count()).from(E).groupBy(references).build();
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(analyzer.validate(deepOverWide).valid()).isTrue();
            assertThat(analyzer.validate(repeatedKeys).valid()).isTrue();
        });
    }

    private static Query inCte(Query query) {
        return select(literal(1, Integer.class)).with(with("c", query)).from(E).build();
    }

    private static Query inUnionBranch(Query query) {
        Expression<?>[] sameTypes = query.selections().stream()
            .map(selection -> literal(null, selection.type()))
            .toArray(Expression<?>[]::new);
        return select(sameTypes).from(E).unionAll(query).build();
    }

    private static Expression<Double> round(Expression<?> argument) {
        return function("round", Double.class, argument);
    }

    private static Expression<Long> plus(Expression<?> left, Expression<?> right) {
        return function("plus", Long.class, left, right);
    }

    private static Expression<Long> length(Expression<?> argument) {
        return function("length", Long.class, argument);
    }

    private static Expression<String> lower(Expression<?> argument) {
        return function("lower", String.class, argument);
    }

    private static Expression<String> upper(Expression<?> argument) {
        return function("upper", String.class, argument);
    }

    private static Expression<String> concat(Expression<?> argument, String suffix) {
        return function("concat", String.class, argument, literal(suffix, String.class));
    }

    private static Sort desc(Expression<?> expression) {
        return new Sort(expression, SortDirection.DESC);
    }

    private static Arguments args(String name, BuildStep query) {
        return Arguments.of(name, query.build());
    }

    private static Arguments args(String name, String code, BuildStep query) {
        return Arguments.of(name, query.build(), code);
    }
}

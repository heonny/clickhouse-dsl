package io.github.heonny.clickhousedsl.validate;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.aggregateFunction;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.allOf;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.ref;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sum;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sumMerge;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sumState;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.window;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl.BuildStep;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Expected outcomes match ClickHouse 26.10 and 26.12 for a table {@code e (id Int64, s String, n Int64)}.
 */
class GroupingValidationTest {

    private static final Table E = Table.of("e");
    private static final Table T = Table.of("e").as("t");
    private static final Column<Long> ID = E.column("id", Long.class);
    private static final Column<String> S = E.column("s", String.class);
    private static final Table U = Table.of("u");
    private static final Column<Long> UID = U.column("id", Long.class);
    private static final Column<String> NAME = U.column("name", String.class);
    private static final Expression<String> SELF = ref("s", String.class).as("s");
    private static final Expression<String> LOWER_AS_K = lower(S).as("k");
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
            args("join grouped by qualified column", select(T.column("id", Long.class), count()).from(E).innerJoin(T).on(ID, T.column("id", Long.class)).groupBy(T.column("id", Long.class))),
            args("join grouped by name of joined column", select(NAME, count()).from(E).innerJoin(U).on(ID, UID).groupBy(ref("name", String.class))),
            args("name of joined column, grouped by column", select(ref("name", String.class), count()).from(E).innerJoin(U).on(ID, UID).groupBy(NAME)),
            args("join grouped by name inside function", select(lower(NAME), count()).from(E).leftJoin(U).on(ID, UID).groupBy(lower(ref("name", String.class)))),
            args("join grouped by name of first table", select(ID, count()).from(E).innerJoin(U).on(ID, UID).groupBy(ref("id", Long.class))),
            args("second join grouped by name", select(Table.of("w").column("only_w", Long.class), count()).from(E).innerJoin(U).on(ID, UID)
                .innerJoin(Table.of("w")).on(ID, Table.of("w").column("id", Long.class)).groupBy(ref("only_w", Long.class))),
            args("table name beside table alias", select(ID, count()).from(T).groupBy(T.column("id", Long.class))),
            args("table name without its database", select(Table.of("db1.e2").column("id", Long.class), count()).from(Table.of("db1.e2")).groupBy(ref("e2.id", Long.class))),
            args("alias defined inside function", select(upper(S.as("u")), count()).from(E).groupBy(ref("u", String.class))),
            args("alias defined inside function and its column", select(upper(S.as("u")), S, count()).from(E).groupBy(ref("u", String.class))),
            args("function around alias, grouped by plain function", select(upper(S.as("u")), count()).from(E).groupBy(upper(S))),
            args("nested alias shared by two selections", select(upper(S.as("u")), lower(S.as("u")), count()).from(E).groupBy(ref("u", String.class))),
            args("alias defined inside aggregate", select(ref("m", Long.class), sum(N.as("m"))).from(E).groupBy(ref("m", Long.class))),
            args("array join alias", select(ref("tag", String.class), count()).from(E).arrayJoin(E.arrayColumn("tags", String.class).as("tag")).groupBy(ref("tag", String.class))),
            args("aliased quotient, grouped by quotient", select(divide(ID, N).as("z"), count()).from(E).groupBy(divide(ID, N))),
            args("alias on last operand", select(divide(ID, N.as("z")), count()).from(E).groupBy(divide(ID, N))),
            args("join name, grouped by qualified name", select(ref("name", String.class), count()).from(E).innerJoin(U).on(ID, UID).groupBy(ref("u.name", String.class))),
            args("join qualified name, grouped by name of first table", select(ref("e.s", String.class), count()).from(E).innerJoin(Table.of("w")).on(ID, Table.of("w").column("id", Long.class)).groupBy(ref("s", String.class))),
            args("literal and equal parameter", select(concat(S, "x"), count()).from(E).groupBy(function("concat", String.class, S, param("x", String.class)))),
            args("parameters of different integer types", select(function("plus", Long.class, N, param(1L, Long.class)), count()).from(E).groupBy(function("plus", Long.class, N, param(1, Integer.class)))),
            args("elements of a tuple key", select(N, S, count()).from(E).groupBy(function("tuple", Object.class, N, function("tuple", Object.class, S, ID)))),
            args("branch a constant condition drops", select(function("if", Long.class, literal(0, Integer.class), N, literal(1L, Long.class)), count()).from(E)),
            args("name aliased to itself", select(SELF, count()).from(E).groupBy(SELF)),
            args("name aliased to itself, grouped by column", select(SELF, count()).from(E).groupBy(S)),
            args("name aliased to itself, grouped by name", select(SELF, count()).from(E).groupBy(ref("s", String.class))),
            args("function of name aliased to itself", select(lower(SELF), count()).from(E).groupBy(SELF)),
            args("function of name aliased to itself, grouped by function of column", select(lower(SELF), count()).from(E).groupBy(lower(S))),
            args("name aliased to itself in every clause", select(SELF, count()).from(E).where(function("notEmpty", Boolean.class, SELF)).groupBy(SELF)
                .having(function("notEmpty", Boolean.class, SELF)).orderBy(desc(SELF))),
            args("array join element aliased to itself", select(ref("tag", String.class).as("tag"), count()).from(E)
                .arrayJoin(E.arrayColumn("tags", String.class).as("tag")).groupBy(ref("tag", String.class).as("tag"))),
            args("CTE column aliased to itself", select(ref("c", Long.class).as("c"), count())
                .with(with("t1", select(N.as("c")).from(E).build())).from(Table.of("t1")).groupBy(ref("c", Long.class).as("c"))),
            args("joined name aliased to itself", select(ref("name", String.class).as("name"), count()).from(E).innerJoin(U).on(ID, UID)
                .groupBy(ref("name", String.class).as("name"))),
            args("function of renamed name, grouped by function of column", select(lower(ref("s", String.class).as("k")), ref("k", String.class), count()).from(E)
                .groupBy(ref("k", String.class), lower(S))),
            args("function of alias, grouped by its definition", select(lower(S).as("k"), upper(ref("k", String.class)), count()).from(E).groupBy(upper(lower(S)), lower(S))),
            args("function of nested alias, grouped by name", select(upper(lower(S).as("k")), count()).from(E).groupBy(upper(ref("k", String.class)))),
            args("definition that reuses its column name, grouped by column function", select(lower(ref("s", String.class)).as("s"), count()).from(E).groupBy(lower(S))),
            args("alias that reuses its column name inside grouped function", select(upper(ref("s", String.class)), count()).from(E)
                .groupBy(upper(lower(ref("s", String.class)).as("s")))),
            args("grouped expression renamed to its column", select(ref("y", String.class).as("s")).from(E)
                .groupBy(function("toString", String.class, ref("s", String.class)).as("y"))),
            args("two columns that swap names", select(ref("s", String.class).as("x"), ref("x", String.class).as("s")).from(E).groupBy(ref("s", String.class))),
            args("two names for one alias key", select(function("toString", String.class, N)).from(E).groupBy(S.as("n"), ref("n", Long.class).as("n"))),
            args("tuple that reuses its column name", select(tuple(ref("s", String.class)).as("s"), count()).from(E).groupBy(ref("s", String.class))),
            args("alias defined in WHERE, grouped", select(ref("m", Long.class), count()).from(E).where(greater(N.as("m"), 1L)).groupBy(ref("m", Long.class))),
            args("column behind alias defined in WHERE", select(N, count()).from(E).where(greater(N.as("m"), 1L)).groupBy(ref("m", Long.class))),
            args("alias defined in WHERE, aggregated", select(sum(ref("m", Long.class)), count()).from(E).where(greater(N.as("m"), 1L))),
            args("alias defined in PREWHERE, grouped", select(ref("m", Long.class), count()).from(E).prewhere(greater(N.as("m"), 1L)).groupBy(ref("m", Long.class))),
            args("aggregate alias defined in HAVING", select(S, ref("c", Long.class)).from(E).groupBy(S).having(greater(count().as("c"), 0L)).orderBy(desc(ref("c", Long.class)))),
            args("alias defined in ORDER BY, grouped", select(N, count()).from(E).groupBy(ref("m", Long.class)).orderBy(desc(N.as("m")))),
            args("alias defined in JOIN ON, grouped", select(ref("k", Long.class), count()).from(E).innerJoin(U)
                .on(function("abs", Long.class, ID.as("k")), UID).groupBy(ref("k", Long.class))),
            args("alias defined in window, grouped", select(count().over(window().partitionBy(lower(S.as("g"))))).from(E).groupBy(ref("g", String.class))),
            args("one alias object in several clauses", select(LOWER_AS_K, count()).from(E).where(function("notEmpty", Boolean.class, LOWER_AS_K)).groupBy(LOWER_AS_K)
                .having(function("notEmpty", Boolean.class, LOWER_AS_K)).orderBy(desc(LOWER_AS_K))),
            args("equal expression built twice under one alias", select(lower(S).as("k")).from(E).orderBy(desc(lower(S).as("k")))),
            args("two spellings of a column under one alias", select(N.as("m")).from(E).orderBy(desc(ref("n", Long.class).as("m")))),
            args("operator and function under one alias", select(divide(ID, N).as("q")).from(E).orderBy(desc(function("divide", Double.class, ID, N).as("q")))),
            args("function in other case under one alias", select(upper(S).as("k")).from(E).orderBy(desc(function("UPPER", String.class, S).as("k")))),
            args("function synonym under one alias", select(function("substring", String.class, S, literal(1, Integer.class)).as("k")).from(E)
                .orderBy(desc(function("substr", String.class, S, literal(1, Integer.class)).as("k")))),
            args("alias reusing its column name in two clauses", select(lower(ref("s", String.class)).as("s")).from(E).orderBy(desc(lower(ref("s", String.class)).as("s")))),
            args("alias defined inside array join", select(ref("t", Object.class), count()).from(E)
                .arrayJoin(function("arrayDistinct", List.class, E.arrayColumn("tags", String.class).as("t")).as("tag")).groupBy(ref("t", Object.class))),
            args("nested aliases that nothing reads", select(upper(S.as("x")), upper(lower(S).as("x"))).from(E).orderBy(desc(N.as("x")))),
            args("interval function rewritten by the server", select(function("plus", Object.class, now(), days(1)).as("x")).from(E)
                .orderBy(desc(function("addDays", Object.class, now(), literal(1, Integer.class)).as("x")))),
            args("aggregate rewritten by the server", select(function("countDistinct", Long.class, N).as("x")).from(E)
                .orderBy(desc(function("uniqExact", Long.class, N).as("x")))),
            args("equal parameters of different scale", select(quantile(0.5d).as("x")).from(E).orderBy(desc(quantile(new BigDecimal("0.50")).as("x")))),
            args("literals of different scale", select(literal(new BigDecimal("0.1"), BigDecimal.class).as("x")).from(E)
                .orderBy(desc(literal(new BigDecimal("0.10"), BigDecimal.class).as("x")))),
            args("constants folded to one value", select(function("toTypeName", String.class, N).as("x")).from(E).orderBy(desc(function("toTypeName", String.class, ID).as("x")))),
            args("array join alias beside other expression", select(N.as("tag")).from(E).arrayJoin(E.arrayColumn("tags", String.class).as("tag"))),
            args("position", select(S, count()).from(E).groupBy(literal(1, Integer.class))),
            args("position of function", select(count(), lower(S)).from(E).groupBy(literal(2L, Long.class))),
            args("position from the end", select(count(), S).from(E).groupBy(literal(-1, Integer.class))),
            args("aliased position", select(S, count()).from(E).groupBy(literal(1, Integer.class).as("x"))),
            args("position as parameter", select(S, count()).from(E).groupBy(param(1, Integer.class))),
            args("two positions", select(S, N, count()).from(E).groupBy(literal(1, Integer.class), literal(2, Integer.class))),
            args("HAVING on grouped position", select(S, count()).from(E).groupBy(literal(1, Integer.class)).having(S.eq("a"))),
            args("HAVING without GROUP BY", select(count()).from(E).groupBy().having(count().gt(literal(1L, Long.class)))),
            args("HAVING aggregates a literal selection", select(literal(1, Integer.class)).from(E).groupBy().having(count().gt(literal(1L, Long.class)))),
            args("HAVING filters plain rows", select(S).from(E).groupBy().having(S.eq("a"))),
            args("aggregate called through function()", select(function("uniqExact", Long.class, ID), round(count())).from(E)),
            args("avg and max called through function()", select(function("avg", Double.class, N), function("max", Long.class, N), round(sum(N))).from(E)),
            args("combinator called through function()", select(function("sumIf", Long.class, N, S.eq("a")), count()).from(E)),
            args("function() aggregate inside scalar function", select(S, round(function("avg", Double.class, N))).from(E).groupBy(S)),
            args("function() aggregate in grouped query", select(S, function("uniqExact", Long.class, ID)).from(E).groupBy(S)),
            args("function() aggregate in HAVING", select(S).from(E).groupBy(S).having(function("avg", Double.class, N).eq(literal(1.0d, Double.class)))),
            args("user-defined function", select(S, function("dsl_total", Long.class, N)).from(E).groupBy(S)),
            args("constant folded function", select(function("toTypeName", String.class, N), count()).from(E)),
            args("table name inside in()", select(S, function("in", Boolean.class, S, ref("ids", String.class)), count()).from(E).groupBy(S)),
            args("dictionary name", select(ID, function("dictGet", String.class, ref("d", String.class), literal("name", String.class), ID), count()).from(E).groupBy(ID)),
            args("window over aggregate state", select(S, sumMerge(sumState(N)).over(window())).from(E).groupBy(S)),
            args("scalar name marked as aggregate", select(aggregateFunction("round", Double.class, sum(N))).from(E)),
            args("user-defined name marked as aggregate", select(aggregateFunction("dsl_ratio", Double.class, sum(N), count())).from(E))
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
                select(S).from(E).groupBy(S).having(divide(sum(N), ID).gt(literal(1.0d, Double.class)))),
            args("joined name leaves other column ungrouped", "GROUP_BY_MISMATCH",
                select(N, count()).from(E).innerJoin(U).on(ID, UID).groupBy(ref("name", String.class))),
            args("name of first table, grouped by joined column", "GROUP_BY_MISMATCH",
                select(ref("id", Long.class), count()).from(E).innerJoin(U).on(ID, UID).groupBy(UID)),
            args("alias inside function leaves other column ungrouped", "GROUP_BY_MISMATCH",
                select(upper(S.as("u")), N, count()).from(E).groupBy(ref("u", String.class))),
            args("position of another selection", "GROUP_BY_MISMATCH", select(S, N, count()).from(E).groupBy(literal(1, Integer.class))),
            args("position of the aggregate", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(literal(2, Integer.class))),
            args("position out of range", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(literal(3, Integer.class))),
            args("position zero", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(literal(0, Integer.class))),
            args("position as text", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(literal("1", String.class))),
            args("alias defined in WHERE leaves other column ungrouped", "GROUP_BY_MISMATCH",
                select(S, count()).from(E).where(greater(N.as("m"), 1L)).groupBy(ref("m", Long.class))),
            args("alias defined in WHERE captures the grouping name", "GROUP_BY_MISMATCH",
                select(S, count()).from(E).where(greater(ID.as("s"), 1L)).groupBy(ref("s", String.class))),
            args("alias for two columns", "ALIAS_REDEFINED", select(N.as("m")).from(E).where(greater(ID.as("m"), 1L))),
            args("alias for two functions", "ALIAS_REDEFINED", select(lower(S).as("k")).from(E).orderBy(desc(upper(S).as("k")))),
            args("alias for two aggregates", "ALIAS_REDEFINED",
                select(aggregateFunction("max", Long.class, N).as("m")).from(E).groupBy(S).orderBy(desc(aggregateFunction("min", Long.class, N).as("m")))),
            args("alias for two columns in array join", "ALIAS_REDEFINED", select(N.as("t")).from(E)
                .arrayJoin(function("arrayDistinct", List.class, E.arrayColumn("tags", String.class).as("t")).as("tag"))),
            args("nested aliases read by a reference", "ALIAS_REDEFINED",
                select(upper(S.as("x")), ref("x", String.class)).from(E).orderBy(desc(lower(lower(S).as("x"))))),
            args("alias for two literals", "ALIAS_REDEFINED", select(concat(S, "x").as("k")).from(E).orderBy(desc(concat(S, "y").as("k")))),
            args("alias inside its own definition", "ALIAS_REDEFINED", select(upper(S.as("u")).as("u")).from(E)),
            args("alias for two columns in JOIN ON", "ALIAS_REDEFINED",
                select(N.as("k")).from(E).innerJoin(U).on(function("abs", Long.class, ID.as("k")), UID)),
            args("alias for two columns in window", "ALIAS_REDEFINED", select(N.as("k"), count().over(window().partitionBy(lower(S.as("k"))))).from(E)),
            args("alias for different parameters", "ALIAS_REDEFINED",
                select(aggregateFunction("quantile", List.of(0.5), Double.class, N).as("q")).from(E).groupBy(S)
                    .orderBy(desc(aggregateFunction("quantile", List.of(0.9), Double.class, N).as("q")))),
            args("name aliased to itself, grouped by other column", "GROUP_BY_MISMATCH", select(SELF, count()).from(E).groupBy(N)),
            args("column beside name aliased to itself", "GROUP_BY_MISMATCH", select(SELF, N, count()).from(E).groupBy(SELF)),
            args("function of alias, grouped by function of other column", "GROUP_BY_MISMATCH",
                select(upper(lower(S).as("k")), upper(ref("k", String.class)), count()).from(E).groupBy(round(N))),
            args("plain function beside key that reuses its column name", "GROUP_BY_MISMATCH",
                select(round(N), count()).from(E).groupBy(lower(ref("s", String.class)).as("s"))),
            args("position as text parameter", "GROUP_BY_MISMATCH", select(S, count()).from(E).groupBy(param("1", String.class))),
            args("different parameter values", "GROUP_BY_MISMATCH",
                select(function("concat", String.class, S, param("x", String.class)), count()).from(E).groupBy(function("concat", String.class, S, param("y", String.class)))),
            args("reference to numeric alias is not a position", "GROUP_BY_MISMATCH",
                select(literal(2, Integer.class).as("one"), S, count()).from(E).groupBy(ref("one", Integer.class))),
            args("grouping by different parentheses", "GROUP_BY_MISMATCH",
                select(concat(concat(S, "x"), "y"), count()).from(E).groupBy(function("concat", String.class, S, concat(literal("x", String.class), "y")))),
            args("HAVING aggregates a plain selection", "GROUP_BY_REQUIRED", select(S).from(E).groupBy().having(count().gt(literal(1L, Long.class)))),
            args("HAVING on plain column beside aggregate", "HAVING_EXPRESSION_NOT_GROUPED", select(count()).from(E).groupBy().having(S.eq("a"))),
            args("scalar function in upper case", "GROUP_BY_REQUIRED", select(function("LOWER", String.class, S), count()).from(E)),
            args("scalar function beside function() aggregate", "GROUP_BY_REQUIRED",
                select(lower(S), function("uniqExact", Long.class, ID), count()).from(E)),
            args("left side of in()", "GROUP_BY_MISMATCH",
                select(function("in", Boolean.class, N, ref("ids", Long.class)), count()).from(E).groupBy(S)),
            args("aggregate of aggregate", "NESTED_AGGREGATE", select(sum(count())).from(E)),
            args("merge of state", "NESTED_AGGREGATE", select(sumMerge(sumState(N))).from(E)),
            args("aggregate inside scalar inside aggregate", "NESTED_AGGREGATE", select(S, sum(plus(sum(N), literal(1L, Long.class)))).from(E).groupBy(S)),
            args("nested aggregate through function()", "NESTED_AGGREGATE", select(function("max", Long.class, function("sumIf", Long.class, N, S.eq("a")))).from(E)),
            args("nested aggregate in window argument", "NESTED_AGGREGATE", select(S, sum(sum(sum(N))).over(window())).from(E).groupBy(S)),
            args("nested aggregate in window order", "NESTED_AGGREGATE", select(S, count().over(window().orderBy(desc(sum(sum(N)))))).from(E).groupBy(S)),
            args("nested aggregate in HAVING", "NESTED_AGGREGATE", select(S).from(E).groupBy(S).having(sum(count()).gt(literal(1L, Long.class)))),
            args("nested aggregate in ORDER BY", "NESTED_AGGREGATE", select(S).from(E).groupBy(S).orderBy(desc(sum(count()))))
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
        assertThat(analyzer.validate(cycle).errors()).isEmpty();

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

    @Test
    void definesOnlyTheOutermostOfSeveralAliases() {
        Expression<String> twice = S.as("a").as("b");
        Query outer = select(upper(twice), count()).from(E).groupBy(ref("b", String.class)).build();
        Query inner = select(upper(twice), count()).from(E).groupBy(ref("a", String.class)).build();

        assertThat(analyzer.validate(outer).errors()).isEmpty();
        assertThat(analyzer.validate(inner).errors()).extracting(ValidationError::code).containsExactly("GROUP_BY_MISMATCH");
    }

    @Test
    void conflictDetailNamesTheAliasBothExpressionsAndTheirClauses() {
        Query query = select(N.as("m")).from(E).where(greater(ID.as("m"), 1L)).build();

        assertThat(analyzer.validate(query).errors()).singleElement().extracting(ValidationError::detail)
            .isEqualTo("Alias `m` names `e`.`n` in SELECT and `e`.`id` in WHERE.");
        Query wide = select(N.as("m")).from(E).where(greater(lower(literal("x".repeat(500), String.class)).as("m"), 1L)).build();
        assertThat(analyzer.validate(wide).errors()).singleElement().extracting(ValidationError::detail).asString()
            .contains("... in WHERE").hasSizeLessThan(300);
    }

    @Test
    void sameAliasInCteAndUnionBranchIsNoConflict() {
        Query cte = select(N.as("m")).from(E).build();
        Query query = select(ID.as("m")).with(with("c", cte)).from(E).unionAll(cte).build();

        assertThat(analyzer.validate(query).errors()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("aliasPairs")
    void reportsOnlyCertainAliasConflicts(String name, Expression<?> first, Expression<?> second, boolean conflict) {
        for (List<Expression<?>> pair : List.of(List.<Expression<?>>of(first, second), List.<Expression<?>>of(second, first))) {
            Query query = select(pair.get(0).as("m")).from(E).orderBy(desc(pair.get(1).as("m"))).build();

            assertThat(analyzer.validate(query).errors()).extracting(ValidationError::code)
                .isEqualTo(conflict ? List.of("ALIAS_REDEFINED") : List.of());
        }
    }

    static Stream<Arguments> aliasPairs() {
        Expression<Object> custom = custom("now()");
        return Stream.of(
            Arguments.of("equal columns", N, E.column("n", Long.class), false),
            Arguments.of("two spellings of a column", N, ref("n", Long.class), false),
            Arguments.of("different columns", N, ID, true),
            Arguments.of("column and function", S, lower(S), true),
            Arguments.of("column and literal", S, literal("s", String.class), true),
            Arguments.of("function in other case", lower(S), function("LOWER", String.class, S), false),
            Arguments.of("function synonym", function("substring", String.class, S, literal(1, Integer.class)),
                function("substr", String.class, S, literal(1, Integer.class)), false),
            Arguments.of("different functions", lower(S), upper(S), true),
            Arguments.of("different calls of a user-defined function", function("dsl_a", Long.class, N), function("dsl_a", Long.class, ID), false),
            Arguments.of("calls without columns", plus(literal(1, Integer.class), literal(2, Integer.class)), plus(literal(2, Integer.class), literal(1, Integer.class)), false),
            Arguments.of("condition with a constant", ID.gt(N).or(literal(true, Boolean.class)), N.eq(1L).or(literal(true, Boolean.class)), false),
            Arguments.of("column and possible subcolumn function", function("length", Long.class, S), N, false),
            Arguments.of("user-defined functions", function("dsl_a", Long.class, N), function("dsl_b", Long.class, N), false),
            Arguments.of("different argument counts", concat(S, "x"), function("concat", String.class, S), true),
            Arguments.of("different text", concat(S, "x"), concat(S, "y"), true),
            Arguments.of("equal numbers", plus(N, literal(1, Integer.class)), plus(N, literal(1.0d, Double.class)), false),
            Arguments.of("literal and equal parameter", plus(N, literal(1, Integer.class)), plus(N, param(1L, Long.class)), false),
            Arguments.of("different numbers", plus(N, literal(1, Integer.class)), plus(N, literal(2, Integer.class)), true),
            Arguments.of("text and number", literal("1", String.class), literal(1, Integer.class), false),
            Arguments.of("operator and its function", divide(ID, N), function("divide", Double.class, ID, N), false),
            Arguments.of("different operators", ID.gt(N), ID.lt(N), true),
            Arguments.of("arithmetic and comparison", divide(ID, N), ID.gt(N), true),
            Arguments.of("different conditions", ID.gt(N).and(N.eq(1L)), ID.gt(N).or(N.eq(1L)), true),
            Arguments.of("different aggregates", sum(N), function("max", Long.class, N), false),
            Arguments.of("aggregate and scalar function", sum(N), lower(S), true),
            Arguments.of("different aggregate arguments", sum(N), sum(ID), true),
            Arguments.of("aggregate and window", sum(N), sum(N).over(window()), true),
            Arguments.of("different windows", sum(N).over(window()), sum(N).over(window().partitionBy(S)), true),
            Arguments.of("window and function", sum(N).over(window()), lower(S), true),
            Arguments.of("different parameters", aggregateFunction("quantile", List.of(0.5), Double.class, N),
                aggregateFunction("quantile", List.of(0.9), Double.class, N), true),
            Arguments.of("custom expression", custom, N, false),
            Arguments.of("custom expressions", custom, lower(S), false)
        );
    }

    @Test
    void leavesAliasThatReadsAnotherAliasToTheServer() {
        Query query = select(N.as("k"), ref("k", Long.class).as("m")).from(E).orderBy(desc(N.as("m"))).build();

        assertThat(analyzer.validate(query).errors()).isEmpty();
    }

    @Test
    void comparesLargeAliasDefinitionsInReasonableTime() {
        Expression<?>[] arguments = new Expression<?>[100_000];
        Arrays.fill(arguments, literal(1L, Long.class));
        Expression<Long> left = function("f", Long.class, arguments);
        Expression<Long> right = function("f", Long.class, arguments);
        for (int i = 0; i < 900; i++) {
            left = function("f", Long.class, left);
            right = function("f", Long.class, right, literal(1L, Long.class));
        }
        Query query = select(left.as("m")).from(E).orderBy(desc(right.as("m"))).build();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> analyzer.validate(query));
    }

    @Test
    void terminatesOnTupleKeysThatReferToThemselves() {
        Query self = select(tuple(ref("s", String.class)).as("s"), count()).from(E).groupBy(ref("s", String.class)).build();
        Query mutual = select(tuple(ref("b", String.class)).as("a"), tuple(ref("a", String.class)).as("b")).from(E).groupBy(ref("a", String.class)).build();
        Expression<?>[] chain = new Expression<?>[10_000];
        Arrays.setAll(chain, i -> tuple(ref("x" + (i + 1), Object.class)).as("x" + i));

        assertThat(analyzer.validate(self).errors()).isEmpty();
        assertThat(analyzer.validate(mutual)).isNotNull();
        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
            analyzer.validate(select(chain).from(E).groupBy(ref("x0", Object.class)).build()));
    }

    @Test
    void leavesTuplesNestedTooWidelyToTheServer() {
        Expression<?> key = N;
        for (int i = 0; i < 16; i++) {
            key = plus(key, key);
        }
        for (int i = 0; i < 300; i++) {
            key = tuple(key);
        }
        Query query = select(S, count()).from(E).groupBy(key).build();

        assertTimeoutPreemptively(Duration.ofSeconds(8), () -> assertThat(analyzer.validate(query).errors()).isEmpty());
    }

    @Test
    void toleratesEndlessCombinatorNames() {
        Query query = select(function("sum" + "If".repeat(20_000), Long.class, N)).from(E).build();

        assertThat(analyzer.validate(query).errors()).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "now()")
    void describesCustomExpressionWithoutFailing(String sql) {
        Expression<Object> custom = custom(sql);

        assertThat(analyzer.validate(select(custom.as("x"), count()).from(E).groupBy(custom).build()).errors()).isEmpty();
    }

    @Test
    void expandsRepeatedTupleElementsOnce() {
        Expression<?>[] doubling = new Expression<?>[60];
        Arrays.setAll(doubling, i -> tuple(ref("x" + (i + 1), Object.class), ref("x" + (i + 1), Object.class)).as("x" + i));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
            analyzer.validate(select(doubling).from(E).groupBy(ref("x0", Object.class)).build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x -- it`s", "`abc", "`a`.`b", "x AS `y", "'open", "'open\\", "f(", ")", "`"})
    void toleratesAnySqlFromCustomExpressions(String sql) {
        Expression<Object> custom = custom(sql);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
            assertThat(analyzer.validate(select(custom, count()).from(E).groupBy(custom).build()).errors()).isEmpty());
    }

    @Test
    void nestedAggregateDetailNamesItsClause() {
        Query query = select(S).from(E).groupBy(S).orderBy(desc(sum(count()))).build();

        assertThat(analyzer.validate(query).errors()).singleElement().extracting(ValidationError::detail).asString()
            .startsWith("ORDER BY contains an aggregate");
    }

    @Test
    void comparesEqualSqlWithAndWithoutAliasParentheses() {
        assertThat(canonicalize("upper((`s` AS `u`))")).isEqualTo(canonicalize("upper(`s`)"));
        assertThat(canonicalize("((`a` AS `x`) / `b`)")).isEqualTo("(<`a`> / <`b`>)");
        assertThat(canonicalize("quantile(0.5)(`s` AS `u`)")).isEqualTo("quantile(0.5)(<`s`>)");
        assertThat(canonicalize("f(' AS `u` (\\'`x`', `t`.`c`)")).isEqualTo("f(' AS `u` (\\'`x`', <`t`.`c`>)");
        assertThat(canonicalize("(`a` / `b` AS `x`)")).isEqualTo("(<`a`> / <`b`>)");
        assertThat(canonicalize("([1, ?] AS `x`) = ?")).isEqualTo("[1, 1] = ?");
        assertThat(canonicalize("(`a` AS `x`) `b`)")).isEqualTo("<`a`> <`b`>)");
    }

    @Test
    void acceptsDatabaseNameOnTableDeclaredWithoutIt() {
        Query query = select(ref("default.e.s", String.class), count()).from(E).groupBy(S).build();

        assertThat(analyzer.validate(query).errors()).isEmpty();
    }

    @Test
    void comparesParameterThatHasNoLiteralForm() {
        Instant value = Instant.EPOCH;
        Expression<Long> key = function("f", Long.class, param(value, Instant.class));

        assertThat(analyzer.validate(select(key, count()).from(E).groupBy(key).build()).errors()).isEmpty();
    }

    static Stream<Arguments> equalContainers() {
        return Stream.of(
            Arguments.of(new Long[] {1L, 2L}, new Long[] {1L, 2L}, true),
            Arguments.of(new long[] {1L, 2L}, new long[] {1L, 2L}, true),
            Arguments.of(new String[] {"a", "b"}, new String[] {"a", "b"}, true),
            Arguments.of(new Long[][] {{1L}, {2L}}, new Long[][] {{1L}, {2L}}, true),
            Arguments.of(List.of(1L, 2L), List.of(1L, 2L), true),
            Arguments.of(List.of(1L, 2L), new Long[] {1L, 2L}, true),
            Arguments.of(new long[] {1L, 2L}, new Long[] {1L, 2L}, true),
            Arguments.of(List.of(Instant.EPOCH), new Instant[] {Instant.EPOCH}, true),
            Arguments.of(new Long[] {1L, 2L}, new Long[] {1L, 3L}, false),
            Arguments.of(new String[] {"1"}, new Long[] {1L}, false)
        );
    }

    @ParameterizedTest
    @MethodSource("equalContainers")
    void comparesContainerParametersByContent(Object selected, Object grouped, boolean equal) {
        Query query = select(function("has", Boolean.class, param(selected, Object.class), N), count()).from(E)
            .groupBy(function("has", Boolean.class, param(grouped, Object.class), N)).build();

        assertThat(analyzer.validate(query).errors()).extracting(ValidationError::code)
            .isEqualTo(equal ? List.of() : List.of("GROUP_BY_MISMATCH"));
    }

    @Test
    void resolvesLongAliasChainsOnce() {
        int length = 40_000;
        Expression<?>[] selections = new Expression<?>[2 * length];
        for (int i = 0; i < length; i++) {
            selections[i] = ref("a" + (i + 1), Long.class).as("a" + i);
            selections[length + i] = lower(ref("a0", String.class));
        }
        Query query = select(selections).from(E).groupBy(lower(S)).build();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
            assertThat(analyzer.validate(query).errors()).extracting(ValidationError::code).containsExactly("GROUP_BY_MISMATCH"));
    }

    private static String canonicalize(String sql) {
        return SqlCanonicalizer.canonicalize(sql, name -> "<" + name + ">", List.of("1").iterator());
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

    private static Expression<Object> custom(String sql) {
        return new Expression<>() {
            @Override
            public Class<Object> type() {
                return Object.class;
            }

            @Override
            public String render(RenderContext context) {
                return sql;
            }
        };
    }

    private static Expression<Object> now() {
        return function("now", Object.class);
    }

    private static Expression<Object> days(int count) {
        return function("toIntervalDay", Object.class, literal(count, Integer.class));
    }

    private static Expression<Double> quantile(Number level) {
        return aggregateFunction("quantile", List.of(level), Double.class, N);
    }

    private static Expression<Boolean> greater(Expression<?> left, long right) {
        return function("greater", Boolean.class, left, literal(right, Long.class));
    }

    private static Expression<Object> tuple(Expression<?>... elements) {
        return function("tuple", Object.class, elements);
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

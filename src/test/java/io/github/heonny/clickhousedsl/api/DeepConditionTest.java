package io.github.heonny.clickhousedsl.api;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.allOf;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.analyze;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.anyOf;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.countIfMerge;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.countMerge;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidated;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.rowNumber;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sum;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sumMerge;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.sumState;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.uniqMerge;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.window;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.model.AggregateState;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Expressions;
import io.github.heonny.clickhousedsl.model.LogicalExpression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.validate.QueryValidationException;
import io.github.heonny.clickhousedsl.validate.ValidationError;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class DeepConditionTest {

    private static final int MANY = 100_000;
    private static final int MAX_DEPTH = 1_000;
    private static final Table EVENTS = Table.of("events");
    private static final Column<Long> ID = EVENTS.column("id", Long.class);

    @Test
    void rendersHundredThousandConditions() {
        for (String operator : List.of("OR", "AND")) {
            Expression<Boolean>[] conditions = conditions(MANY);
            RenderedQuery rendered = renderValidatedQuery(
                where(operator.equals("OR") ? anyOf(conditions) : allOf(conditions))
            );

            assertThat(rendered.parameters()).hasSize(MANY).startsWith(0L, 1L, 2L).endsWith(MANY - 1L);
            assertThat(rendered.sql())
                .startsWith("SELECT `events`.`id` FROM `events` WHERE (`events`.`id` = ? " + operator + " `events`.`id` = ? ")
                .endsWith(" " + operator + " `events`.`id` = ?)");
        }
    }

    @Test
    void validatesHundredThousandHavingConditions() {
        Query query = select(ID, count()).from(EVENTS).groupBy(ID).having(anyOf(conditions(MANY))).build();

        assertThat(analyze(query).valid()).isTrue();
    }

    @Test
    void rendersFewConditionsAsOneFlatGroup() {
        assertThat(renderValidated(where(allOf(ID.eq(1L), null, ID.eq(2L), ID.eq(3L)))))
            .endsWith("WHERE (`events`.`id` = ? AND `events`.`id` = ? AND `events`.`id` = ?)");
        assertThat(renderValidated(where(allOf(ID.eq(1L), anyOf(ID.eq(2L), ID.eq(3L)), ID.eq(4L)))))
            .endsWith("WHERE (`events`.`id` = ? AND (`events`.`id` = ? OR `events`.`id` = ?) AND `events`.`id` = ?)");
    }

    @Test
    void leftAndRightKeepTheLeftFoldedView() {
        Expression<Boolean> first = ID.eq(1L);
        Expression<Boolean> second = ID.eq(2L);
        Expression<Boolean> third = ID.eq(3L);
        LogicalExpression combined = (LogicalExpression) allOf(first, second, third);

        assertThat(combined.right()).isSameAs(third);
        LogicalExpression left = (LogicalExpression) combined.left();
        assertThat(left.left()).isSameAs(first);
        assertThat(left.right()).isSameAs(second);
    }

    @Test
    void flatGroupRequiresAtLeastTwoOperands() {
        assertThatThrownBy(() -> Expressions.and(List.of(ID.eq(1L))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("At least two operands are required");
    }

    @Test
    void combinedConditionsDoNotFollowLaterArrayChanges() {
        Expression<Boolean>[] conditions = conditions(3);
        Query query = where(anyOf(conditions));
        conditions[0] = null;

        assertThat(renderValidatedQuery(query).parameters()).containsExactly(0L, 1L, 2L);
    }

    @Test
    void findsOffendingOperandAnywhereInFlatGroup() {
        Column<Long> other = EVENTS.column("other", Long.class);
        for (int position = 0; position < 3; position++) {
            Expression<Boolean>[] aggregate = conditions(3);
            aggregate[position] = count().gt(1L);
            Expression<Boolean>[] windowed = conditions(3);
            windowed[position] = rowNumber(window().partitionBy(ID)).gt(1L);
            Expression<Boolean>[] ungrouped = conditions(3);
            ungrouped[position] = other.gt(1L);

            assertThat(codes(where(anyOf(aggregate)))).containsExactly("AGGREGATE_NOT_ALLOWED_IN_WHERE");
            assertThat(codes(where(allOf(windowed)))).containsExactly("WINDOW_FUNCTION_NOT_ALLOWED_IN_WHERE");
            assertThat(codes(select(ID).from(EVENTS).groupBy(ID).having(anyOf(ungrouped)).build()))
                .containsExactly("HAVING_EXPRESSION_NOT_GROUPED");
        }
    }

    @Test
    void rejectsHandBuiltChainsWithoutStackOverflow() {
        for (Expression<Boolean> chain : List.of(leftChain(MANY), rightChain(MANY))) {
            assertThatThrownBy(() -> renderValidated(where(chain)))
                .isInstanceOf(QueryValidationException.class)
                .hasMessageContaining("EXPRESSION_TOO_DEEP")
                .hasMessageContaining("WHERE");
        }
    }

    @Test
    void acceptsDepthAtLimitAndRejectsOneMore() {
        // The innermost comparison contributes two levels: the comparison and its operands.
        assertThat(analyze(where(leftChain(MAX_DEPTH - 1))).valid()).isTrue();
        assertThat(codes(where(leftChain(MAX_DEPTH)))).containsExactly("EXPRESSION_TOO_DEEP");
    }

    @Test
    void rendersDepthAtLimitOnOneMegabyteStack() throws InterruptedException {
        Expression<Long> windowed = ID;
        Expression<Long> partitioned = ID;
        for (int i = 1; i < MAX_DEPTH; i++) {
            windowed = sum(windowed).over(window());
            partitioned = rowNumber(window().partitionBy(partitioned));
        }
        for (Query query : List.of(
            where(leftChain(MAX_DEPTH - 1)),
            select(windowed).from(EVENTS).build(),
            select(partitioned).from(EVENTS).build()
        )) {
            Throwable[] failure = new Throwable[1];
            Thread thread = new Thread(null, () -> renderValidated(query), "one-megabyte-stack", 1024 * 1024);
            thread.setUncaughtExceptionHandler((ignored, error) -> failure[0] = error);
            thread.start();
            thread.join();

            assertThat(failure[0]).isNull();
        }
    }

    @ParameterizedTest
    @MethodSource("queriesWithDeepExpression")
    void rejectsDeepExpressionInEveryClause(String clause, Query query) {
        List<ValidationError> errors = analyze(query).errors();

        assertThat(errors).extracting(ValidationError::code).containsExactly("EXPRESSION_TOO_DEEP");
        assertThat(errors.get(0).detail()).contains(clause);
    }

    static Stream<Arguments> queriesWithDeepExpression() {
        Expression<Boolean> condition = leftChain(MANY);
        Expression<Long> number = deepFunction();
        Expression<AggregateState<Long>> state = sumState(number);
        Expression<Double> quotient = divide(ID, ID);
        Expression<Long> aliased = ID;
        for (int i = 0; i < MANY; i++) {
            quotient = divide(quotient, ID);
            aliased = aliased.as("a");
        }
        return Stream.of(
            args("SELECT", select(number).from(EVENTS).build()),
            args("SELECT", select(quotient).from(EVENTS).build()),
            args("SELECT", select(aliased).from(EVENTS).build()),
            args("SELECT", select(sum(number)).from(EVENTS).build()),
            args("SELECT", select(sumState(number)).from(EVENTS).build()),
            args("SELECT", select(sumMerge(sumState(number))).from(EVENTS).build()),
            args("SELECT", select(sumMerge(state, Long.class)).from(EVENTS).build()),
            args("SELECT", select(countMerge(state)).from(EVENTS).build()),
            args("SELECT", select(countIfMerge(state)).from(EVENTS).build()),
            args("SELECT", select(uniqMerge(state)).from(EVENTS).build()),
            args("SELECT", select(sum(number).over(window())).from(EVENTS).build()),
            args("SELECT", select(rowNumber(window().partitionBy(number))).from(EVENTS).build()),
            args("SELECT", select(rowNumber(window().orderBy(new Sort(number, SortDirection.DESC)))).from(EVENTS).build()),
            args("JOIN", select(ID).from(EVENTS).innerJoin(Table.of("t")).on(ID, number).build()),
            args("ARRAY JOIN", select(ID).from(EVENTS).arrayJoin(number).build()),
            args("PREWHERE", select(ID).from(EVENTS).prewhere(condition).build()),
            args("GROUP BY", select(ID).from(EVENTS).groupBy(ID, number).build()),
            args("HAVING", select(ID).from(EVENTS).groupBy(ID).having(condition).build()),
            args("ORDER BY", select(ID).from(EVENTS).orderBy(new Sort(number, SortDirection.DESC)).build()),
            args("UNION branch 1: SELECT", select(ID).from(EVENTS).unionAll(select(aliased).from(EVENTS).build()).build())
        );
    }

    private static Arguments args(String clause, Query query) {
        return Arguments.of(clause, query);
    }

    private static Expression<Long> deepFunction() {
        Expression<Long> expression = ID;
        for (int i = 0; i < MANY; i++) {
            expression = function("identity", Long.class, expression);
        }
        return expression;
    }

    private static Expression<Boolean> leftChain(int conditions) {
        LogicalExpression chain = ID.eq(0L).and(ID.eq(1L));
        for (int i = 2; i < conditions; i++) {
            chain = chain.and(ID.eq((long) i));
        }
        return chain;
    }

    private static Expression<Boolean> rightChain(int conditions) {
        Expression<Boolean> chain = ID.eq(0L);
        for (int i = 1; i < conditions; i++) {
            chain = ID.eq((long) i).or(chain);
        }
        return chain;
    }

    @SuppressWarnings("unchecked")
    private static Expression<Boolean>[] conditions(int count) {
        return IntStream.range(0, count).mapToObj(i -> ID.eq((long) i)).toArray(Expression[]::new);
    }

    private static Query where(Expression<Boolean> condition) {
        return select(ID).from(EVENTS).where(condition).build();
    }

    private static List<String> codes(Query query) {
        return analyze(query).errors().stream().map(ValidationError::code).toList();
    }
}

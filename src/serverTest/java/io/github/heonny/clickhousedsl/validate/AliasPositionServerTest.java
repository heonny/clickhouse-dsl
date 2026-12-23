package io.github.heonny.clickhousedsl.validate;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.allOf;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.ref;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.window;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.AliasedExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Join;
import io.github.heonny.clickhousedsl.model.JoinType;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Checks for every pair of places that define and read an alias that validation rejects nothing the
 * server accepts. {@code AliasServerTest} covers what the accepted queries return.
 */
@ServerTest
class AliasPositionServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Long> V = T.column("v", Long.class);

    private static final List<Expression<Long>> ALIASES = List.of(
        V.as("n"),
        V.as("v"),
        ref("v", Long.class).as("n"),
        ref("v", Long.class).as("v"),
        ref("t.v", Long.class).as("v"),
        negate(V).as("n"),
        negate(V).as("v"),
        negate(ref("v", Long.class)).as("v")
    );

    /** A place that can hold an expression. */
    enum Place {
        SELECT_ITEM, SELECT_ARGUMENT, SELECT_OPERAND, SELECT_AGGREGATE, WHERE, PREWHERE, JOIN_ON, ARRAY_JOIN_ARGUMENT,
        GROUP_BY, GROUP_BY_ARGUMENT, HAVING, ORDER_BY, WINDOW_PARTITION, WINDOW_ORDER
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void validationAcceptsEveryCellTheServerAccepts(Place first, TestDatabase db) {
        db.table("t", "id Int64, v Int64").insert("(1, 10)", "(2, 20)");
        db.table("o", "k Int64").insert("(10)", "(-10)");
        SemanticAnalyzer analyzer = new SemanticAnalyzer();
        List<String> wronglyRejected = new ArrayList<>();
        int accepted = 0;
        for (Place second : Place.values()) {
            for (Expression<Long> alias : ALIASES) {
                String name = ((AliasedExpression<Long>) alias).alias().value();
                for (Expression<Long> use : List.of(alias, ref(name, Long.class), V, ref("v", Long.class))) {
                    for (boolean aggregated : new boolean[] {false, true}) {
                        Query query = new Cell(aggregated).add(first, alias).add(second, use).build();
                        ValidationResult result = analyzer.validate(query);
                        if (result.valid()) {
                            accepted++;
                        } else if (serverAccepts(db, query)) {
                            wronglyRejected.add(result.errors().get(0).code() + ": " + new ClickHouseRenderer().render(query).sql());
                        }
                    }
                }
            }
        }

        assertThat(wronglyRejected).isEmpty();
        assertThat(accepted).isPositive();
    }

    private static boolean serverAccepts(TestDatabase db, Query query) {
        RenderedQuery rendered = new ClickHouseRenderer().render(query);
        try {
            db.fetch(rendered);
            return true;
        } catch (QueryExecutionException rejected) {
            return false;
        }
    }

    private static Expression<Long> negate(Expression<Long> value) {
        return function("negate", Long.class, value);
    }

    /** Collects uses by clause, because both places can be in the same clause. */
    private static final class Cell {
        private final List<Expression<?>> selections = new ArrayList<>();
        private final List<Join> joins = new ArrayList<>();
        private final List<Expression<?>> arrayJoins = new ArrayList<>();
        private final List<Expression<Boolean>> prewhere = new ArrayList<>();
        private final List<Expression<Boolean>> where = new ArrayList<>();
        private final List<Expression<?>> groupBy = new ArrayList<>();
        private final List<Expression<Boolean>> having = new ArrayList<>();
        private final List<Sort> orderBy = new ArrayList<>();

        private Cell(boolean aggregated) {
            selections.add(aggregated ? count() : literal(0L, Long.class));
        }

        private Cell add(Place place, Expression<Long> use) {
            switch (place) {
                case SELECT_ITEM -> selections.add(use);
                case SELECT_ARGUMENT -> selections.add(negate(use));
                case SELECT_OPERAND -> selections.add(divide(use, literal(4L, Long.class)));
                case SELECT_AGGREGATE -> selections.add(function("max", Long.class, use));
                case WHERE -> where.add(isLarge(use));
                case PREWHERE -> prewhere.add(isLarge(use));
                case JOIN_ON -> {
                    Table joined = Table.of("o").as("o" + joins.size());
                    joins.add(new Join(JoinType.INNER, joined, negate(use), joined.column("k", Long.class)));
                }
                case ARRAY_JOIN_ARGUMENT -> arrayJoins.add(function("array", List.class, use).as("y" + arrayJoins.size()));
                case GROUP_BY -> groupBy.add(use);
                case GROUP_BY_ARGUMENT -> groupBy.add(negate(use));
                case HAVING -> having.add(isLarge(use));
                case ORDER_BY -> orderBy.add(new Sort(use, SortDirection.ASC));
                case WINDOW_PARTITION -> selections.add(count().over(window().partitionBy(use)));
                case WINDOW_ORDER -> selections.add(count().over(window().orderBy(new Sort(use, SortDirection.ASC))));
            }
            return this;
        }

        private Query build() {
            return new Query(
                selections, List.of(), T, joins, arrayJoins, null, combined(prewhere), combined(where), groupBy, combined(having), orderBy,
                null, List.of(), List.of()
            );
        }

        private static Expression<Boolean> isLarge(Expression<Long> use) {
            return function("greater", Boolean.class, use, literal(5L, Long.class));
        }

        @SuppressWarnings("unchecked")
        private static Expression<Boolean> combined(List<Expression<Boolean>> conditions) {
            return allOf(conditions.toArray(new Expression[0]));
        }
    }
}

package io.github.heonny.clickhousedsl.servertest.support;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;

import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Evaluates many expressions over one table and reports the type and the value of each. */
public final class SemanticsProbe {

    private static final Pattern ERROR_CODE = Pattern.compile("Code: (\\d+)");

    private SemanticsProbe() {
    }

    /** The result of one expression: a server error, or its type and one value per row. */
    public record Outcome(String type, List<String> values) {

        public boolean failed() {
            return type.startsWith("Code ");
        }
    }

    /** An operand written exactly as given, which reproduces what an earlier release sent. */
    public static <T> Expression<T> sql(String text, Class<T> type) {
        return new Expression<>() {
            @Override
            public Class<T> type() {
                return type;
            }

            @Override
            public String render(RenderContext context) {
                return text;
            }
        };
    }

    /** Returns one outcome per expression. The rows follow the {@code id} column. */
    public static List<Outcome> evaluate(TestDatabase db, Table table, List<Expression<?>> expressions) {
        try {
            return query(db, table, expressions);
        } catch (QueryExecutionException exception) {
            if (expressions.size() == 1) {
                Matcher code = ERROR_CODE.matcher(String.valueOf(exception.getCause().getMessage()));
                return List.of(new Outcome(code.find() ? "Code " + code.group(1) : "Code unknown: " + exception.getCause(), List.of()));
            }
            // One failing expression fails the whole query, so the halves find it.
            int middle = expressions.size() / 2;
            List<Outcome> outcomes = new ArrayList<>(evaluate(db, table, expressions.subList(0, middle)));
            outcomes.addAll(evaluate(db, table, expressions.subList(middle, expressions.size())));
            return outcomes;
        }
    }

    private static List<Outcome> query(TestDatabase db, Table table, List<Expression<?>> expressions) {
        List<Expression<?>> columns = new ArrayList<>();
        for (Expression<?> expression : expressions) {
            columns.add(function("toTypeName", String.class, expression));
            columns.add(function("toString", String.class, expression));
        }
        columns.add(literal(1, Integer.class));
        List<List<Object>> rows = db.fetch(new ClickHouseRenderer().render(
            select(columns.toArray(Expression[]::new)).from(table).orderBy(table.column("id", Integer.class).asc()).build(), RenderOptions.compact()));
        List<Outcome> outcomes = new ArrayList<>();
        for (int index = 0; index < expressions.size(); index++) {
            int column = index * 2;
            List<String> values = rows.stream().map(row -> String.valueOf(row.get(column + 1))).toList();
            outcomes.add(new Outcome(String.valueOf(rows.get(0).get(column)), values));
        }
        return outcomes;
    }
}

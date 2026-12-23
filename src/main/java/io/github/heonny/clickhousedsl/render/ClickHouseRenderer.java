package io.github.heonny.clickhousedsl.render;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Join;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.SetOperation;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.WithClause;
import java.util.Iterator;
import java.util.Objects;

/**
 * Renders immutable query objects into ClickHouse SQL plus positional parameters.
 *
 * <p>The renderer walks the query in SQL clause order and delegates expression rendering to each
 * node. Placeholder values are accumulated in {@link RenderContext} so SQL text and parameter order
 * stay aligned.
 */
public final class ClickHouseRenderer {

    /**
     * Renders a query into a SQL string and ordered parameter list.
     *
     * @param query query to render
     * @return rendered SQL plus bound parameters
     */
    public RenderedQuery render(Query query) {
        return render(query, RenderOptions.compact());
    }

    /**
     * Renders a query into a SQL string and ordered parameter list using explicit render options.
     *
     * @param query query to render
     * @param options render options
     * @return rendered SQL plus bound parameters
     */
    public RenderedQuery render(Query query, RenderOptions options) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(options, "options");
        RenderContext context = new RenderContext();
        StringBuilder sql = new StringBuilder();
        if (options.prettyPrint()) {
            renderQueryPretty(sql, query, context, "\n");
        } else {
            renderQueryCompact(sql, query, context);
        }
        return new RenderedQuery(sql.toString(), context.parameters());
    }

    /**
     * Validates a query before rendering it.
     *
     * <p>This is the safest render entry point for integration boundaries where invalid queries
     * should fail immediately instead of leaking deeper into the calling application.
     *
     * @param query query to validate and render
     * @return rendered SQL plus bound parameters
     */
    public RenderedQuery renderValidated(Query query) {
        return renderValidated(query, RenderOptions.compact());
    }

    /**
     * Validates a query before rendering it with explicit render options.
     *
     * @param query query to validate and render
     * @param options render options
     * @return rendered SQL plus bound parameters
     */
    public RenderedQuery renderValidated(Query query, RenderOptions options) {
        ClickHouseDsl.validateOrThrow(query);
        return render(query, options);
    }

    private void renderQueryCompact(StringBuilder sql, Query query, RenderContext context) {
        if (!query.withClauses().isEmpty()) {
            sql.append("WITH ");
            Iterator<WithClause> iterator = query.withClauses().iterator();
            while (iterator.hasNext()) {
                WithClause withClause = iterator.next();
                sql.append(withClause.alias().sql()).append(" AS (");
                renderQueryCompact(sql, withClause.query(), context);
                sql.append(")");
                if (iterator.hasNext()) {
                    sql.append(", ");
                }
            }
            sql.append(' ');
        }

        // The primary query body is rendered before any UNION / UNION ALL branches.
        renderQueryBodyCompact(sql, query, context);
        for (SetOperation setOperation : query.setOperations()) {
            sql.append(' ').append(setOperation.type().sql()).append(' ');
            Query branch = requireNoSettings(setOperation.query());
            if (!branch.setOperations().isEmpty()) {
                sql.append(openingParenthesis(query, setOperation));
                renderQueryCompact(sql, branch, context);
                sql.append(')');
            } else {
                renderQueryCompact(sql, branch, context);
            }
        }
        // Trailing SETTINGS cover the whole UNION chain. After the first SELECT they would cover only it.
        if (!query.settings().isEmpty()) {
            sql.append(" SETTINGS ");
            Iterator<Setting> iterator = query.settings().iterator();
            while (iterator.hasNext()) {
                Setting setting = iterator.next();
                // Settings are rendered as placeholders too so operational values follow the same
                // binding path as regular query parameters.
                sql.append(setting.name().sql()).append(" = ").append(context.addParameter(setting.value()));
                if (iterator.hasNext()) {
                    sql.append(", ");
                }
            }
        }
    }

    /**
     * Rejects a UNION branch that declares SETTINGS.
     *
     * <p>In parentheses the SETTINGS would cover only that branch, and without them the last branch
     * would set them for the whole chain. Neither choice is visible to the caller.
     */
    private static Query requireNoSettings(Query branch) {
        if (!branch.settings().isEmpty()) {
            throw new IllegalArgumentException(
                "A UNION branch must not declare SETTINGS. Declare them on the outer query, where they cover every branch.");
        }
        return branch;
    }

    /**
     * Opens a UNION branch that has its own UNION.
     *
     * <p>ClickHouse reads a flat UNION chain from left to right, so the nested chain needs parentheses
     * to keep its grouping. ORDER BY, LIMIT, and the WITH of a later branch stay within their branch
     * without them.
     *
     * <p>Inside a CTE, ClickHouse rejects SETTINGS that directly follow a
     * parenthesized branch, so the last branch before SETTINGS becomes a subquery in FROM.
     */
    private static String openingParenthesis(Query query, SetOperation branch) {
        boolean precedesSettings = !query.settings().isEmpty()
            && branch == query.setOperations().get(query.setOperations().size() - 1);
        return precedesSettings ? "SELECT * FROM (" : "(";
    }

    private static String renderFrom(Query query, RenderContext context) {
        String from = query.from().renderFromClause();
        // SAMPLE belongs to the FROM table, so ClickHouse accepts it only before JOIN and ARRAY JOIN.
        return query.sampleRatio() == null ? from : from + " SAMPLE " + context.addParameter(query.sampleRatio());
    }

    // A comparison node keeps the grouping of Boolean keys that are comparisons themselves.
    @SuppressWarnings("unchecked")
    private static String renderJoinCondition(Join join, RenderContext context) {
        Expression<Object> leftKey = (Expression<Object>) join.leftKey();
        return leftKey.eq((Expression<Object>) join.rightKey()).render(context);
    }

    private void renderQueryBodyCompact(StringBuilder sql, Query query, RenderContext context) {
        sql.append("SELECT ");
        appendExpressions(sql, query.selections(), context);
        sql.append(" FROM ").append(renderFrom(query, context));
        for (Join join : query.joins()) {
            sql.append(' ')
                .append(join.type().sql())
                .append(' ')
                .append(join.table().renderFromClause())
                .append(" ON ")
                .append(renderJoinCondition(join, context));
        }

        if (!query.arrayJoins().isEmpty()) {
            sql.append(" ARRAY JOIN ");
            appendExpressions(sql, query.arrayJoins(), context);
        }
        if (query.prewhere() != null) {
            sql.append(" PREWHERE ").append(query.prewhere().render(context));
        }
        if (query.where() != null) {
            sql.append(" WHERE ").append(query.where().render(context));
        }
        if (!query.groupBy().isEmpty()) {
            sql.append(" GROUP BY ");
            appendExpressions(sql, query.groupBy(), context);
        }
        if (query.having() != null) {
            sql.append(" HAVING ").append(query.having().render(context));
        }
        if (!query.orderBy().isEmpty()) {
            sql.append(" ORDER BY ");
            Iterator<Sort> iterator = query.orderBy().iterator();
            while (iterator.hasNext()) {
                Sort sort = iterator.next();
                sql.append(sort.expression().render(context)).append(' ').append(sort.direction().name());
                if (iterator.hasNext()) {
                    sql.append(", ");
                }
            }
        }
        if (query.limit() != null) {
            sql.append(" LIMIT ").append(context.addParameter(query.limit()));
        }
    }

    /**
     * Renders a query across multiple lines.
     *
     * @param lineBreak newline plus the indentation of the enclosing block. Carrying it down instead
     *     of re-indenting rendered SQL keeps newlines inside string literals intact.
     */
    private void renderQueryPretty(StringBuilder sql, Query query, RenderContext context, String lineBreak) {
        if (!query.withClauses().isEmpty()) {
            sql.append("WITH");
            Iterator<WithClause> iterator = query.withClauses().iterator();
            while (iterator.hasNext()) {
                WithClause withClause = iterator.next();
                String nestedLineBreak = lineBreak + "    ";
                sql.append(lineBreak).append("  ").append(withClause.alias().sql()).append(" AS (").append(nestedLineBreak);
                renderQueryPretty(sql, withClause.query(), context, nestedLineBreak);
                sql.append(lineBreak).append("  )");
                if (iterator.hasNext()) {
                    sql.append(',');
                }
            }
            sql.append(lineBreak);
        }

        renderQueryBodyPretty(sql, query, context, lineBreak);
        for (SetOperation setOperation : query.setOperations()) {
            sql.append(lineBreak).append(setOperation.type().sql()).append(lineBreak);
            Query branch = requireNoSettings(setOperation.query());
            if (!branch.setOperations().isEmpty()) {
                String nestedLineBreak = lineBreak + "  ";
                sql.append(openingParenthesis(query, setOperation)).append(nestedLineBreak);
                renderQueryPretty(sql, branch, context, nestedLineBreak);
                sql.append(lineBreak).append(')');
            } else {
                renderQueryPretty(sql, branch, context, lineBreak);
            }
        }
        if (!query.settings().isEmpty()) {
            sql.append(lineBreak).append("SETTINGS").append(lineBreak);
            appendSettingsPretty(sql, query.settings(), context, lineBreak);
        }
    }

    private void renderQueryBodyPretty(StringBuilder sql, Query query, RenderContext context, String lineBreak) {
        sql.append("SELECT").append(lineBreak);
        appendExpressionsPretty(sql, query.selections(), context, lineBreak);
        sql.append(lineBreak).append("FROM ").append(renderFrom(query, context));
        for (Join join : query.joins()) {
            sql.append(lineBreak)
                .append(join.type().sql())
                .append(' ')
                .append(join.table().renderFromClause())
                .append(" ON ")
                .append(renderJoinCondition(join, context));
        }

        if (!query.arrayJoins().isEmpty()) {
            sql.append(lineBreak).append("ARRAY JOIN").append(lineBreak);
            appendExpressionsPretty(sql, query.arrayJoins(), context, lineBreak);
        }
        if (query.prewhere() != null) {
            sql.append(lineBreak).append("PREWHERE ").append(query.prewhere().render(context));
        }
        if (query.where() != null) {
            sql.append(lineBreak).append("WHERE ").append(query.where().render(context));
        }
        if (!query.groupBy().isEmpty()) {
            sql.append(lineBreak).append("GROUP BY").append(lineBreak);
            appendExpressionsPretty(sql, query.groupBy(), context, lineBreak);
        }
        if (query.having() != null) {
            sql.append(lineBreak).append("HAVING ").append(query.having().render(context));
        }
        if (!query.orderBy().isEmpty()) {
            sql.append(lineBreak).append("ORDER BY").append(lineBreak);
            appendSortsPretty(sql, query.orderBy(), context, lineBreak);
        }
        if (query.limit() != null) {
            sql.append(lineBreak).append("LIMIT ").append(context.addParameter(query.limit()));
        }
    }

    private void appendExpressions(StringBuilder builder, Iterable<? extends Expression<?>> expressions, RenderContext context) {
        Iterator<? extends Expression<?>> iterator = expressions.iterator();
        while (iterator.hasNext()) {
            builder.append(iterator.next().render(context));
            if (iterator.hasNext()) {
                builder.append(", ");
            }
        }
    }

    private void appendExpressionsPretty(StringBuilder builder, Iterable<? extends Expression<?>> expressions, RenderContext context, String lineBreak) {
        Iterator<? extends Expression<?>> iterator = expressions.iterator();
        while (iterator.hasNext()) {
            builder.append("  ").append(iterator.next().render(context));
            if (iterator.hasNext()) {
                builder.append(',').append(lineBreak);
            }
        }
    }

    private void appendSortsPretty(StringBuilder builder, Iterable<Sort> sorts, RenderContext context, String lineBreak) {
        Iterator<Sort> iterator = sorts.iterator();
        while (iterator.hasNext()) {
            Sort sort = iterator.next();
            builder.append("  ").append(sort.expression().render(context)).append(' ').append(sort.direction().name());
            if (iterator.hasNext()) {
                builder.append(',').append(lineBreak);
            }
        }
    }

    private void appendSettingsPretty(StringBuilder builder, Iterable<Setting> settings, RenderContext context, String lineBreak) {
        Iterator<Setting> iterator = settings.iterator();
        while (iterator.hasNext()) {
            Setting setting = iterator.next();
            builder.append("  ").append(setting.name().sql()).append(" = ").append(context.addParameter(setting.value()));
            if (iterator.hasNext()) {
                builder.append(',').append(lineBreak);
            }
        }
    }
}

package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Join;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.ReferenceExpression;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.Table;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Gives every spelling of a source column one canonical spelling.
 *
 * <p>ClickHouse looks up an unqualified name in the FROM table first, then in the joined tables. The
 * DSL has no schema, so with a JOIN it only knows that a table has a column when the query mentions
 * that column through the table. An unqualified name therefore means the first table known to have it.
 */
final class SourceNames {

    private final List<Table> sources = new ArrayList<>();
    private final Set<String> knownColumns = new HashSet<>();

    SourceNames(Query query, Iterable<Expression<?>> expressions) {
        sources.add(query.from());
        for (Join join : query.joins()) {
            sources.add(join.table());
        }
        for (Expression<?> expression : expressions) {
            if (expression instanceof Column<?> || expression instanceof ReferenceExpression<?>) {
                String name = canonical(expression.render(new RenderContext()));
                if (sources.stream().anyMatch(source -> name.startsWith(source.renderReference() + "."))) {
                    knownColumns.add(name);
                }
            }
        }
    }

    /**
     * Returns the canonical spelling of a quoted name.
     *
     * @param name quoted name, optionally dot-qualified
     */
    String canonical(String name) {
        for (Table source : sources) {
            if (name.startsWith(source.renderReference() + ".")) {
                return name;
            }
        }
        for (Table source : sources) {
            String tableName = source.name().sql();
            for (String spelling : List.of(tableName, tableName.substring(tableName.lastIndexOf('.') + 1))) {
                if (name.startsWith(spelling + ".")) {
                    return source.renderReference() + name.substring(spelling.length());
                }
            }
        }
        // The current database may be spelled out for a table that was declared without it.
        String withoutDatabase = name.substring(name.indexOf('.') + 1);
        for (Table source : sources) {
            String tableName = source.name().sql();
            if (!tableName.contains(".") && !withoutDatabase.equals(name) && withoutDatabase.startsWith(tableName + ".")) {
                return source.renderReference() + withoutDatabase.substring(tableName.length());
            }
        }
        for (Table source : sources) {
            String column = source.renderReference() + "." + name;
            if (sources.size() == 1 || knownColumns.contains(column)) {
                return column;
            }
        }
        return name;
    }
}

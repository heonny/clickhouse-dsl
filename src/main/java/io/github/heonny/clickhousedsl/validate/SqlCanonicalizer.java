package io.github.heonny.clickhousedsl.validate;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.function.UnaryOperator;

/**
 * Rewrites rendered SQL so that expressions ClickHouse considers equal have equal text.
 *
 * <p>Drops alias definitions, because {@code upper(s AS u)} and {@code upper(s)} are the same grouping
 * key, maps every quoted name, and fills in parameters. String literals are copied unchanged.
 */
final class SqlCanonicalizer {

    private static final String ALIAS = " AS `";

    private SqlCanonicalizer() {
    }

    static String canonicalize(String sql, UnaryOperator<String> names, Iterator<String> parameters) {
        StringBuilder out = new StringBuilder(sql.length());
        Deque<Parenthesis> open = new ArrayDeque<>();
        boolean afterAlias = false;
        int index = 0;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            int end = index + 1;
            boolean alias = sql.startsWith(ALIAS, index);
            if (alias) {
                end = afterBacktick(sql, index + ALIAS.length());
            } else if (current == '\'') {
                end = endOfLiteral(sql, index);
                out.append(sql, index, end);
            } else if (current == '`') {
                end = endOfName(sql, index);
                out.append(names.apply(sql.substring(index, end)));
            } else if (current == '(') {
                open.push(new Parenthesis(out.length(), opensCall(out)));
                out.append(current);
            } else if (current == ')' && !open.isEmpty()) {
                Parenthesis opening = open.pop();
                if (afterAlias && opening.wrapsOneOperand()) {
                    out.deleteCharAt(opening.position);
                } else {
                    out.append(current);
                }
            } else if (current == '?' && parameters.hasNext()) {
                out.append(parameters.next());
            } else {
                if (current == ' ' && !open.isEmpty() && sql.charAt(index - 1) != ',') {
                    open.peek().containsOperator = true;
                }
                out.append(current);
            }
            afterAlias = alias;
            index = end;
        }
        return out.toString();
    }

    private static final class Parenthesis {
        private final int position;
        private final boolean call;
        /** Infix operators are the only source of a space directly inside parentheses that open no call. */
        private boolean containsOperator;

        private Parenthesis(int position, boolean call) {
            this.position = position;
            this.call = call;
        }

        /** True for {@code (s AS u)}, whose parentheses go away with the alias, unlike {@code (a / b AS u)}. */
        private boolean wrapsOneOperand() {
            return !call && !containsOperator;
        }
    }

    private static boolean opensCall(StringBuilder out) {
        if (out.isEmpty()) {
            return false;
        }
        char previous = out.charAt(out.length() - 1);
        return Character.isLetterOrDigit(previous) || previous == '_' || previous == ')';
    }

    private static int endOfLiteral(String sql, int start) {
        int index = start + 1;
        while (index < sql.length() && sql.charAt(index) != '\'') {
            index += sql.charAt(index) == '\\' ? 2 : 1;
        }
        return Math.min(index + 1, sql.length());
    }

    /** An {@code Expression} from outside the DSL can render an unpaired backtick, which then runs to the end. */
    private static int afterBacktick(String sql, int from) {
        int closing = sql.indexOf('`', from);
        return closing < 0 ? sql.length() : closing + 1;
    }

    /** Reads dot-separated parts, such as {@code `t`.`id`}. */
    private static int endOfName(String sql, int start) {
        int end = afterBacktick(sql, start + 1);
        while (sql.startsWith(".`", end)) {
            end = afterBacktick(sql, end + 2);
        }
        return end;
    }
}

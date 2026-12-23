package io.github.heonny.clickhousedsl.explain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Lightweight analyzer for raw ClickHouse EXPLAIN output.
 *
 * <p>Only the start of each line is read, because the rest can hold table names, column names, and
 * string values. {@code PLAN} text shows every summarized stage. {@code PIPELINE} output does not
 * show PREWHERE, {@code SYNTAX} output does not show storage reads, and {@code AST} output shows only
 * joins and sorting.
 */
public final class ExplainAnalyzer {

    // Case matters: SYNTAX output starts lines with selected columns, which may be called sorting or filter.
    // Tree lines, the parentheses around pipeline steps, and the json=1 and graph=1 syntax come first.
    private static final String LINE_START = "(?m)^[^\\p{L}\\r\\n]*(?:Node Type\": \"|n\\d+ ?\\[label=\")?";
    // Graph nodes end with a number. A join line such as "orders[2] \u22c8 users[1]" starts with a table name.
    private static final String WORD_END = "(?:_\\d+)?\\b(?!\\[)";

    private static final Pattern STORAGE_READ = Pattern.compile(LINE_START + "[Rr]ead ?[Ff]rom(?!PreparedSource)");
    private static final Pattern FILTER = Pattern.compile(LINE_START + "(?:Filter|FilterTransform|WHERE)" + WORD_END);
    private static final Pattern PREWHERE = Pattern.compile(LINE_START + "(?:Prewhere|PREWHERE)" + WORD_END);
    private static final Pattern JOIN = Pattern.compile(
        LINE_START + "(?!ArrayJoin|(?:LEFT )?ARRAY JOIN)(?:(?:[A-Z]{1,9} ){0,5}JOIN|[A-Za-z]{0,40}Join[A-Za-z]{0,40})" + WORD_END);
    private static final Pattern AGGREGATION = Pattern.compile(LINE_START + "(?:[A-Za-z]{0,40}Aggregat[A-Za-z]{0,40}|GROUP BY)" + WORD_END);
    private static final Pattern SORTING = Pattern.compile(LINE_START + "(?:[A-Za-z]{0,40}Sorting[A-Za-z]{0,40}|ORDER BY|OrderByElement)" + WORD_END);

    /**
     * Extracts a coarse plan summary from raw explain output.
     *
     * @param type explain type used to produce the output
     * @param rawOutput raw explain text
     * @return analyzed explain result
     */
    public ExplainResult analyze(ExplainType type, String rawOutput) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(rawOutput, "rawOutput");
        boolean readsFromStorage = STORAGE_READ.matcher(rawOutput).find();
        boolean hasPrewhere = PREWHERE.matcher(rawOutput).find();
        boolean hasFilter = hasPrewhere || FILTER.matcher(rawOutput).find();
        boolean hasJoin = JOIN.matcher(rawOutput).find();
        boolean hasAggregation = AGGREGATION.matcher(rawOutput).find();
        boolean hasSorting = SORTING.matcher(rawOutput).find();

        List<String> notes = new ArrayList<>();
        // The analyzer stays intentionally heuristic. It is meant to surface operator presence, not
        // to be a full parser for every ClickHouse EXPLAIN shape.
        if (readsFromStorage) {
            notes.add("Plan reads from storage.");
        }
        if (hasPrewhere) {
            notes.add("PREWHERE is present, early filtering may reduce scanned rows.");
        } else if (hasFilter) {
            notes.add("Filter detected without PREWHERE optimization.");
        }
        if (hasJoin) {
            notes.add("Join stage detected, inspect join cardinality and key types.");
        }
        if (hasAggregation) {
            notes.add("Aggregation stage detected, verify grouping cardinality.");
        }
        if (hasSorting) {
            notes.add("Sorting stage detected, inspect ordering cost.");
        }
        if (notes.isEmpty()) {
            notes.add("No known plan hints were detected.");
        }

        return new ExplainResult(
            type,
            rawOutput,
            new ExplainSummary(readsFromStorage, hasFilter, hasPrewhere, hasJoin, hasAggregation, hasSorting, notes)
        );
    }
}

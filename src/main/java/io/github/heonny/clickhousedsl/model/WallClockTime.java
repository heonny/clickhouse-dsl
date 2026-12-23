package io.github.heonny.clickhousedsl.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Wall clock times as {@code DateTime64} values, which ClickHouse reads in the session time zone.
 *
 * <p>Text alone would take the type of the column it meets. ClickHouse then drops the digits that the
 * column does not store, and date functions reject the text.
 *
 * @param text the time as a string, or a nested list of such strings
 * @param scale fraction digits of the ClickHouse type
 * @param depth array nesting, 0 for a single time
 * @param nullable whether an array holds {@code null}
 */
record WallClockTime(Object text, int scale, int depth, boolean nullable) {

    private static final LocalDateTime MIN = LocalDate.of(1900, 1, 1).atStartOfDay();
    private static final LocalDateTime END = LocalDate.of(2300, 1, 1).atStartOfDay();
    // DateTime64(9) ends on 2262-04-11 at 23:47 UTC. The server may be up to 12 hours behind UTC.
    private static final LocalDateTime LAST_WITH_NANOSECONDS = LocalDate.of(2262, 4, 11).atStartOfDay();

    /** Returns the typed form of a time or an array of times, or {@code null} for any other value. */
    static WallClockTime of(Object value) {
        if (!containsTime(value)) {
            return null;
        }
        Shape shape = new Shape();
        shape.read(value, 0);
        return new WallClockTime(toText(value), shape.scale(), shape.depth, shape.nullable);
    }

    static void requireRange(LocalDateTime value) {
        boolean tooFine = value.isAfter(LAST_WITH_NANOSECONDS) && value.getNano() % 10 != 0;
        if (value.isBefore(MIN) || !value.isBefore(END) || tooFine) {
            throw new IllegalArgumentException(
                "Wall clock times must fit DateTime64, from 1900-01-01 to 2299-12-31, with at most 8 fraction digits after " + LAST_WITH_NANOSECONDS);
        }
    }

    /** Replaces every time with its text and leaves other values alone. */
    private static Object toText(Object value) {
        if (value instanceof LocalDateTime time) {
            return SqlLiterals.format(time);
        }
        if (value instanceof Object[] array) {
            return Arrays.stream(array).map(WallClockTime::toText).toArray();
        }
        if (value instanceof Collection<?> collection) {
            List<Object> texts = new ArrayList<>(collection.size());
            collection.forEach(element -> texts.add(toText(element)));
            return Collections.unmodifiableList(texts);
        }
        return value;
    }

    String render(String renderedText) {
        if (depth == 0) {
            return "toDateTime64(" + renderedText + ", " + scale + ")";
        }
        String element = "DateTime64(" + scale + ")";
        String type = nullable ? "Nullable(" + element + ")" : element;
        return "CAST(" + renderedText + ", '" + "Array(".repeat(depth) + type + ")".repeat(depth) + "')";
    }

    static boolean containsTime(Object value) {
        if (value instanceof Object[] array) {
            return Arrays.stream(array).anyMatch(WallClockTime::containsTime);
        }
        return value instanceof LocalDateTime
            || value instanceof Collection<?> collection && collection.stream().anyMatch(WallClockTime::containsTime);
    }

    /** The one element type of a nested array. */
    private static final class Shape {

        private static final int UNKNOWN = -1;

        private int depth = UNKNOWN;
        private boolean nullable;
        private boolean afterNanoseconds;
        private boolean needsNanoseconds;

        private void read(Object value, int level) {
            if (value instanceof Object[] array) {
                read(Arrays.asList(array), level);
                return;
            }
            if (value instanceof Collection<?> collection) {
                collection.forEach(element -> read(element, level + 1));
                return;
            }
            if (depth != UNKNOWN && depth != level) {
                throw new IllegalArgumentException("An array of LocalDateTime or Timestamp values must nest evenly");
            }
            depth = level;
            if (value == null) {
                nullable = true;
            } else if (value instanceof LocalDateTime time) {
                afterNanoseconds |= time.isAfter(LAST_WITH_NANOSECONDS);
                needsNanoseconds |= time.getNano() % 10 != 0;
            } else {
                throw new IllegalArgumentException(
                    "An array of LocalDateTime or Timestamp values cannot also hold " + value.getClass().getName());
            }
        }

        private int scale() {
            if (afterNanoseconds && needsNanoseconds) {
                throw new IllegalArgumentException("The times of one array do not fit a common DateTime64 type");
            }
            return afterNanoseconds ? 8 : 9;
        }
    }
}

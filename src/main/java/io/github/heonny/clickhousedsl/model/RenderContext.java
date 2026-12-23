package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Shared rendering context that owns parameter collection.
 *
 * <p>Parameters may be {@code null}, {@link String}, {@link Boolean}, boxed integer and
 * floating-point numbers, {@link BigDecimal}, {@link BigInteger}, {@link UUID}, {@link LocalDate},
 * {@link LocalTime}, {@link LocalDateTime}, {@link Instant}, {@link OffsetDateTime},
 * {@link ZonedDateTime}, {@link Year}, {@link Duration}, {@link java.sql.Date}, {@link Time},
 * {@link Timestamp}, {@link Inet4Address}, {@link Inet6Address}, or a {@link List}, {@link Set}, or
 * array of those values. {@code char[]} is not supported.
 */
public final class RenderContext {

    private final List<Object> parameters = new ArrayList<>();

    /**
     * Adds a parameter and returns the SQL that stands for it.
     *
     * <p>The SQL is {@code ?} for most values. {@link LocalDateTime} and {@link Timestamp} bind a
     * {@link String} inside {@code toDateTime64(?, 9)}, and an array of them inside
     * {@code CAST(?, 'Array(DateTime64(9))')}. ClickHouse reads them in the session time zone,
     * which is the server time zone unless {@code session_timezone} is set. Times after 2262-04-11 use
     * scale 8 instead of 9.
     *
     * <p>A {@link BigDecimal} or {@link BigInteger} is sent as its digits. ClickHouse reads digits
     * with a fraction or an exponent, and integers outside 64 bits, as {@code Float64}. A number with
     * more digits than that keeps is rejected; {@link TypedNumberExpression} takes it.
     *
     * <p>Lists, sets, and arrays are copied, so later changes to them do not affect the parameter.
     *
     * @param value parameter value
     * @return SQL containing one placeholder
     * @throws IllegalArgumentException if the value or a nested element has an unsupported type or
     *     cannot reach the server unchanged
     */
    public String addParameter(Object value) {
        Object bindable = BindableValues.copy(value);
        WallClockTime time = WallClockTime.of(bindable);
        parameters.add(time == null ? bindable : time.text());
        return time == null ? "?" : time.render("?");
    }

    /**
     * Returns the value to bind to a bare {@code ?} in handwritten SQL.
     *
     * <p>Applies the checks of {@link #addParameter(Object)}. {@link LocalDateTime} and
     * {@link Timestamp} are rejected because a bare {@code ?} cannot give them a type: a driver moves
     * them between time zones or sends text, and ClickHouse cuts text to the precision of the column.
     *
     * @param value parameter value
     * @return value to pass to {@code PreparedStatement.setObject}
     * @throws IllegalArgumentException if the value or a nested element has an unsupported type, is out
     *     of range, or needs SQL around the placeholder
     */
    public static Object bindableValue(Object value) {
        Object bindable = BindableValues.copy(value);
        if (WallClockTime.containsTime(bindable)) {
            throw new IllegalArgumentException(
                "LocalDateTime and Timestamp need a type in handwritten SQL; write toDateTime64(?, 9) and pass text such as 2026-04-01 11:00:00.5");
        }
        return bindable;
    }

    /**
     * Returns collected parameters in insertion order.
     *
     * @return immutable parameter list
     */
    public List<Object> parameters() {
        return Collections.unmodifiableList(parameters);
    }
}

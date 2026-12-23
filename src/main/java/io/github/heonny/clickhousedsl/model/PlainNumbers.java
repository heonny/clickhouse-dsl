package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/**
 * Decides which numbers keep their meaning when they are written as plain digits.
 *
 * <p>ClickHouse reads whole digits from the {@code Int64} minimum to the {@code UInt64} maximum as an
 * integer, and every other number as {@code Float64}.
 */
final class PlainNumbers {

    // Float64 tells any two decimals of this many digits apart. With one digit more, neighbours can share a value.
    private static final int FLOAT64_DIGITS = 15;
    private static final BigInteger MIN_INTEGER = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger MAX_INTEGER = BigInteger.TWO.pow(64).subtract(BigInteger.ONE);

    private PlainNumbers() {
    }

    static void requireExact(BigDecimal value) {
        boolean integer = value.scale() == 0 && isInteger(value.unscaledValue());
        if (!integer && !isExactFloat64(value)) {
            throw notExact("BigDecimal", "ClickHouseDsl.decimal(value, precision, scale)", roundingHint(value));
        }
    }

    static void requireExact(BigInteger value) {
        if (!isInteger(value) && !isExactFloat64(new BigDecimal(value))) {
            throw notExact("BigInteger", "ClickHouseDsl.int256(value) or uint256(value)", "");
        }
    }

    private static boolean isInteger(BigInteger value) {
        return value.compareTo(MIN_INTEGER) >= 0 && value.compareTo(MAX_INTEGER) <= 0;
    }

    private static boolean isExactFloat64(BigDecimal value) {
        // Checked first because stripTrailingZeros() and round() overflow at extreme scales.
        if (!isInFloat64Range(value)) {
            return false;
        }
        double floatingPoint = value.doubleValue();
        if (value.signum() == 0) {
            return true;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        // Integer columns are compared with the number that the double holds, not with its shortest text.
        BigDecimal received = stripped.scale() <= 0 ? new BigDecimal(floatingPoint) : BigDecimal.valueOf(floatingPoint);
        return stripped.precision() <= FLOAT64_DIGITS && received.compareTo(value) == 0;
    }

    private static boolean isInFloat64Range(BigDecimal value) {
        double floatingPoint = value.doubleValue();
        return !Double.isInfinite(floatingPoint) && (floatingPoint != 0 || value.signum() == 0);
    }

    private static IllegalArgumentException notExact(String type, String replacement, String roundingHint) {
        return new IllegalArgumentException(
            type + " has more digits than ClickHouse keeps in a plain number; use " + replacement + " to keep every digit" + roundingHint);
    }

    /** Suggests rounding only when the DSL accepts the rounded value. */
    private static String roundingHint(BigDecimal value) {
        boolean accepted = isInFloat64Range(value) && isExactFloat64(value.round(new MathContext(FLOAT64_DIGITS)));
        return accepted ? ", or value.round(new MathContext(" + FLOAT64_DIGITS + ")) to accept rounding" : "";
    }
}

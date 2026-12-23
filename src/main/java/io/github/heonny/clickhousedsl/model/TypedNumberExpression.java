package io.github.heonny.clickhousedsl.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * Bound number with an explicit ClickHouse type, for values with more digits than a plain number keeps.
 *
 * <p>Renders as {@code CAST(? AS type)} and binds the digits as a {@link String}. Comparisons with
 * integer and Decimal columns are exact, or fail with a server error when the common type overflows.
 *
 * <p>The rules of Decimal arithmetic apply to {@link #decimal(BigDecimal, int, int)}, unlike to a
 * {@link BigDecimal} passed as a parameter or a literal:
 *
 * <ul>
 *   <li>Division cuts the quotient to the scale of the Decimal on the left, so {@code 10.00 / 3} is
 *       {@code 3.33}. If the left operand has the smaller scale, ClickHouse can reject the division.
 *   <li>The remainder of two operands with different scales is wrong: {@code 3.3333 % 2.5} gives
 *       {@code 0.0008}. An integer counts as scale 0. Give both operands the same scale.
 *   <li>Mixing with a {@code Float64} operand calculates in {@code Float64}.
 * </ul>
 *
 * @param <T> Java type of the number
 */
public final class TypedNumberExpression<T extends Number> implements Expression<T> {

    private static final int MAX_PRECISION = 76;
    private static final BigInteger INT256_LIMIT = BigInteger.TWO.pow(255);
    private static final BigInteger UINT256_LIMIT = BigInteger.TWO.pow(256);

    private final String digits;
    private final String clickHouseType;
    private final Class<T> type;

    private TypedNumberExpression(String digits, String clickHouseType, Class<T> type) {
        this.digits = digits;
        this.clickHouseType = clickHouseType;
        this.type = type;
    }

    /**
     * Creates a {@code Decimal(precision, scale)} value.
     *
     * <p>Use the precision and scale of the column that the value is compared or calculated with.
     *
     * @param value exact value
     * @param precision total number of digits, from 1 to 76
     * @param scale number of fraction digits, from 0 to {@code precision}
     * @return typed expression
     * @throws IllegalArgumentException if the type is not valid or cannot hold the value without rounding
     */
    public static TypedNumberExpression<BigDecimal> decimal(BigDecimal value, int precision, int scale) {
        Objects.requireNonNull(value, "value");
        if (precision < 1 || precision > MAX_PRECISION || scale < 0 || scale > precision) {
            throw new IllegalArgumentException("Decimal needs a precision from 1 to 76 and a scale from 0 to the precision");
        }
        String clickHouseType = "Decimal(" + precision + ", " + scale + ")";
        // Digits below the scale cannot all be zeros. Checked first because rescaling a tiny number is slow.
        if (value.signum() != 0 && (long) value.scale() - scale >= value.precision()) {
            throw new IllegalArgumentException("BigDecimal has more fraction digits than " + clickHouseType);
        }
        long integerDigits = (long) value.precision() - value.scale();
        if (value.signum() != 0 && integerDigits > precision - scale) {
            throw new IllegalArgumentException("BigDecimal does not fit " + clickHouseType);
        }
        return new TypedNumberExpression<>(digits(value, scale, clickHouseType), clickHouseType, BigDecimal.class);
    }

    /**
     * Creates an {@code Int256} value.
     *
     * @param value exact value
     * @return typed expression
     * @throws IllegalArgumentException if the value does not fit {@code Int256}
     */
    public static TypedNumberExpression<BigInteger> int256(BigInteger value) {
        Objects.requireNonNull(value, "value");
        if (value.compareTo(INT256_LIMIT.negate()) < 0 || value.compareTo(INT256_LIMIT) >= 0) {
            throw new IllegalArgumentException("BigInteger does not fit Int256");
        }
        return new TypedNumberExpression<>(value.toString(), "Int256", BigInteger.class);
    }

    /**
     * Creates a {@code UInt256} value.
     *
     * @param value exact value, zero or greater
     * @return typed expression
     * @throws IllegalArgumentException if the value does not fit {@code UInt256}
     */
    public static TypedNumberExpression<BigInteger> uint256(BigInteger value) {
        Objects.requireNonNull(value, "value");
        if (value.signum() < 0 || value.compareTo(UINT256_LIMIT) >= 0) {
            throw new IllegalArgumentException("BigInteger does not fit UInt256");
        }
        return new TypedNumberExpression<>(value.toString(), "UInt256", BigInteger.class);
    }

    @Override
    public Class<T> type() {
        return type;
    }

    @Override
    public String render(RenderContext context) {
        return "CAST(" + context.addParameter(digits) + " AS " + clickHouseType + ")";
    }

    private static String digits(BigDecimal value, int scale, String clickHouseType) {
        try {
            return value.setScale(scale).toPlainString();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("BigDecimal has more fraction digits than " + clickHouseType, exception);
        }
    }
}

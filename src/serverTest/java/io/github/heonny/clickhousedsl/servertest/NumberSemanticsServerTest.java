package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.model.TypedNumberExpression.decimal;
import static io.github.heonny.clickhousedsl.model.TypedNumberExpression.int256;
import static io.github.heonny.clickhousedsl.model.TypedNumberExpression.uint256;
import static io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.evaluate;
import static io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.sql;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.model.BinaryArithmeticExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.servertest.support.SemanticsProbe.Outcome;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.IntPredicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What a number means in each position, for every combination of Java value, column type, and operation.
 *
 * <p>Two references that do not depend on the implementation judge each cell: the outcome of the text
 * that version 0.1.6 wrote for the value, and the result of {@link BigDecimal} arithmetic.
 */
@ServerTest
class NumberSemanticsServerTest {

    private static final Table T = Table.of("t");
    private static final Column<Integer> ID = T.column("id", Integer.class);
    private static final MathContext PRECISION = new MathContext(60);

    private static final BigDecimal LARGEST_FLOAT64_INTEGER = BigDecimal.valueOf(1L << 53);

    /** Column types and the values stored in them, one per row. */
    private static final Map<String, List<String>> COLUMNS = new LinkedHashMap<>();

    static {
        COLUMNS.put("Int32", List.of("7", "-3", "1000", "0"));
        COLUMNS.put("UInt64", List.of("7", "1000", "9007199254740993", "18446744073709551615"));
        COLUMNS.put("Float32", List.of("7", "2.5", "-0.1", "1000"));
        COLUMNS.put("Float64", List.of("7", "0.1", "-2.5", "1000"));
        COLUMNS.put("Decimal(9, 2)", List.of("0.10", "2.50", "-3.33", "1000.00"));
        COLUMNS.put("Decimal(18, 4)", List.of("0.1000", "2.5001", "3.3333", "1000.0000"));
        COLUMNS.put("Decimal(38, 10)", List.of("0.1", "2.5000000001", "-3.3333333333", "1000"));
    }

    private static final List<Number> ACCEPTED = List.of(
        7, -3, 9_007_199_254_740_993L, 2.5d, 0.1d,
        new BigDecimal("0.1"), new BigDecimal("2.5"), new BigDecimal("-3.33"), new BigDecimal("3"), new BigDecimal("3.0"),
        new BigDecimal("1000.00"), new BigDecimal("1E+3"), new BigDecimal("1.23456789012345"),
        new BigInteger("7"), new BigInteger("18446744073709551615"), new BigDecimal("18446744073709551615")
    );

    /** Division by zero, no common type, Decimal overflow, and a quotient or remainder narrower than an operand. */
    private static final Set<String> REPORTED_ERRORS = Set.of("Code 153", "Code 43", "Code 407", "Code 386", "Code 69");

    /** One position of a value. The column holds the row values and the operand is the value under test. */
    private record Cell(String name, Operation operation, BinaryOperator<BigDecimal> java) {
    }

    @FunctionalInterface
    private interface Operation {
        Expression<?> apply(Column<Number> column, Expression<Number> value);
    }

    private static final List<Cell> CELLS = cells();

    private static List<Cell> cells() {
        List<Cell> cells = new ArrayList<>();
        cells.add(new Cell("column = value", (c, v) -> c.eq(v), truth(sign -> sign == 0)));
        cells.add(new Cell("column > value", (c, v) -> c.gt(v), truth(sign -> sign > 0)));
        cells.add(new Cell("column >= value", (c, v) -> c.gte(v), truth(sign -> sign >= 0)));
        cells.add(new Cell("column < value", (c, v) -> c.lt(v), truth(sign -> sign < 0)));
        cells.add(new Cell("column <= value", (c, v) -> c.lte(v), truth(sign -> sign <= 0)));
        cells.add(new Cell("column != value", (c, v) -> function("notEquals", Boolean.class, c, v), truth(sign -> sign != 0)));
        cells.add(new Cell("value = column", (c, v) -> v.eq(c), truth(sign -> sign == 0)));
        cells.add(new Cell("value > column", (c, v) -> v.gt(c), truth(sign -> sign < 0)));
        cells.add(new Cell("value >= column", (c, v) -> v.gte(c), truth(sign -> sign <= 0)));
        cells.add(new Cell("value < column", (c, v) -> v.lt(c), truth(sign -> sign > 0)));
        cells.add(new Cell("value <= column", (c, v) -> v.lte(c), truth(sign -> sign >= 0)));
        for (String operator : List.of("+", "-", "*", "/", "%")) {
            BinaryOperator<BigDecimal> java = arithmetic(operator);
            cells.add(new Cell("column " + operator + " value", (c, v) -> binary(c, operator, v), java));
            cells.add(new Cell("value " + operator + " column", (c, v) -> binary(v, operator, c), (c, v) -> java.apply(v, c)));
            cells.add(new Cell("(column + value) " + operator + " 7", (c, v) -> binary(binary(c, "+", v), operator, literal(7, Integer.class)),
                (c, v) -> java.apply(c.add(v), BigDecimal.valueOf(7))));
        }
        cells.add(new Cell("modulo(column, value)", (c, v) -> function("modulo", Number.class, c, v), arithmetic("%")));
        cells.add(new Cell("divide(column, value)", (c, v) -> function("divide", Number.class, c, v), arithmetic("/")));
        cells.add(new Cell("round(value, 1)", (c, v) -> function("round", Number.class, v, literal(1, Integer.class)), null));
        cells.add(new Cell("round(column * value, 1)", (c, v) -> function("round", Number.class, binary(c, "*", v), literal(1, Integer.class)), null));
        cells.add(new Cell("if(column > 1, column, value)", (c, v) -> function("if", Number.class, c.gt(literal(1, Number.class)), c, v),
            (c, v) -> c.compareTo(BigDecimal.ONE) > 0 ? c : v));
        cells.add(new Cell("greatest(column, value)", (c, v) -> function("greatest", Number.class, c, v), BigDecimal::max));
        cells.add(new Cell("value", (c, v) -> v, (c, v) -> v));
        return cells;
    }

    static List<String> columnTypes() {
        return List.copyOf(COLUMNS.keySet());
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void parametersAndLiteralsMeanWhatTheirTextMeantInVersion016(String type, TestDatabase db) {
        Column<Number> column = createColumn(db, type);
        List<String> differences = new ArrayList<>();
        for (Number value : ACCEPTED) {
            List<Outcome> expected = outcomes(db, column, sql(value.toString(), Number.class));
            collectDifferences(differences, "param", value, expected, outcomes(db, column, param(value, Number.class)));
            collectDifferences(differences, "literal", value, expected, outcomes(db, column, literal(value, Number.class)));
        }

        assertThat(differences).isEmpty();
    }

    /** A Java {@code int} follows the same server rules, so they do not come from how the DSL writes a value. */
    @ParameterizedTest
    @MethodSource("columnTypes")
    void theirTextMatchesBigDecimalArithmeticOutsideTheServerRules(String type, TestDatabase db) {
        Column<Number> column = createColumn(db, type);
        List<String> unexplained = new ArrayList<>();
        for (Number value : ACCEPTED) {
            unexplained.addAll(unexplainedCells(type, value, 0, outcomes(db, column, sql(value.toString(), Number.class))));
        }

        assertThat(unexplained).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void typedDecimalsMatchBigDecimalArithmeticOutsideTheServerRules(String type, TestDatabase db) {
        Column<Number> column = createColumn(db, type);
        List<String> unexplained = new ArrayList<>();
        for (BigDecimal value : List.of(new BigDecimal("0.1"), new BigDecimal("2.5"), new BigDecimal("-3.33"), new BigDecimal("1000.00"))) {
            for (int[] shape : new int[][] {{9, 2}, {18, 4}, {38, 10}}) {
                unexplained.addAll(unexplainedCells(type, value, shape[1], outcomes(db, column, number(decimal(value, shape[0], shape[1])))));
            }
        }

        assertThat(unexplained).isEmpty();
    }

    @Test
    void typedNumbersCompareExactlyBeyondFloat64(TestDatabase db) {
        db.table("t", "id UInt8, amount Decimal(38, 10), i Int256, u UInt256")
            .insert("(1, '1234567890123456.0000000002', '-18446744073709551617', '18446744073709551617')")
            .insert("(2, '1234567890123456.0000000003', '-18446744073709551618', '18446744073709551618')");
        Column<BigDecimal> amount = T.column("amount", BigDecimal.class);
        BigInteger integer = new BigInteger("18446744073709551617");

        db.assertRows(select(ID).from(T).where(amount.eq(decimal(new BigDecimal("1234567890123456.0000000002"), 38, 10))).build(), row(1));
        db.assertRows(select(ID).from(T).where(amount.gt(decimal(new BigDecimal("1234567890123456.0000000002"), 38, 10))).build(), row(2));
        db.assertRows(select(ID).from(T).where(T.column("i", BigInteger.class).eq(int256(integer.negate()))).build(), row(1));
        db.assertRows(select(ID).from(T).where(T.column("u", BigInteger.class).eq(uint256(integer))).build(), row(1));
    }

    /** The last accepted digit still tells neighbours apart, and one digit more does not. */
    @Test
    void sixteenDigitsMatchANeighbourInADecimalColumn(TestDatabase db) {
        db.table("t", "id UInt8, a Decimal(38, 1)").insert("(1, '123456789012345.7')", "(2, '12345678901234.7')");
        Column<BigDecimal> a = T.column("a", BigDecimal.class);

        db.assertRows(select(ID).from(T).where(a.eq(param(new BigDecimal("12345678901234.7"), BigDecimal.class))).build(), row(2));
        db.assertRows(select(ID).from(T).where(a.eq(param(new BigDecimal("12345678901234.8"), BigDecimal.class))).build());

        db.execute("INSERT INTO t VALUES (3, '1234567890123456.7')");
        db.assertRows(select(ID).from(T).where(a.eq(sql("1234567890123456.8", BigDecimal.class))).build(), row(3));
        db.assertRows(select(ID).from(T).where(a.eq(decimal(new BigDecimal("1234567890123456.8"), 38, 1))).build());
    }

    /** ClickHouse rounds a Decimal with many fraction digits when it compares it with a Float64. */
    @Test
    void highScaleColumnMissesAnEqualPlainNumberButNotATypedOne(TestDatabase db) {
        db.table("t", "id UInt8, a Decimal(38, 18)").insert("(1, '598.39')");
        Column<BigDecimal> a = T.column("a", BigDecimal.class);
        BigDecimal value = new BigDecimal("598.39");

        db.assertRows(select(ID).from(T).where(a.eq(sql("598.39", BigDecimal.class))).build());
        db.assertRows(select(ID).from(T).where(a.eq(value)).build());
        db.assertRows(select(ID).from(T).where(a.eq(decimal(value, 38, 18))).build(), row(1));
    }

    @Test
    void numbersThatFloat64CannotTellApartAreRejected() {
        for (Number value : List.of(
            new BigDecimal("1234567890123456.0000000002"), new BigDecimal("12345678901234567.89"), new BigDecimal("1234567890123456.8"),
            new BigDecimal("1234567890123456.00"), new BigDecimal("0.1234567890123456"), new BigDecimal("18446744073709551617"),
            new BigDecimal("1E+23"), BigInteger.TEN.pow(23), new BigDecimal("1E+400"), new BigDecimal("1E-400"), new BigDecimal(BigInteger.valueOf(101), Integer.MIN_VALUE),
            new BigDecimal(BigInteger.valueOf(100), Integer.MIN_VALUE), new BigInteger("18446744073709551617"), new BigInteger("-9223372036854775809")
        )) {
            for (Object container : List.of(value, List.of(value), List.of(1, List.of(value)))) {
                assertThatThrownBy(() -> param(container, Object.class))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ClickHouseDsl.");
                assertThatThrownBy(() -> literal(container, Object.class))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ClickHouseDsl.");
            }
        }
    }

    @ParameterizedTest
    @MethodSource("columnTypes")
    void arraysMeanWhatTheirTextMeantInVersion016(String type, TestDatabase db) {
        Column<Number> column = createColumn(db, type);
        List<String> differences = new ArrayList<>();
        for (List<Number> values : List.<List<Number>>of(
            List.of(7, -3), List.of(new BigDecimal("0.1"), new BigDecimal("2.5")), List.of(new BigDecimal("3"), new BigDecimal("1000.00")),
            List.of(new BigInteger("18446744073709551615"), new BigInteger("7")), List.of(2.5d, new BigDecimal("0.1"), 7)
        )) {
            List<Outcome> expected = arrayOutcomes(db, column, sql(values.toString(), Object.class));
            for (Expression<?> array : List.of(param(values, List.class), literal(values, List.class), param(values.toArray(), Object[].class))) {
                List<Outcome> actual = arrayOutcomes(db, column, array);
                if (!expected.equals(actual)) {
                    differences.add(type + " | " + values + " | 0.1.6 " + expected + " | now " + actual);
                }
            }
        }

        assertThat(differences).isEmpty();
    }

    private static List<Outcome> arrayOutcomes(TestDatabase db, Column<Number> column, Expression<?> array) {
        return evaluate(db, T, List.of(
            function("in", Boolean.class, column, array), function("has", Boolean.class, array, column),
            function("arraySum", Number.class, array), function("arrayElement", Number.class, array, literal(1, Integer.class))
        ));
    }

    private static List<String> unexplainedCells(String type, Number value, int valueScale, List<Outcome> outcomes) {
        List<String> stored = COLUMNS.get(type);
        List<String> unexplained = new ArrayList<>();
        for (int index = 0; index < CELLS.size(); index++) {
            Cell cell = CELLS.get(index);
            Outcome outcome = outcomes.get(index);
            if (cell.java() == null || outcome.failed() && isReportedError(cell, stored, value, outcome)) {
                continue;
            }
            boolean sameScale = !cell.name().startsWith("(") && type.endsWith(", " + valueScale + ")");
            for (int row = 0; row < stored.size(); row++) {
                String mismatch = mismatch(cell, type, stored.get(row), value, sameScale, outcome, row);
                if (mismatch != null) {
                    unexplained.add(cell.name() + " | " + type + " " + stored.get(row) + " | " + describe(value) + " | " + mismatch);
                }
            }
        }
        return unexplained;
    }

    /** A comparison may only fail because a number of 16 digits or more overflows the common Decimal type. */
    private static boolean isReportedError(Cell cell, List<String> stored, Number value, Outcome outcome) {
        if (!isComparison(cell)) {
            return REPORTED_ERRORS.contains(outcome.type());
        }
        boolean large = Stream.concat(stored.stream(), Stream.of(value.toString()))
            .anyMatch(number -> new BigDecimal(number).abs().compareTo(LARGEST_FLOAT64_INTEGER) >= 0);
        return large && outcome.type().equals("Code 407");
    }

    private static boolean isComparison(Cell cell) {
        return cell.name().matches("(column|value) (=|!=|<|<=|>|>=) (column|value)");
    }

    private static String mismatch(Cell cell, String type, String stored, Number value, boolean sameScale, Outcome outcome, int row) {
        boolean floating = type.startsWith("Float");
        BigDecimal left = type.equals("Float32") ? new BigDecimal(Float.parseFloat(stored))
            : floating ? new BigDecimal(Double.parseDouble(stored)) : new BigDecimal(stored);
        BigDecimal right = floating && !outcome.type().startsWith("Decimal") ? new BigDecimal(value.doubleValue()) : new BigDecimal(value.toString());
        BigDecimal expected;
        try {
            expected = cell.java().apply(left, right);
        } catch (ArithmeticException divisionByZero) {
            return null;
        }
        if (outcome.failed()) {
            return outcome.type();
        }
        BigDecimal actual = new BigDecimal(outcome.values().get(row));
        if (followsServerRule(cell, sameScale, outcome.type(), expected, actual, right.abs().min(left.abs()), right.abs().max(left.abs()))) {
            return null;
        }
        return outcome.type() + " " + actual + ", BigDecimal gives " + expected.round(new MathContext(20)).toPlainString();
    }

    private static boolean followsServerRule(
        Cell cell, boolean sameScale, String resultType, BigDecimal expected, BigDecimal actual, BigDecimal smallerOperand, BigDecimal largerOperand
    ) {
        BigDecimal difference = actual.subtract(expected).abs();
        boolean quotient = cell.name().matches(".*(/|divide).*");
        boolean remainder = cell.name().matches(".*(%|modulo).*");
        if (isComparison(cell)) {
            return difference.signum() == 0;
        }
        // Integers wrap around at 64 bits, Float64 rounds them, and a Decimal quotient overflows.
        if (largerOperand.compareTo(LARGEST_FLOAT64_INTEGER) >= 0) {
            return true;
        }
        if (resultType.startsWith("Decimal")) {
            BigDecimal lastDigit = BigDecimal.ONE.movePointLeft(Integer.parseInt(resultType.replaceAll(".*, |\\)", "")));
            // A quotient stops at the scale of its type, and a remainder of mixed scales is wrong.
            return remainder && !sameScale || difference.compareTo(quotient ? lastDigit : BigDecimal.ZERO) <= 0;
        }
        BigDecimal relative = new BigDecimal(resultType.equals("Float32") ? "1E-7" : "1E-13");
        BigDecimal tolerance = expected.abs().max(BigDecimal.ONE).multiply(relative);
        // Float64 can land on either side of a multiple, which moves a remainder by one divisor.
        return difference.compareTo(tolerance) <= 0
            || remainder && difference.subtract(smallerOperand).abs().compareTo(new BigDecimal("1E-12")) <= 0;
    }

    private static List<Outcome> outcomes(TestDatabase db, Column<Number> column, Expression<Number> value) {
        List<Expression<?>> expressions = new ArrayList<>();
        CELLS.forEach(cell -> expressions.add(cell.operation().apply(column, value)));
        return evaluate(db, T, expressions);
    }

    private static void collectDifferences(List<String> differences, String form, Number value, List<Outcome> expected, List<Outcome> actual) {
        for (int index = 0; index < CELLS.size(); index++) {
            if (!expected.get(index).equals(actual.get(index))) {
                differences.add(form + " | " + CELLS.get(index).name() + " | " + describe(value)
                    + " | 0.1.6 " + expected.get(index) + " | now " + actual.get(index));
            }
        }
    }

    private static Column<Number> createColumn(TestDatabase db, String type) {
        var table = db.table("t", "id UInt8, c " + type);
        List<String> stored = COLUMNS.get(type);
        for (int row = 0; row < stored.size(); row++) {
            table.insert("(" + row + ", '" + stored.get(row) + "')");
        }
        return T.column("c", Number.class);
    }

    @SuppressWarnings("unchecked")
    private static Expression<Number> number(Expression<?> expression) {
        return (Expression<Number>) expression;
    }

    private static String describe(Number value) {
        return value.getClass().getSimpleName() + " " + value;
    }

    private static Expression<Number> binary(Expression<?> left, String operator, Expression<?> right) {
        return new BinaryArithmeticExpression<>(left, operator, right, Number.class, false);
    }

    private static BinaryOperator<BigDecimal> truth(IntPredicate sign) {
        return (column, value) -> sign.test(column.compareTo(value)) ? BigDecimal.ONE : BigDecimal.ZERO;
    }

    private static BinaryOperator<BigDecimal> arithmetic(String operator) {
        return switch (operator) {
            case "+" -> BigDecimal::add;
            case "-" -> BigDecimal::subtract;
            case "*" -> BigDecimal::multiply;
            case "/" -> (left, right) -> left.divide(right, PRECISION);
            default -> BigDecimal::remainder;
        };
    }
}

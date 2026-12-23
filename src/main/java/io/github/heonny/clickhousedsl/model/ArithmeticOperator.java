package io.github.heonny.clickhousedsl.model;

/**
 * Arithmetic operators supported by the DSL.
 */
enum ArithmeticOperator {
    ADD("+"),
    SUBTRACT("-"),
    MULTIPLY("*"),
    DIVIDE("/"),
    MODULO("%");

    private final String sql;

    ArithmeticOperator(String sql) {
        this.sql = sql;
    }

    String sql() {
        return sql;
    }

    static ArithmeticOperator fromSql(String sql) {
        for (ArithmeticOperator operator : values()) {
            if (operator.sql.equals(sql)) {
                return operator;
            }
        }
        throw new IllegalArgumentException("Unsupported arithmetic operator: " + sql);
    }
}

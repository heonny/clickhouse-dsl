package io.github.heonny.clickhousedsl.servertest;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.count;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.decimal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.divide;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.function;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.int256;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.maxMemoryUsage;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.maxThreads;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.ref;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.uint256;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static io.github.heonny.clickhousedsl.servertest.support.TestDatabase.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.SortDirection;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;
import io.github.heonny.clickhousedsl.servertest.support.ServerTest;
import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import io.github.heonny.clickhousedsl.validate.QueryValidationException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** Contracts where the Java code must not promise more than the server does. */
@ServerTest
class QueryContractServerTest {

    private static final Table A = Table.of("a");
    private static final Table B = Table.of("b");
    private static final Table C = Table.of("c");
    private static final Column<Long> ID = A.column("id", Long.class);
    private static final Column<Long> OTHER = B.column("id", Long.class);

    @Test
    void sortAndLimitBeforeUnionCoverOneSelectAndAroundCteCoverAll(TestDatabase db) {
        createTables(db);
        Query branch = select(OTHER).from(B).build();
        Query union = select(ID).from(A).unionAll(branch).build();
        Column<Long> combined = C.column("id", Long.class);

        db.assertRows(select(ID).from(A).orderBy(ID.desc()).limit(1).unionAll(branch).build(), row(2), row(3), row(4), row(5));
        assertThatIllegalStateException().isThrownBy(() -> select(ID).from(A).unionAll(branch).orderBy(ID.desc()).limit(1));
        db.assertRows(select(combined).with(with("c", union)).from(C).orderBy(combined.desc()).limit(1).build(), row(5));
    }

    @Test
    void cteDeclaredAfterUnionIsVisibleToEveryBranch(TestDatabase db) {
        createTables(db);
        Column<Long> shared = C.column("id", Long.class);
        Query fromCte = select(shared).from(C).build();
        Query source = select(OTHER).from(B).where(OTHER.gt(4L)).build();

        db.assertRows(select(shared).from(C).unionAll(fromCte).with(with("c", source)).build(), row(5), row(5));
        db.assertRows(select(ID).from(A).unionAll(select(shared).from(C).unionAll(fromCte).build()).with(with("c", source)).settings(maxThreads(1)).build(),
            row(1), row(2), row(5), row(5));
    }

    @Test
    void memoryLimitWorksOnOutermostQueryAndIsRejectedInsideCte(TestDatabase db) {
        createTables(db);
        Column<Long> number = Table.of("system.numbers").column("number", Long.class);
        Setting limit = maxMemoryUsage(1_000_000L);
        Column<Long> fromCte = C.column("id", Long.class);
        Query limited = select(number.as("id")).from(Table.of("system.numbers")).limit(1_000_000).settings(limit).build();
        Query unlimited = select(number.as("id")).from(Table.of("system.numbers")).limit(1_000_000).build();

        Query ignored = select(fromCte).with(with("c", limited)).from(C).orderBy(fromCte.desc()).limit(1).build();
        assertThat(db.fetch(new ClickHouseRenderer().render(ignored))).containsExactly(row(999_999));
        assertThatThrownBy(() -> renderValidatedQuery(ignored))
            .isInstanceOf(QueryValidationException.class)
            .hasMessageContaining("CTE_SETTING_NOT_APPLIED")
            .hasMessageContaining("outermost query");

        Query groups = select(fromCte, count()).with(with("c", unlimited)).from(C).groupBy(fromCte).settings(limit).build();
        assertThatThrownBy(() -> db.fetch(renderValidatedQuery(groups)))
            .isInstanceOf(QueryExecutionException.class)
            .cause().isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getErrorCode()).isEqualTo(241));
    }

    @Test
    void aliasThatReusesItsColumnNameFiltersByTheAlias(TestDatabase db) {
        createTables(db);
        Expression<Double> half = divide(ref("id", Long.class), literal(2, Integer.class)).as("id");

        db.assertRowsInOrder(
            select(half).from(B).where(function("greater", Boolean.class, half, literal(1.5, Double.class))).orderBy(new Sort(half, SortDirection.DESC)).build(),
            row(2.5), row(2.0)
        );
    }

    @Test
    void aliasDefinedInWhereIsReadableInOtherClauses(TestDatabase db) {
        createTables(db);
        Expression<Boolean> definesK = function("greater", Boolean.class, OTHER.as("k"), literal(3L, Long.class));

        db.assertRowsInOrder(
            select(ref("k", Long.class), count()).from(B).where(definesK).groupBy(ref("k", Long.class)).orderBy(ref("k", Long.class).desc()).build(),
            row(5, 1), row(4, 1)
        );
    }

    @Test
    void exactNumbersSelectExactRows(TestDatabase db) {
        db.table("amounts", "id UInt8, amount Decimal(38, 10), i Int256, u UInt256").insert(
            "(1, '1234567890123456.0000000002', '-18446744073709551617', '18446744073709551617')",
            "(2, '1234567890123456.0000000003', '-18446744073709551618', '18446744073709551618')"
        );
        Table amounts = Table.of("amounts");
        Column<Long> id = amounts.column("id", Long.class);
        BigDecimal amount = new BigDecimal("1234567890123456.0000000002");
        BigInteger wide = BigInteger.TWO.pow(64).add(BigInteger.ONE);

        db.assertRows(select(id).from(amounts).where(amounts.column("amount", BigDecimal.class).eq(decimal(amount, 38, 10))).build(), row(1));
        db.assertRows(select(id).from(amounts).where(amounts.column("i", BigInteger.class).eq(int256(wide.negate()))).build(), row(1));
        db.assertRows(select(id).from(amounts).where(amounts.column("u", BigInteger.class).eq(uint256(wide))).build(), row(1));
        db.assertRows(
            select(decimal(amount, 38, 10), count()).from(amounts).groupBy(decimal(amount, 38, 10)).build(),
            row(amount, 2)
        );
    }

    private static void createTables(TestDatabase db) {
        db.table("a", "id Int64").insert("(1)", "(2)");
        db.table("b", "id Int64").insert("(3)", "(4)", "(5)");
    }
}

package io.github.heonny.clickhousedsl.servertest.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcQueryFetcher;
import io.github.heonny.clickhousedsl.executor.jdbc.JdbcRenderedQueryExecutor;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.render.RenderOptions;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

/** An empty database for one test, with helpers to load rows and to compare query results. */
public final class TestDatabase implements AutoCloseable {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final Semaphore FIXED_NAMES = new Semaphore(1);

    private final DataSource dataSource;
    private final Set<String> ownedDatabases = new LinkedHashSet<>();
    private boolean holdsFixedNames;

    private TestDatabase(String name) {
        execute(ClickHouseServer.dataSource("default"), "CREATE DATABASE " + name);
        ownedDatabases.add(name);
        this.dataSource = ClickHouseServer.dataSource(name);
    }

    static TestDatabase create() {
        return new TestDatabase("dsl_test_" + SEQUENCE.incrementAndGet());
    }

    public static List<Object> row(Object... values) {
        return Arrays.stream(values).map(TestDatabase::normalize).toList();
    }

    public DataSource dataSource() {
        return dataSource;
    }

    /** Creates a MergeTree table without a sorting key. */
    public TestTable table(String name, String columns) {
        return table(name, columns, "MergeTree ORDER BY tuple()");
    }

    /**
     * Creates a table. A name such as {@code analytics.users} also creates its database for this test.
     * Tests that use such a fixed database name run one at a time.
     */
    public TestTable table(String name, String columns, String engine) {
        int dot = name.indexOf('.');
        if (dot > 0) {
            createFixedDatabase(name.substring(0, dot));
        }
        execute("CREATE TABLE " + name + " (" + columns + ") ENGINE = " + engine);
        return new TestTable(name);
    }

    /** Runs fixture SQL that is not under test. */
    public void execute(String sql) {
        execute(dataSource, sql);
    }

    /**
     * Runs the query through both library executors, in compact and pretty form, and compares the
     * rows in any order.
     */
    @SafeVarargs
    public final void assertRows(Query query, List<Object>... expected) {
        runEveryPath(query).forEach(rows -> assertThat(rows).containsExactlyInAnyOrder(expected));
    }

    /** Same as {@link #assertRows(Query, List[])}, and the row order must match too. */
    @SafeVarargs
    public final void assertRowsInOrder(Query query, List<Object>... expected) {
        runEveryPath(query).forEach(rows -> assertThat(rows).containsExactly(expected));
    }

    /** Compares the rows of SQL that was rendered without validation or by another renderer. */
    @SafeVarargs
    public final void assertRows(RenderedQuery query, List<Object>... expected) {
        new JdbcRenderedQueryExecutor(dataSource).execute(query);
        assertThat(fetch(query)).containsExactlyInAnyOrder(expected);
    }

    public List<List<Object>> fetch(RenderedQuery query) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(query.sql())) {
            for (int index = 0; index < query.parameters().size(); index++) {
                statement.setObject(index + 1, query.parameters().get(index));
            }
            List<List<Object>> rows = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    rows.add(readRow(resultSet));
                }
            }
            return rows;
        } catch (SQLException exception) {
            throw new QueryExecutionException("Test query failed: " + query.sql(), exception, query);
        }
    }

    @Override
    public void close() {
        try {
            ownedDatabases.forEach(name -> execute(ClickHouseServer.dataSource("default"), "DROP DATABASE " + name + " SYNC"));
        } finally {
            if (holdsFixedNames) {
                FIXED_NAMES.release();
            }
        }
    }

    private void createFixedDatabase(String name) {
        if (!holdsFixedNames) {
            FIXED_NAMES.acquireUninterruptibly();
            holdsFixedNames = true;
        }
        if (ownedDatabases.add(name)) {
            execute("CREATE DATABASE " + name);
        }
    }

    private List<List<List<Object>>> runEveryPath(Query query) {
        RenderedQuery compact = ClickHouseDsl.renderValidatedQuery(query);
        new JdbcRenderedQueryExecutor(dataSource).execute(compact);
        return List.of(
            new JdbcQueryFetcher(dataSource).fetch(query, (resultSet, rowNumber) -> readRow(resultSet)),
            fetch(ClickHouseDsl.renderValidatedQuery(query, RenderOptions.pretty()))
        );
    }

    private static List<Object> readRow(ResultSet resultSet) throws SQLException {
        List<Object> values = new ArrayList<>();
        for (int column = 1; column <= resultSet.getMetaData().getColumnCount(); column++) {
            Object value = resultSet.getObject(column);
            values.add(value instanceof Array array ? normalize(array.getArray()) : normalize(value));
        }
        return values;
    }

    /** Lets tests write {@code row(1, "a")} whatever integer width the server returns. */
    private static Object normalize(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return BigInteger.valueOf(((Number) value).longValue());
        }
        if (value instanceof Float number) {
            return number.doubleValue();
        }
        if (value instanceof Object[] array) {
            return Arrays.stream(array).map(TestDatabase::normalize).toList();
        }
        if (value instanceof List<?> list) {
            return list.stream().map(TestDatabase::normalize).toList();
        }
        return value;
    }

    private static void execute(DataSource dataSource, String sql) {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException("Fixture SQL failed: " + sql, exception);
        }
    }

    /** Loads rows into a table created by {@link TestDatabase#table}. */
    public final class TestTable {

        private final String name;

        private TestTable(String name) {
            this.name = name;
        }

        /** Inserts one data part from ClickHouse row literals such as {@code (1, 'a')}. */
        public TestTable insert(String... rows) {
            execute("INSERT INTO " + name + " VALUES " + String.join(", ", rows));
            return this;
        }

        /** Inserts the result of a SELECT, which aggregate state columns need. */
        public TestTable insertSelect(String select) {
            execute("INSERT INTO " + name + " " + select);
            return this;
        }
    }
}

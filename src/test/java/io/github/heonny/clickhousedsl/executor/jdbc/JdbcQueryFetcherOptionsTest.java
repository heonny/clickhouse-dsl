package io.github.heonny.clickhousedsl.executor.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Table;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class JdbcQueryFetcherOptionsTest {

    private static final RowMapper<String> NAME = (resultSet, rowNum) -> rowNum + ":" + resultSet.getString(1);

    @Test
    void truncateReturnsRowsUpToTheMaximumEvenWhenTheDriverIgnoresIt() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob", "carol");
        JdbcQueryFetcher fetcher = limited(jdbc, 2, RowLimitPolicy.TRUNCATE);

        assertThat(fetcher.fetch(namesQuery(), NAME)).containsExactly("0:alice", "1:bob");
        assertThat(jdbc.statementCalls).containsExactly("setMaxRows:2", "executeQuery");
        assertThat(jdbc.nextCalls).isEqualTo(2);
        jdbc.assertAllClosed();
    }

    @Test
    void failThrowsWithoutMappingTheRowBeyondTheMaximum() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob", "carol", "dave");
        JdbcQueryFetcher fetcher = limited(jdbc, 2, RowLimitPolicy.FAIL);
        List<String> mapped = new ArrayList<>();

        RowLimitExceededException exception = catchThrowableOfType(
            RowLimitExceededException.class,
            () -> fetcher.fetch(namesQuery(), (resultSet, rowNum) -> mapped.add(resultSet.getString(1)))
        );

        assertThat(exception).hasMessage("Query result exceeded the maximum of 2 rows.");
        assertThat(exception.maxRows()).isEqualTo(2);
        assertThat(exception.renderedQuery().sql()).isEqualTo("SELECT `users`.`name` FROM `users`");
        assertThat(mapped).containsExactly("alice", "bob");
        assertThat(jdbc.statementCalls).containsExactly("setMaxRows:3", "executeQuery");
        assertThat(jdbc.nextCalls).isEqualTo(3);
        jdbc.assertAllClosed();
    }

    @Test
    void failReturnsEveryRowWhenTheResultExactlyMatchesTheMaximum() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob");

        assertThat(limited(jdbc, 2, RowLimitPolicy.FAIL).fetch(namesQuery(), NAME))
            .containsExactly("0:alice", "1:bob");
    }

    @Test
    void forEachRowHandlesRowsInOrder() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob");
        List<String> handled = new ArrayList<>();

        new JdbcQueryFetcher(jdbc.dataSource())
            .forEachRow(namesQuery(), (resultSet, rowNum) -> handled.add(rowNum + ":" + resultSet.getString(1)));

        assertThat(handled).containsExactly("0:alice", "1:bob");
        jdbc.assertAllClosed();
    }

    @Test
    void forEachRowReadsTheNextRowOnlyAfterThePreviousOneIsHandled() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob");
        List<Integer> nextCallsSeenByHandler = new ArrayList<>();

        new JdbcQueryFetcher(jdbc.dataSource())
            .forEachRow(namesQuery(), (resultSet, rowNum) -> nextCallsSeenByHandler.add(jdbc.nextCalls));

        assertThat(nextCallsSeenByHandler).containsExactly(1, 2);
    }

    @Test
    void forEachRowTruncatesAtTheMaximum() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob", "carol");
        List<String> handled = new ArrayList<>();

        limited(jdbc, 2, RowLimitPolicy.TRUNCATE)
            .forEachRow(namesQuery(), (resultSet, rowNum) -> handled.add(resultSet.getString(1)));

        assertThat(handled).containsExactly("alice", "bob");
        jdbc.assertAllClosed();
    }

    @Test
    void forEachRowDeliversRowsUpToTheMaximumBeforeFailing() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob", "carol");
        List<String> handled = new ArrayList<>();

        assertThatThrownBy(() -> limited(jdbc, 2, RowLimitPolicy.FAIL)
            .forEachRow(namesQuery(), (resultSet, rowNum) -> handled.add(resultSet.getString(1))))
            .isInstanceOf(RowLimitExceededException.class);

        assertThat(handled).containsExactly("alice", "bob");
        jdbc.assertAllClosed();
    }

    @Test
    void closesResourcesAndRethrowsWhenTheHandlerFails() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob");
        IllegalStateException failure = new IllegalStateException("handler boom");

        assertThatThrownBy(() -> new JdbcQueryFetcher(jdbc.dataSource())
            .forEachRow(namesQuery(), (resultSet, rowNum) -> {
                throw failure;
            }))
            .isSameAs(failure);

        assertThat(jdbc.nextCalls).isEqualTo(1);
        jdbc.assertAllClosed();
    }

    @Test
    void closesResourcesAndWrapsWhenTheHandlerThrowsSqlException() {
        FakeJdbc jdbc = new FakeJdbc("alice");
        SQLException failure = new SQLException("column boom");

        assertThatThrownBy(() -> new JdbcQueryFetcher(jdbc.dataSource())
            .forEachRow(namesQuery(), (resultSet, rowNum) -> {
                throw failure;
            }))
            .isInstanceOf(QueryExecutionException.class)
            .hasCause(failure);

        jdbc.assertAllClosed();
    }

    @Test
    void appliesTimeoutAndFetchSizeBeforeExecuting() {
        FakeJdbc jdbc = new FakeJdbc("alice");
        JdbcFetchOptions options = JdbcFetchOptions.builder().queryTimeoutSeconds(5).fetchSize(500).build();
        JdbcQueryFetcher fetcher = JdbcQueryFetcher.withOptions(jdbc.dataSource(), options);

        assertThat(fetcher.fetch(namesQuery(), NAME)).containsExactly("0:alice");
        assertThat(jdbc.statementCalls).containsExactly("setQueryTimeout:5", "setFetchSize:500", "executeQuery");
        assertThat(fetcher.options()).isSameAs(options);
        assertThat(fetcher.queryTimeoutSeconds()).isEqualTo(5);
    }

    @Test
    void existingConstructorsKeepReadingEveryRowWithoutNewStatementCalls() {
        FakeJdbc jdbc = new FakeJdbc("alice", "bob", "carol");

        // The untyped null must keep compiling: a second public two-argument constructor breaks it.
        assertThat(new JdbcQueryFetcher(jdbc.dataSource(), null).fetch(namesQuery(), NAME))
            .containsExactly("0:alice", "1:bob", "2:carol");
        assertThat(jdbc.statementCalls).containsExactly("executeQuery");
    }

    @Test
    void rejectsInvalidOptions() {
        JdbcFetchOptions.Builder builder = JdbcFetchOptions.builder();

        assertThatThrownBy(() -> builder.maxRows(0, RowLimitPolicy.TRUNCATE))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("maxRows must be positive");
        assertThatThrownBy(() -> builder.maxRows(Integer.MAX_VALUE, RowLimitPolicy.FAIL))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("less than Integer.MAX_VALUE");
        assertThatThrownBy(() -> builder.maxRows(1, null))
            .isInstanceOf(NullPointerException.class).hasMessage("rowLimitPolicy");
        assertThatThrownBy(() -> builder.fetchSize(0))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("fetchSize must be positive");
        assertThatThrownBy(() -> builder.queryTimeoutSeconds(-1))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("queryTimeoutSeconds must be positive");
    }

    @Test
    void rejectsNullArguments() {
        DataSource dataSource = new FakeJdbc().dataSource();
        JdbcQueryFetcher fetcher = new JdbcQueryFetcher(dataSource);

        assertThatThrownBy(() -> JdbcQueryFetcher.withOptions(null, JdbcFetchOptions.builder().build()))
            .isInstanceOf(NullPointerException.class).hasMessage("dataSource");
        assertThatThrownBy(() -> JdbcQueryFetcher.withOptions(dataSource, null))
            .isInstanceOf(NullPointerException.class).hasMessage("options");
        assertThatThrownBy(() -> fetcher.forEachRow(null, (resultSet, rowNum) -> { }))
            .isInstanceOf(NullPointerException.class).hasMessage("query");
        assertThatThrownBy(() -> fetcher.forEachRow(namesQuery(), null))
            .isInstanceOf(NullPointerException.class).hasMessage("rowHandler");
    }

    private static JdbcQueryFetcher limited(FakeJdbc jdbc, int maxRows, RowLimitPolicy policy) {
        return JdbcQueryFetcher.withOptions(
            jdbc.dataSource(),
            JdbcFetchOptions.builder().maxRows(maxRows, policy).build()
        );
    }

    private static Query namesQuery() {
        Table users = Table.of("users");
        return ClickHouseDsl.select(users.column("name", String.class)).from(users).build();
    }

    /** Single-use JDBC double that records statement calls and never enforces a row limit itself. */
    private static final class FakeJdbc {

        private final List<String> values;
        private final List<String> statementCalls = new ArrayList<>();
        private final List<String> closed = new ArrayList<>();
        private int nextCalls;

        private FakeJdbc(String... values) {
            this.values = List.of(values);
        }

        private DataSource dataSource() {
            return proxy(DataSource.class, (proxy, method, args) -> connection());
        }

        private void assertAllClosed() {
            assertThat(closed).containsExactly("resultSet", "statement", "connection");
        }

        private Connection connection() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> statement();
                case "close" -> recordClose("connection");
                default -> throw unexpected(method.getName());
            });
        }

        private PreparedStatement statement() {
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setEscapeProcessing" -> null;
                case "setQueryTimeout", "setMaxRows", "setFetchSize" -> {
                    statementCalls.add(method.getName() + ":" + args[0]);
                    yield null;
                }
                case "executeQuery" -> {
                    statementCalls.add("executeQuery");
                    yield resultSet();
                }
                case "close" -> recordClose("statement");
                default -> throw unexpected(method.getName());
            });
        }

        private ResultSet resultSet() {
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> {
                    nextCalls++;
                    yield nextCalls <= values.size();
                }
                case "getString" -> values.get(nextCalls - 1);
                case "close" -> recordClose("resultSet");
                default -> throw unexpected(method.getName());
            });
        }

        private Object recordClose(String resource) {
            closed.add(resource);
            return null;
        }

        private static UnsupportedOperationException unexpected(String methodName) {
            return new UnsupportedOperationException(methodName);
        }

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
        }
    }
}

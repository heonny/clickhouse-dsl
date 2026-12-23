package io.github.heonny.clickhousedsl.executor.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class EscapeProcessingTest {

    private final List<String> calls = new ArrayList<>();

    @Test
    void bothExecutorsDisableEscapesBeforeTheyRunTheStatement() {
        Table users = Table.of("users");
        Query query = ClickHouseDsl.select(users.column("name", String.class)).from(users).build();

        new JdbcRenderedQueryExecutor(dataSource(null)).execute(new RenderedQuery("SELECT 1", List.of()));
        new JdbcQueryFetcher(dataSource(null)).fetch(query, (resultSet, rowNumber) -> null);

        assertThat(calls).containsExactly("setEscapeProcessing:false", "execute", "setEscapeProcessing:false", "executeQuery");
    }

    @Test
    void unsupportedFeatureOnlyStopsQueriesThatContainABrace() {
        JdbcRenderedQueryExecutor executor = new JdbcRenderedQueryExecutor(dataSource(new SQLFeatureNotSupportedException("escape")));

        executor.execute(new RenderedQuery("SELECT ?, ?", List.of("plain", 1)));
        assertThat(calls).containsExactly("setEscapeProcessing:false", "execute");

        for (RenderedQuery query : List.of(
            new RenderedQuery("SELECT '{fn x}'", List.of()), new RenderedQuery("SELECT ?", List.of("{fn x}")),
            new RenderedQuery("SELECT ?", List.of(List.of(1, new Object[] {"{fn x}"})))
        )) {
            calls.clear();
            assertThatThrownBy(() -> executor.execute(query))
                .isInstanceOf(QueryExecutionException.class).hasCauseInstanceOf(SQLFeatureNotSupportedException.class);
            assertThat(calls).containsExactly("setEscapeProcessing:false");
        }
    }

    @Test
    void anyOtherFailureStopsTheQuery() {
        SQLException failure = new SQLException("closed");

        assertThatThrownBy(() -> new JdbcRenderedQueryExecutor(dataSource(failure)).execute(new RenderedQuery("SELECT 1", List.of())))
            .isInstanceOf(QueryExecutionException.class).hasCause(failure);
    }

    private DataSource dataSource(SQLException escapeFailure) {
        ResultSet noRows = proxy(ResultSet.class, (proxy, method, args) -> method.getName().equals("next") ? false : null);
        PreparedStatement statement = proxy(PreparedStatement.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "setEscapeProcessing" -> {
                    calls.add("setEscapeProcessing:" + args[0]);
                    if (escapeFailure != null) {
                        throw escapeFailure;
                    }
                }
                case "execute" -> {
                    calls.add("execute");
                    return true;
                }
                case "executeQuery" -> {
                    calls.add("executeQuery");
                    return noRows;
                }
                default -> { }
            }
            return null;
        });
        Connection connection = proxy(Connection.class, (proxy, method, args) -> method.getName().equals("prepareStatement") ? statement : null);
        return proxy(DataSource.class, (proxy, method, args) -> connection);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

package io.github.heonny.clickhousedsl.servertest.support;

import com.clickhouse.jdbc.DataSourceImpl;
import java.util.Properties;
import javax.sql.DataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** The disposable ClickHouse container shared by one test run. Testcontainers removes it afterwards. */
final class ClickHouseServer {

    private static final String IMAGE = "clickhouse/clickhouse-server:26.12.4.14-ubuntu";
    private static final int HTTP_PORT = 8123;
    private static final String USER = "dsl";
    private static final String PASSWORD = "dsl";

    private static GenericContainer<?> container;
    private static IllegalStateException startupFailure;

    private ClickHouseServer() {
    }

    static synchronized DataSource dataSource(String database) {
        if (startupFailure != null) {
            throw new IllegalStateException(startupFailure.getMessage());
        }
        if (container == null) {
            container = start();
        }
        Properties properties = new Properties();
        properties.setProperty("user", USER);
        properties.setProperty("password", PASSWORD);
        String url = "jdbc:clickhouse://" + container.getHost() + ":" + container.getMappedPort(HTTP_PORT) + "/" + database;
        return new DataSourceImpl(url, properties);
    }

    private static GenericContainer<?> start() {
        GenericContainer<?> server = new GenericContainer<>(IMAGE)
            .withEnv("CLICKHOUSE_USER", USER)
            .withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withExposedPorts(HTTP_PORT)
            .waitingFor(Wait.forHttp("/ping").forPort(HTTP_PORT));
        try {
            server.start();
        } catch (RuntimeException exception) {
            startupFailure = new IllegalStateException(
                "Server tests need Docker to run " + IMAGE + ". Run './gradlew test' for unit tests only.",
                exception
            );
            throw startupFailure;
        }
        return server;
    }
}

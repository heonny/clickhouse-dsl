package io.github.heonny.clickhousedsl.servertest.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Marks a class whose tests run against a real ClickHouse server.
 *
 * <p>Declare a {@link TestDatabase} parameter on a test method to get an empty database that is
 * dropped when the test ends.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(TestDatabaseExtension.class)
public @interface ServerTest {
}

package io.github.heonny.clickhousedsl.servertest.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.InvocationInterceptor.Invocation;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.opentest4j.TestAbortedException;

class KnownDefectExtensionTest {

    @Test
    void recordedServerErrorIsSkipped() {
        assertThatThrownBy(() -> intercept("rejected", () -> {
            throw serverError("Code: 62. DB::Exception: Syntax error");
        })).isInstanceOf(TestAbortedException.class);
    }

    @Test
    void recordedWrongRowsAreSkipped() {
        assertThatThrownBy(() -> intercept("wrongRows", () -> {
            throw new AssertionError("actual [[1]]");
        })).isInstanceOf(TestAbortedException.class);
    }

    @Test
    void passingTestBreaksTheBuildWhileMarked() {
        assertThatThrownBy(() -> intercept("rejected", () -> null))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("Remove @KnownDefect");
    }

    @Test
    void otherFailuresBreakTheBuild() {
        assertMismatch("rejected", serverError("Code: 621. DB::Exception: Syntax error"));
        assertMismatch("rejected", serverError("Code: 62. DB::Exception: other message"));
        assertMismatch("rejected", new IllegalStateException("Fixture SQL failed", new SQLException("Code: 62. Syntax error")));
        assertMismatch("wrongRows", new AssertionError("actual [[2]]"));
        assertMismatch("wrongRows", serverError("Code: 47. DB::Exception: [[1]]"));
    }

    @Test
    void unmarkedFailureIsUnchanged() {
        AssertionError failure = new AssertionError("wrong");

        assertThatThrownBy(() -> intercept("unmarked", () -> {
            throw failure;
        })).isSameAs(failure);
        assertThatCode(() -> intercept("unmarked", () -> null)).doesNotThrowAnyException();
    }

    private static void assertMismatch(String method, Throwable failure) {
        assertThatThrownBy(() -> intercept(method, () -> {
            throw failure;
        })).isInstanceOf(AssertionError.class).hasMessageContaining("does not match @KnownDefect").hasCause(failure);
    }

    private static QueryExecutionException serverError(String message) {
        return new QueryExecutionException("failed", new SQLException(message), new RenderedQuery("SELECT 1", List.of()));
    }

    private static void intercept(String methodName, Invocation<Void> invocation) throws Throwable {
        Method method = Examples.class.getDeclaredMethod(methodName);
        new KnownDefectExtension().interceptTestMethod(
            invocation,
            contextOf(method),
            null
        );
    }

    /** The extension only calls {@code getExecutable}. */
    @SuppressWarnings("unchecked")
    private static ReflectiveInvocationContext<Method> contextOf(Method method) {
        return (ReflectiveInvocationContext<Method>) Proxy.newProxyInstance(
            KnownDefectExtensionTest.class.getClassLoader(),
            new Class<?>[]{ReflectiveInvocationContext.class},
            (proxy, called, arguments) -> method
        );
    }

    private static final class Examples {

        @KnownDefect(code = 62, message = "Syntax error", reason = "example")
        void rejected() {
        }

        @KnownDefect(message = "[[1]]", reason = "example")
        void wrongRows() {
        }

        void unmarked() {
        }
    }
}

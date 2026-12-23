package io.github.heonny.clickhousedsl.servertest.support;

import io.github.heonny.clickhousedsl.executor.QueryExecutionException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.jupiter.api.extension.TestWatcher;
import org.opentest4j.TestAbortedException;

final class KnownDefectExtension implements InvocationInterceptor, TestWatcher {

    @Override
    public void interceptTestMethod(
        Invocation<Void> invocation,
        ReflectiveInvocationContext<Method> invocationContext,
        ExtensionContext extensionContext
    ) throws Throwable {
        KnownDefect defect = invocationContext.getExecutable().getAnnotation(KnownDefect.class);
        if (defect == null) {
            invocation.proceed();
            return;
        }
        try {
            invocation.proceed();
        } catch (Throwable failure) {
            requireRecordedFailure(defect, failure);
            throw new TestAbortedException(describe(defect), failure);
        }
        throw new AssertionError("This test passes now. Remove @KnownDefect: " + describe(defect));
    }

    @Override
    public void interceptTestTemplateMethod(
        Invocation<Void> invocation,
        ReflectiveInvocationContext<Method> invocationContext,
        ExtensionContext extensionContext
    ) throws Throwable {
        interceptTestMethod(invocation, invocationContext, extensionContext);
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        String test = context.getRequiredTestClass().getSimpleName() + "." + context.getDisplayName();
        System.out.println("KNOWN DEFECT " + test + ": " + cause.getMessage());
    }

    private static void requireRecordedFailure(KnownDefect defect, Throwable failure) {
        List<Throwable> chain = causalChain(failure);
        boolean rejectedByServer = chain.stream().anyMatch(QueryExecutionException.class::isInstance);
        boolean expectsServerError = defect.code() != KnownDefect.NO_SERVER_ERROR;
        boolean codeMatches = !expectsServerError || contains(chain, "Code: " + defect.code() + ".");
        if (rejectedByServer != expectsServerError || !codeMatches || !contains(chain, defect.message())) {
            throw new AssertionError("The failure does not match @KnownDefect: " + describe(defect), failure);
        }
    }

    private static List<Throwable> causalChain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable current = failure; current != null && !chain.contains(current); current = current.getCause()) {
            chain.add(current);
        }
        return chain;
    }

    private static boolean contains(List<Throwable> chain, String text) {
        return chain.stream().anyMatch(throwable -> String.valueOf(throwable.getMessage()).contains(text));
    }

    private static String describe(KnownDefect defect) {
        String code = defect.code() == KnownDefect.NO_SERVER_ERROR ? "no server error" : "Code " + defect.code();
        return defect.reason() + " [" + code + ": " + defect.message().replace("\n", "\\n") + "]";
    }
}

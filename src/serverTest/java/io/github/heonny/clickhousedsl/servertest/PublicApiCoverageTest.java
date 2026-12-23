package io.github.heonny.clickhousedsl.servertest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Fails when a public method or constructor that builds or renders queries is not used by a server test
 * that asserts rows.
 *
 * <p>Every public type of the {@code api} and {@code model} packages is checked unless
 * {@link #NOT_QUERY_BUILDING} gives a reason. A call counts only when it is reachable from a test method
 * that also compares rows from the server, see {@link AssertedCalls}. This does not prove that the
 * asserted rows depend on the call. Operators passed as text are covered by
 * {@code ExpressionConstructorServerTest}.
 */
class PublicApiCoverageTest {

    private static final Map<String, String> NOT_QUERY_BUILDING = Map.ofEntries(
        Map.entry("Expressions", "ClickHouseDsl exposes its factories"),
        Map.entry("TypedNumberExpression", "ClickHouseDsl exposes its factories"),
        Map.entry("Identifier", "validates names, and Table, Column and alias methods use it"),
        Map.entry("Query", "the immutable result of the builder"),
        Map.entry("RenderContext", "collects parameters while rendering"),
        Map.entry("RenderedQuery", "the rendering result"),
        Map.entry("WithClause", "created by ClickHouseDsl.with"),
        Map.entry("Join", "created by the JOIN steps"),
        Map.entry("SetOperation", "created by the UNION steps"),
        Map.entry("ExecutionMetrics", "holds execution statistics"),
        Map.entry("QueryExecutionReport", "holds execution statistics")
    );

    /** Methods that read a building block instead of creating one. */
    private static final Set<String> ACCESSORS = Set.of(
        "type", "valueType", "elementType", "render", "aggregate", "left", "right", "name", "alias", "value", "delegate",
        "expression", "direction", "windowSpec", "sql", "values", "valueOf", "finalModifier", "renderReference", "renderFromClause",
        "equals", "hashCode", "toString", "WindowSpec.partitionBy()", "WindowSpec.orderBy()", "FunctionExpression.arguments()", "FunctionExpression.parameters()",
        "AggregateStateExpression.arguments()", "WindowFunctionExpression.arguments()"
    );

    /** {@code ExplainServerTest} checks the plan text of these, because a plan has no fixed rows. */
    private static final Set<String> EXPLAIN = Set.of(
        "ClickHouseDsl.explain(ExplainType, Query)", "ClickHouseDsl.analyze(ExplainType, String)",
        "ClickHouseDsl.renderValidatedExplain(ExplainQuery)", "ClickHouseDsl.renderValidatedExplainQuery(ExplainQuery)"
    );

    @Test
    void everyPublicMemberIsUsedByAServerTestThatAssertsRows() throws Exception {
        Set<String> called = AssertedCalls.in(PublicApiCoverageTest.class);
        List<String> uncalled = publicTypes()
            .filter(type -> !NOT_QUERY_BUILDING.containsKey(type.getSimpleName()))
            .flatMap(PublicApiCoverageTest::publicMembers)
            .map(AssertedCalls::describe)
            .filter(member -> !called.contains(member) && !EXPLAIN.contains(member))
            .sorted()
            .toList();

        assertThat(uncalled).as("public members without a server test that asserts rows").isEmpty();
    }

    @Test
    void everyExemptedTypeExists() throws Exception {
        assertThat(publicTypes().map(Class::getSimpleName)).containsAll(NOT_QUERY_BUILDING.keySet());
    }

    private static Stream<Executable> publicMembers(Class<?> type) {
        List<Executable> members = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            boolean accessor = ACCESSORS.contains(method.getName()) || ACCESSORS.contains(AssertedCalls.describe(method));
            if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic() && !accessor) {
                members.add(method);
            }
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (Modifier.isPublic(constructor.getModifiers())) {
                members.add(constructor);
            }
        }
        return members.stream();
    }

    private static Stream<Class<?>> publicTypes() throws IOException, URISyntaxException {
        Path classes = Path.of(ClickHouseDsl.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Class<?>> types = new ArrayList<>();
        for (String packageName : List.of("api", "model")) {
            try (Stream<Path> files = Files.list(classes.resolve("io/github/heonny/clickhousedsl/" + packageName))) {
                for (Path file : files.collect(Collectors.toList())) {
                    String name = file.getFileName().toString();
                    if (name.endsWith(".class")) {
                        types.add(load("io.github.heonny.clickhousedsl." + packageName + "." + name.replace(".class", "")));
                    }
                }
            }
        }
        return types.stream().filter(PublicApiCoverageTest::isPublic);
    }

    private static boolean isPublic(Class<?> type) {
        boolean visible = Modifier.isPublic(type.getModifiers());
        return visible && (type.getDeclaringClass() == null || isPublic(type.getDeclaringClass()));
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, PublicApiCoverageTest.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

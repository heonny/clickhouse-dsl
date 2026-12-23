package io.github.heonny.clickhousedsl.servertest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl;
import io.github.heonny.clickhousedsl.model.AggregateExpression;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.ComparisonExpression;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.LogicalExpression;
import io.github.heonny.clickhousedsl.model.ReferenceExpression;
import io.github.heonny.clickhousedsl.model.Setting;
import io.github.heonny.clickhousedsl.model.Table;
import io.github.heonny.clickhousedsl.model.WindowSpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Fails when no server test calls a public method that builds or renders queries.
 *
 * <p>{@code Expressions} is left out because {@link ClickHouseDsl} exposes its factories.
 */
class PublicApiCoverageTest {

    private static final List<Class<?>> BUILDING_BLOCKS = List.of(
        Table.class, Column.class, Expression.class, ReferenceExpression.class, AggregateExpression.class,
        ComparisonExpression.class, LogicalExpression.class, WindowSpec.class, Setting.class
    );

    /** Methods that read a building block instead of creating one. */
    private static final Set<String> ACCESSORS = Set.of(
        "type", "render", "aggregate", "left", "right", "name", "alias", "value", "finalModifier",
        "renderReference", "renderFromClause", "equals", "hashCode", "WindowSpec.partitionBy()", "WindowSpec.orderBy()"
    );

    @Test
    void everyPublicMethodIsCalledByAServerTest() throws Exception {
        Set<String> called = calledMethods();
        List<String> uncalled = Stream.concat(
                Stream.concat(Stream.of(ClickHouseDsl.class), Arrays.stream(ClickHouseDsl.class.getDeclaredClasses())),
                BUILDING_BLOCKS.stream()
            )
            .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
            .filter(method -> Modifier.isPublic(method.getModifiers()) && !method.isSynthetic())
            .filter(method -> !ACCESSORS.contains(method.getName()) && !ACCESSORS.contains(describe(method)))
            .map(PublicApiCoverageTest::describe)
            .filter(method -> !called.contains(method))
            .toList();

        assertThat(uncalled).as("public methods without a server test").isEmpty();
    }

    private static Set<String> calledMethods() throws IOException, URISyntaxException {
        Path testClasses = Path.of(PublicApiCoverageTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> files = Files.walk(testClasses)) {
            return files.filter(file -> file.toString().endsWith(".class"))
                .flatMap(PublicApiCoverageTest::invocations)
                .filter(invocation -> invocation.owner().asInternalName().startsWith("io/github/heonny/clickhousedsl/"))
                .map(PublicApiCoverageTest::describe)
                .collect(Collectors.toSet());
        }
    }

    private static Stream<InvokeInstruction> invocations(Path classFile) {
        try {
            return ClassFile.of().parse(classFile).methods().stream()
                .flatMap(method -> method.code().stream())
                .flatMap(code -> code.elementStream())
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String describe(InvokeInstruction invocation) {
        String name = invocation.name().stringValue();
        try {
            ClassLoader loader = PublicApiCoverageTest.class.getClassLoader();
            Class<?> owner = Class.forName(invocation.owner().asInternalName().replace('/', '.'), false, loader);
            Class<?>[] parameters = MethodType.fromMethodDescriptorString(invocation.type().stringValue(), loader).parameterArray();
            return Arrays.stream(owner.getMethods())
                .filter(method -> method.getName().equals(name) && Arrays.equals(method.getParameterTypes(), parameters))
                .findFirst()
                .map(PublicApiCoverageTest::describe)
                .orElse(name);
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String describe(Method method) {
        String parameters = Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName).collect(Collectors.joining(", "));
        return method.getDeclaringClass().getSimpleName() + "." + method.getName() + "(" + parameters + ")";
    }
}

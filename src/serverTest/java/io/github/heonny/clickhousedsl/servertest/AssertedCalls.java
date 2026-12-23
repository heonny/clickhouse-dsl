package io.github.heonny.clickhousedsl.servertest;

import io.github.heonny.clickhousedsl.servertest.support.TestDatabase;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.invoke.MethodType;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Finds the library members that server tests use to build a query whose rows they compare.
 *
 * <p>Follows calls, method references, lambdas, static fields and {@code @MethodSource} from each test
 * method through the compiled test classes.
 */
final class AssertedCalls {

    private static final String LIBRARY = "io/github/heonny/clickhousedsl/";
    private static final String DATABASE = TestDatabase.class.getName().replace('.', '/');

    private final Map<String, Set<String>> callsByMethod = new HashMap<>();
    private final Set<String> members = new HashSet<>();

    private AssertedCalls() {
    }

    static Set<String> in(Class<?> testClass) throws IOException, URISyntaxException {
        Path classes = Path.of(testClass.getProtectionDomain().getCodeSource().getLocation().toURI());
        AssertedCalls calls = new AssertedCalls();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(classes)) {
            files = walk.filter(file -> file.toString().endsWith(".class")).toList();
        }
        for (Path file : files) {
            calls.index(ClassFile.of().parse(file));
        }
        for (Path file : files) {
            String name = classes.relativize(file).toString().replace(".class", "").replace('/', '.').replace('\\', '.');
            for (Method method : load(name).getDeclaredMethods()) {
                calls.collect(method);
            }
        }
        return calls.members;
    }

    static String describe(Executable member) {
        String parameters = Arrays.stream(member.getParameterTypes()).map(Class::getSimpleName).collect(Collectors.joining(", "));
        String name = member instanceof Method ? member.getName() : "new";
        return member.getDeclaringClass().getSimpleName() + "." + name + "(" + parameters + ")";
    }

    private void index(ClassModel type) {
        String owner = type.thisClass().asInternalName();
        for (MethodModel method : type.methods()) {
            Set<String> calls = callsByMethod.computeIfAbsent(
                key(owner, method.methodName().stringValue(), method.methodType().stringValue()), ignored -> new HashSet<>());
            method.code().ifPresent(code -> code.forEach(element -> addCall(element, calls)));
        }
    }

    private static void addCall(CodeElement element, Set<String> calls) {
        if (element instanceof InvokeInstruction call) {
            calls.add(key(call.owner().asInternalName(), call.name().stringValue(), call.type().stringValue()));
        } else if (element instanceof FieldInstruction field) {
            calls.add(key(field.owner().asInternalName(), "<clinit>", "()V"));
        } else if (element instanceof InvokeDynamicInstruction dynamic) {
            for (ConstantDesc argument : dynamic.bootstrapArgs()) {
                if (argument instanceof DirectMethodHandleDesc handle) {
                    String owner = handle.owner().descriptorString();
                    calls.add(key(owner.substring(1, owner.length() - 1), handle.methodName(), handle.lookupDescriptor()));
                }
            }
        }
    }

    private void collect(Method test) {
        if (!test.isAnnotationPresent(Test.class) && !test.isAnnotationPresent(ParameterizedTest.class)) {
            return;
        }
        String owner = test.getDeclaringClass().getName().replace('.', '/');
        Deque<String> pending = new ArrayDeque<>();
        pending.add(key(owner, test.getName(), descriptor(test)));
        MethodSource source = test.getAnnotation(MethodSource.class);
        for (Method candidate : test.getDeclaringClass().getDeclaredMethods()) {
            if (source != null && Arrays.asList(source.value()).contains(candidate.getName())) {
                pending.add(key(owner, candidate.getName(), descriptor(candidate)));
            }
        }
        Set<String> reached = new HashSet<>();
        while (!pending.isEmpty()) {
            String method = pending.remove();
            // The helper itself renders and runs queries. Its own calls are not evidence about the test.
            if (reached.add(method) && !method.startsWith(DATABASE)) {
                pending.addAll(callsByMethod.getOrDefault(method, Set.of()));
            }
        }
        if (reached.stream().anyMatch(AssertedCalls::comparesRows)) {
            reached.stream().filter(method -> method.startsWith(LIBRARY)).flatMap(AssertedCalls::member).forEach(members::add);
        }
    }

    private static boolean comparesRows(String method) {
        return method.startsWith(DATABASE + " assertRows") || method.startsWith(DATABASE + " assertRowsInOrder");
    }

    private static Stream<String> member(String key) {
        String[] parts = key.split(" ");
        Class<?> owner = load(parts[0].replace('/', '.'));
        if (parts[1].equals("<clinit>")) {
            return Stream.empty();
        }
        Class<?>[] parameters = MethodType.fromMethodDescriptorString(parts[2], AssertedCalls.class.getClassLoader()).parameterArray();
        Stream<? extends Executable> candidates = parts[1].equals("<init>")
            ? Arrays.stream(owner.getConstructors())
            : Arrays.stream(owner.getMethods()).filter(method -> method.getName().equals(parts[1]));
        return candidates.filter(member -> Arrays.equals(member.getParameterTypes(), parameters)).map(AssertedCalls::describe);
    }

    private static String descriptor(Method method) {
        return MethodType.methodType(method.getReturnType(), method.getParameterTypes()).toMethodDescriptorString();
    }

    private static String key(String owner, String name, String descriptor) {
        return owner + " " + name + " " + descriptor;
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, AssertedCalls.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

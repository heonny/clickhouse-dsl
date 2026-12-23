package io.github.heonny.clickhousedsl.servertest.support;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sql.DataSource;
import javax.tools.ToolProvider;

/** Compiles and runs the Java blocks of a Markdown file as they are written there. */
public final class DocumentationSnippets {

    private static final Pattern JAVA_BLOCK = Pattern.compile("```java\\R(.*?)```", Pattern.DOTALL);

    private DocumentationSnippets() {
    }

    public static List<String> in(String markdownFile) {
        try {
            return JAVA_BLOCK.matcher(Files.readString(Path.of(markdownFile))).results().map(match -> match.group(1)).toList();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /**
     * Runs a snippet as a method body.
     *
     * @param declarations declares the names that the documentation leaves to the reader. It can use
     *     {@code dataSource}.
     * @param result expression that is evaluated after the snippet
     */
    public static Object run(String snippet, String declarations, String result, DataSource dataSource) throws Exception {
        List<String> lines = snippet.lines().toList();
        String imports = String.join("\n", lines.stream().filter(line -> line.startsWith("import ")).toList());
        String body = String.join("\n", lines.stream().filter(line -> !line.startsWith("import ")).toList());
        String source = """
            import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;
            import io.github.heonny.clickhousedsl.model.*;
            %s
            public class Snippet {
                public static Object run(javax.sql.DataSource dataSource) throws Exception {
                    %s
                    %s
                    return %s;
                }
            }
            """.formatted(imports, declarations, body, result);
        Path directory = Files.createTempDirectory("snippet");
        try {
            compile(source, directory);
            return load(directory, dataSource);
        } finally {
            delete(directory);
        }
    }

    private static Object load(Path directory, DataSource dataSource) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, DocumentationSnippets.class.getClassLoader())) {
            return loader.loadClass("Snippet").getMethod("run", DataSource.class).invoke(null, dataSource);
        } catch (InvocationTargetException exception) {
            throw exception.getCause() instanceof Exception cause ? cause : exception;
        }
    }

    private static void delete(Path directory) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }

    private static void compile(String source, Path directory) throws IOException {
        Path file = Files.writeString(directory.resolve("Snippet.java"), source);
        StringWriter diagnostics = new StringWriter();
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            List<String> options = List.of("-d", directory.toString(), "-cp", System.getProperty("java.class.path"), "-proc:none");
            boolean compiled = compiler.getTask(diagnostics, files, null, options, null, files.getJavaFileObjects(file)).call();
            if (!compiled) {
                throw new AssertionError("Documentation snippet does not compile:\n" + diagnostics + "\n" + source);
            }
        }
    }
}

package no.sikt.graphitron.rewrite.test.compile;

import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Test-only harness that compiles emitted JavaPoet {@link TypeSpec}s in-process and hands back a
 * class loader over the resulting bytecode, so a {@code @UnitTier} test can instantiate and drive
 * the <em>real emitted bytes</em> rather than assert on their source string.
 *
 * <p>Emitted runtime classes live only in the consumer's output package, never in a shipped
 * graphitron artifact, so exercising their behaviour in this module's unit tier requires compiling
 * and loading the {@code TypeSpec}s. The
 * {@link no.sikt.graphitron.rewrite.compile.IncrementalCompileEngine} compiles-and-byte-compares
 * but never loads-and-invokes, so this is a separate, deliberately minimal, test-scoped seam.
 *
 * <p>The compile class path is harvested from {@code java.class.path}, so jOOQ, graphql-java, and
 * the JDK resolve exactly as in the reactor build. The loader is parented to this class's loader so
 * emitted references to library types resolve against the same instances the test sees; only the
 * freshly compiled {@code .class} files come from the temp output dir. {@link #close()} closes the
 * loader and deletes the temp tree; use try-with-resources.
 */
public final class EmittedCodeHarness implements AutoCloseable {

    private final Path outputDir;
    private final URLClassLoader classLoader;

    private EmittedCodeHarness(Path outputDir, URLClassLoader classLoader) {
        this.outputDir = outputDir;
        this.classLoader = classLoader;
    }

    /**
     * Compiles the given emitted units and returns a harness that can load them.
     *
     * @param units fully-qualified class name to its emitted {@link TypeSpec}; every unit named by a
     *              cross-reference in the set must itself be in the set (javac resolves siblings from
     *              source in one round)
     */
    public static EmittedCodeHarness compile(Map<String, TypeSpec> units) {
        return compile(fileManager -> renderSources(units));
    }

    /**
     * Compiles the source files a run wrote and returns a harness that can load them, for a test
     * that drives what {@code generate} put on disk rather than a unit it rendered itself.
     *
     * @param files every {@code .java} file the classes under test reference, on the terms of
     *              {@link #compile(Map)}
     */
    public static EmittedCodeHarness compileFiles(List<Path> files) {
        return compile(sourcesAt(files), List.of("-proc:none"));
    }

    /**
     * {@link #compile(Map)} on the terms a consumer compiles generated sources on: Java 17, every
     * lint category, and a warning an error. What compiles here compiles in
     * {@code graphitron-sakila-example}'s release-17 build, so an emitter whose output needs a
     * suppression it does not carry, or a construct newer than 17, fails at its own test.
     */
    public static EmittedCodeHarness compileStrictly(Map<String, TypeSpec> units) {
        return compile(fileManager -> renderSources(units), STRICT);
    }

    /** The options a consumer compiles generated sources with, which the strict forms use. */
    private static final List<String> STRICT = List.of("-proc:none", "--release", "17", "-Xlint:all", "-Werror");

    /** {@link #compileStrictly} for the source files a run wrote, on {@link #compileFiles}' terms. */
    public static EmittedCodeHarness compileFilesStrictly(List<Path> files) {
        return compile(sourcesAt(files), STRICT);
    }

    private static Function<StandardJavaFileManager, List<JavaFileObject>> sourcesAt(List<Path> files) {
        return fileManager -> {
            var sources = new ArrayList<JavaFileObject>();
            fileManager.getJavaFileObjectsFromPaths(files).forEach(sources::add);
            return sources;
        };
    }

    private static EmittedCodeHarness compile(
            Function<StandardJavaFileManager, List<JavaFileObject>> sourcesOf) {
        return compile(sourcesOf, List.of("-proc:none"));
    }

    private static EmittedCodeHarness compile(
            Function<StandardJavaFileManager, List<JavaFileObject>> sourcesOf, List<String> options) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException(
                "No system Java compiler available; EmittedCodeHarness needs a JDK, not a JRE");
        }
        Path outputDir;
        try {
            outputDir = Files.createTempDirectory("graphitron-emitted-");
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create temp output dir", e);
        }

        var collector = new DiagnosticCollector<JavaFileObject>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(collector, null, null)) {
            fileManager.setLocation(StandardLocation.CLASS_OUTPUT, List.of(outputDir.toFile()));
            List<File> classpath = new ArrayList<>();
            for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
                if (!entry.isBlank()) {
                    classpath.add(new File(entry));
                }
            }
            fileManager.setLocation(StandardLocation.CLASS_PATH, classpath);

            List<JavaFileObject> sources = sourcesOf.apply(fileManager);
            JavaCompiler.CompilationTask task = compiler.getTask(
                null, fileManager, collector, options, null, sources);
            boolean success = task.call();
            if (!success) {
                throw new IllegalStateException(
                    "Emitted code failed to compile:\n" + formatDiagnostics(collector));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Compile of emitted code failed", e);
        }

        try {
            var loader = new URLClassLoader(
                new URL[]{outputDir.toUri().toURL()}, EmittedCodeHarness.class.getClassLoader());
            return new EmittedCodeHarness(outputDir, loader);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not open class loader over emitted output", e);
        }
    }

    /** Loads a compiled emitted class by its fully-qualified name. */
    public Class<?> load(String fqcn) {
        try {
            return Class.forName(fqcn, true, classLoader);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Emitted class not found after compile: " + fqcn, e);
        }
    }

    /**
     * The methods an emitted class declares, by name, each made accessible: a test picks the one it
     * drives by the name the emitter gave it.
     *
     * <p>Reflection hands declared methods back in no specified order, and in practice the order
     * shifts with whatever the JVM did before the class loaded, down to the size of its environment.
     * A pick that two methods could satisfy, such as one by parameter count that also matches the
     * synthetic method behind a lambda, then passes in one run and fails in the next with nothing in
     * the source changed. Synthetic methods are left out, since no emitter names them, and so is a
     * name the class declares more than once, which no name alone picks; {@link #method} says so.
     */
    public Map<String, Method> methods(String fqcn) {
        var out = new LinkedHashMap<String, Method>();
        var overloaded = new java.util.HashSet<String>();
        for (Method m : load(fqcn).getDeclaredMethods()) {
            if (m.isSynthetic()) continue;
            m.setAccessible(true);
            if (out.putIfAbsent(m.getName(), m) != null) overloaded.add(m.getName());
        }
        out.keySet().removeAll(overloaded);
        return java.util.Collections.unmodifiableMap(out);
    }

    /** The one method named {@code name} that {@code fqcn} declares, on {@link #methods}' terms. */
    public Method method(String fqcn, String name) {
        Method m = methods(fqcn).get(name);
        if (m != null) return m;
        long declared = java.util.Arrays.stream(load(fqcn).getDeclaredMethods())
            .filter(d -> !d.isSynthetic() && d.getName().equals(name)).count();
        throw new IllegalStateException(declared == 0
            ? fqcn + " declares no method " + name
            : fqcn + " declares " + declared + " methods named " + name + "; a name alone picks none of them");
    }

    /** The loader over the compiled emitted bytecode, parented to the test's own loader. */
    public ClassLoader classLoader() {
        return classLoader;
    }

    private static List<JavaFileObject> renderSources(Map<String, TypeSpec> units) {
        List<JavaFileObject> out = new ArrayList<>();
        for (var entry : units.entrySet()) {
            String fqcn = entry.getKey();
            int lastDot = fqcn.lastIndexOf('.');
            String packageName = lastDot < 0 ? "" : fqcn.substring(0, lastDot);
            out.add(JavaFile.builder(packageName, entry.getValue()).indent("    ").build().toJavaFileObject());
        }
        return out;
    }

    private static String formatDiagnostics(DiagnosticCollector<JavaFileObject> collector) {
        return collector.getDiagnostics().stream()
            // A deprecation or unchecked warning is a mandatory one, which a strict compile fails on
            // as surely as on any other; leaving it out reported a failure without its cause.
            .filter(d -> d.getKind() == Diagnostic.Kind.ERROR || d.getKind() == Diagnostic.Kind.WARNING
                || d.getKind() == Diagnostic.Kind.MANDATORY_WARNING)
            .map(Object::toString)
            .collect(Collectors.joining("\n"));
    }

    @Override
    public void close() {
        try {
            classLoader.close();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not close emitted-code class loader", e);
        }
        if (Files.isDirectory(outputDir)) {
            try (Stream<Path> paths = Files.walk(outputDir)) {
                paths.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException e) {
                            throw new UncheckedIOException("Could not delete " + p, e);
                        }
                    });
            } catch (IOException e) {
                throw new UncheckedIOException("Could not clean temp output dir " + outputDir, e);
            }
        }
    }
}

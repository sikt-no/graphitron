package no.sikt.graphitron.model;

import no.sikt.graphitron.model.capture.code.StaleModuleDefects;
import no.sikt.graphitron.model.capture.java.JavaSourceFacts;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.config.WorkspaceModule;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.GraphitronStore;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.sources.SourceWalker;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactStores;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_DETAIL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_MODULE_DEFECT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which workspace modules a run read stale, as the stale-modules stage stores them: one read from an
 * installed copy for want of output, and one whose own output is older than its newest source. A
 * module compiled since its last edit is not one.
 *
 * <p>Each module is a real one on disk, its sources and its compiled class dated by the file times a
 * build and an editor leave, and each case reaches the store the way a run does: a capture reads the
 * classpath and runs the stage, and a source walk measures the modules' sources and runs it again,
 * as a dev session's source refresh does.
 */
class StaleModuleTest {

    private static final LocalDateTime EARLIER = LocalDateTime.of(2026, 7, 23, 9, 0);
    private static final LocalDateTime LATER = LocalDateTime.of(2026, 10, 5, 9, 0);
    private static final LocalDateTime RECOMPILED = LocalDateTime.of(2026, 10, 14, 12, 0);

    /** A schema whose one field has nothing to fetch it with, FIELD_WITHOUT_FETCHER, an error. */
    private static final String SDL = "type Query { film: String }\n";

    @TempDir
    Path tmp;

    @Test
    @DisplayName("modules read stale are stored at capture and at a source refresh, and one compiled since is pruned")
    void theStageStoresTheModulesReadStale() throws IOException {
        var current = module("current", LATER, EARLIER);
        var edited = module("edited", EARLIER, LATER);
        var installed = module("installed", null, EARLIER);
        Path jar = installedJar(installed, EARLIER);
        var classpath = List.of(entry(current.classesDirectory(), current),
            entry(edited.classesDirectory(), edited), entry(jar, installed));
        try (var store = FactStores.inMemory()) {
            DSLContext dsl = store.dsl();
            var graph = CapturedStore.graph(tmp);
            var corpus = corpus();
            GraphitronStore.capture(store, graph, corpus, classpath, null);

            var m = GRAPHITRON_MODULE_DEFECT;
            assertThat(dsl.select(m.COORDINATE, m.CODE).from(m).where(m.GRAPH_NAME.eq(graph.name()))
                .orderBy(m.COORDINATE).fetch(r -> List.of(r.value1(), r.value2())))
                .as("at capture, before any walk has measured a source, only the installed copy")
                .containsExactly(List.of("ex:installed", "MODULE_NO_OUTPUT"));

            refreshSources(dsl, List.of(current, edited, installed));

            assertThat(dsl.select(m.COORDINATE, m.CODE, m.SOURCES_MODIFIED, m.OUTPUT_MODIFIED, m.STAGE)
                .from(m).where(m.GRAPH_NAME.eq(graph.name())).orderBy(m.COORDINATE)
                .fetch(r -> List.of(r.value1(), r.value2(), String.valueOf(r.value3()),
                    String.valueOf(r.value4()), r.value5())))
                .containsExactly(
                    List.of("ex:edited", "MODULE_SOURCES_NEWER", LATER.toString(), EARLIER.toString(),
                        "stale-modules"),
                    List.of("ex:installed", "MODULE_NO_OUTPUT", EARLIER.toString(), EARLIER.toString(),
                        "stale-modules"));
            var g = GRAPHITRON_DEFECT_DETAIL;
            assertThat(dsl.select(g.DETAIL).from(m)
                .join(g).on(g.GRAPH_NAME.eq(m.GRAPH_NAME), g.PLACE.eq(m.PLACE), g.CODE.eq(m.CODE),
                    g.STAGE.eq(m.STAGE))
                .where(m.GRAPH_NAME.eq(graph.name())).orderBy(m.COORDINATE).fetch(g.DETAIL))
                .as("the module, what is old, and the command that compiles it")
                .containsExactly(
                    "ex:edited was last compiled 2026-07-23 09:00 but its sources changed 2026-10-05 09:00;"
                        + " compile it from the reactor root: mvn -pl :edited compile",
                    "ex:installed has no compiled output, so its installed copy from 2026-07-23 09:00 was"
                        + " read in its place; compile it from the reactor root: mvn -pl :installed compile");

            var d = GRAPHITRON_DEFECT;
            assertThat(dsl.select(d.PLACE, d.CODE, d.STAGE).from(d).where(d.GRAPH_NAME.eq(graph.name()))
                .and(d.STAGE.eq("stale-modules")).orderBy(d.PLACE).fetch(r -> List.of(r.value1(), r.value2(), r.value3())))
                .as("the supertype's row above each, at the module's coordinate")
                .containsExactly(
                    List.of("ex:edited", "MODULE_SOURCES_NEWER", "stale-modules"),
                    List.of("ex:installed", "MODULE_NO_OUTPUT", "stale-modules"));

            assertThat(dsl.select(DIAGNOSTIC.SOURCE, DIAGNOSTIC.SEVERITY, DIAGNOSTIC.DEFECT_CODE,
                    DIAGNOSTIC.MESSAGE)
                .from(DIAGNOSTIC).where(DIAGNOSTIC.GRAPH_NAME.eq(graph.name()))
                .and(DIAGNOSTIC.SOURCE.eq("classpath")).orderBy(DIAGNOSTIC.DEFECT_CODE)
                .fetch(r -> List.of(r.value1(), r.value2(), r.value3(), r.value4())))
                .as("one row per module, the code's statement with the module, what is old and the"
                    + " command that compiles it after it")
                .containsExactly(
                    List.of("classpath", "warning", "MODULE_NO_OUTPUT", "A workspace module has no"
                        + " compiled output, so the build read the copy last installed in its place, and"
                        + " anything added to it since reads as not found: compile the module."
                        + " (ex:installed has no compiled output, so its installed copy from 2026-07-23"
                        + " 09:00 was read in its place; compile it from the reactor root: mvn -pl"
                        + " :installed compile)"),
                    List.of("classpath", "warning", "MODULE_SOURCES_NEWER", "A workspace module's"
                        + " sources changed after it was last compiled, so the build read its older"
                        + " classes, and anything added to it since reads as not found: compile the"
                        + " module. (ex:edited was last compiled 2026-07-23 09:00 but its sources"
                        + " changed 2026-10-05 09:00; compile it from the reactor root: mvn -pl :edited"
                        + " compile)"));

            // The edited module compiled again, after its sources changed, and the next capture.
            touch(edited.classesDirectory().resolve("ex/Edited.class"), RECOMPILED);
            GraphitronStore.capture(store, graph, corpus, classpath, null);
            assertThat(dsl.select(m.COORDINATE).from(m).where(m.GRAPH_NAME.eq(graph.name()))
                .fetch(m.COORDINATE))
                .as("a module compiled since is pruned")
                .containsExactly("ex:installed");
            assertThat(dsl.select(d.PLACE).from(d).where(d.GRAPH_NAME.eq(graph.name()))
                .and(d.STAGE.eq("stale-modules")).fetch(d.PLACE))
                .as("and its supertype row with it")
                .containsExactly("ex:installed");
        }
    }

    /**
     * On the entry arm: the schema's field has nothing to fetch it with, an error-severity stored
     * defect. The rejection arm's clause is the same text and is not reached here, its rows being the
     * walk's report, which a capture does not write.
     */
    @Test
    @DisplayName("an error in a graph that read a module stale says the module may be why")
    void anErrorNamesTheStaleModules() throws IOException {
        var installed = module("installed", null, EARLIER);
        Path jar = installedJar(installed, EARLIER);
        try (var store = FactStores.inMemory()) {
            DSLContext dsl = store.dsl();
            var graph = CapturedStore.graph(tmp);
            var corpus = corpus();
            GraphitronStore.capture(store, graph, corpus, List.of(entry(jar, installed)), null);
            assertThat(errors(dsl, graph))
                .as("every error ends by counting the modules read stale")
                .isNotEmpty()
                .allSatisfy(message -> assertThat(message).endsWith(" (1 workspace module was read"
                    + " stale; this may be why. See the stale-module warning or status.)"));

            // The configuration stops naming the module, and the next capture.
            GraphitronStore.capture(store, graph, corpus, List.of(), null);
            assertThat(errors(dsl, graph))
                .as("once no module is read stale an error says only itself")
                .isNotEmpty()
                .noneSatisfy(message -> assertThat(message).contains("read stale"));
        }
    }

    private static List<String> errors(DSLContext dsl, GraphIdentity graph) {
        return dsl.select(DIAGNOSTIC.MESSAGE).from(DIAGNOSTIC)
            .where(DIAGNOSTIC.GRAPH_NAME.eq(graph.name())).and(DIAGNOSTIC.SOURCE.eq("schema"))
            .and(DIAGNOSTIC.SEVERITY.eq("error"))
            .fetch(DIAGNOSTIC.MESSAGE);
    }

    /**
     * What a dev session's source refresh does: one walk of the modules' source roots into the
     * {@code java_} family, then the stale-modules stage for every graph reading those modules.
     */
    private static void refreshSources(DSLContext dsl, List<WorkspaceModule> modules) {
        var roots = modules.stream().map(module -> module.baseDirectory().resolve("src/main/java")).toList();
        var facts = new JavaSourceFacts(dsl);
        facts.register(roots);
        var readAt = facts.beginPass();
        var walk = new SourceWalker().walkFiles(roots);
        facts.refresh(roots, walk, readAt);
        StaleModuleDefects.refresh(dsl, roots);
    }

    private SubjectConfig corpus() throws IOException {
        Path file = tmp.resolve("schema.graphqls");
        Files.writeString(file, SDL);
        return CapturedStore.corpusOf(List.of(file), tmp);
    }

    /**
     * A workspace module under the test's directory: a pom, one source saved at {@code sourcesAt},
     * and, where {@code compiledAt} is given, its class compiled into {@code target/classes} at that
     * time; with none the module has no output.
     */
    private WorkspaceModule module(String name, LocalDateTime compiledAt, LocalDateTime sourcesAt)
            throws IOException {
        var module = WorkspaceModule.conventional("ex:" + name, tmp.resolve(name));
        Files.createDirectories(module.baseDirectory());
        Files.writeString(module.baseDirectory().resolve("pom.xml"), "<project><modelVersion>4.0.0"
            + "</modelVersion><groupId>ex</groupId><artifactId>" + name + "</artifactId><version>1.0-SNAPSHOT"
            + "</version></project>\n");
        Path source = source(module, name);
        if (compiledAt != null) {
            compile(source, module.classesDirectory());
            touch(module.classesDirectory().resolve("ex/" + className(name) + ".class"), compiledAt);
        }
        touch(source, sourcesAt);
        return module;
    }

    /** The copy of {@code module} a repository holds: its class in a jar, the entry dated {@code at}. */
    private Path installedJar(WorkspaceModule module, LocalDateTime at) throws IOException {
        String simple = className(module.baseDirectory().getFileName().toString());
        Path classes = tmp.resolve("installing");
        compile(module.baseDirectory().resolve("src/main/java/ex/" + simple + ".java"), classes);
        Path jar = Files.createDirectories(tmp.resolve("repo"))
            .resolve(module.baseDirectory().getFileName() + "-1.0-SNAPSHOT.jar");
        try (OutputStream out = Files.newOutputStream(jar); var zip = new JarOutputStream(out)) {
            var entry = new JarEntry("ex/" + simple + ".class");
            entry.setTime(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
            zip.putNextEntry(entry);
            zip.write(Files.readAllBytes(classes.resolve("ex/" + simple + ".class")));
            zip.closeEntry();
        }
        return jar;
    }

    private static Path source(WorkspaceModule module, String name) throws IOException {
        Path file = module.baseDirectory().resolve("src/main/java/ex/" + className(name) + ".java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "package ex;\n\npublic class " + className(name) + " {\n}\n");
        return file;
    }

    private static void compile(Path source, Path into) throws IOException {
        Files.createDirectories(into);
        var arguments = new ArrayList<>(List.of("-d", into.toString(), source.toString()));
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new));
        assertThat(status).as("compiling " + source).isZero();
    }

    private static String className(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static void touch(Path file, LocalDateTime at) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(at.atZone(ZoneId.systemDefault()).toInstant()));
    }

    private static ClasspathEntry entry(Path path, WorkspaceModule module) {
        return new ClasspathEntry(path, ClasspathEntry.Origin.REACTOR, module.coordinate(), null,
            ClasspathEntry.Kind.unresolved(path), module);
    }
}

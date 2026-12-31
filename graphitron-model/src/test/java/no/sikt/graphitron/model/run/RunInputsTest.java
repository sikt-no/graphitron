package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.config.DependencyVersions;
import no.sikt.graphitron.model.config.ObservedVersion;
import no.sikt.graphitron.model.config.OutboxConfig;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.config.SessionStateConfig;
import no.sikt.graphitron.model.config.WatchedDependency;
import no.sikt.graphitron.model.config.WorkspaceModule;
import no.sikt.graphitron.model.lint.LintConfig;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

/** What a generating run reads is stamped whole: anything that moves is named, and nothing else is. */
@Isolated("sets the JVM's default locale, which every other class reads")
class RunInputsTest {

    @TempDir
    Path tmp;

    private Path schema;
    private Path classes;
    private Path jar;

    @BeforeEach
    void inputs() throws IOException {
        schema = Files.writeString(tmp.resolve("schema.graphqls"), "type Query { a: Int }");
        classes = Files.createDirectories(tmp.resolve("target/classes"));
        Files.writeString(classes.resolve("A.class"), "first");
        jar = Files.writeString(tmp.resolve("lib.jar"), "jar");
        Files.writeString(tmp.resolve("graphitron.jar"), "graphitron");
    }

    @Test
    void nothingChangedReadsAsTheSame() {
        assertThat(changed(context(), context())).isEmpty();
    }

    @Test
    void eachPartOfTheConfigurationIsNamedWhenItChanges() {
        var changes = new LinkedHashMap<String, RunContext>();
        changes.put("<graphName>", with(Map.of("graphName", "other")));
        changes.put("<outputDirectory>", with(Map.of("outputDirectory", tmp.resolve("elsewhere"))));
        changes.put("the directory of the generated resources", with(Map.of("resources", tmp.resolve("elsewhere"))));
        changes.put("<outputPackage>", with(Map.of("outputPackage", "other")));
        changes.put("<jooqPackage>", with(Map.of("jooqPackage", "other")));
        changes.put("the project's directory", with(Map.of("basedir", tmp.resolve("other"))));
        changes.put("<lint>", context().withLintConfig(new LintConfig(new LinkedHashSet<>(List.of("a")), List.of())));
        changes.put("<sessionState>", context().withSessionStateConfig(
            new SessionStateConfig.Callbacks(Optional.of("X"))));
        changes.put("<tenantColumn>", context().withTenantColumn("tenant"));
        changes.put("<supergraph>", context().withSupergraph("super"));
        changes.put("<maxAllowedPageSize>", context().withMaxAllowedPageSize(OptionalInt.of(5)));
        changes.put("<outbox>", context().withOutboxConfig(OutboxConfig.from("t", null, Map.of("a", "b"), null, null)));
        changes.put("the versions of jOOQ and graphql-java", context().withDependencyVersions(versions(List.of(0, 1))));
        changes.forEach((name, changedTo) -> assertThat(changed(context(), changedTo)).as(name).contains(name));
    }

    @Test
    void theOrderASetOrAMapWasFilledInIsNoChange() {
        assertThat(changed(
                context().withLintConfig(new LintConfig(new LinkedHashSet<>(List.of("a", "b")), List.of()))
                    .withDependencyVersions(versions(List.of(0, 1))),
                context().withLintConfig(new LintConfig(new LinkedHashSet<>(List.of("b", "a")), List.of()))
                    .withDependencyVersions(versions(List.of(1, 0)))))
            .isEmpty();
    }

    /** The plugin copies them out of a set, whose order can differ between JVMs. */
    @Test
    void theOrderOfTheSchemaFileExtensionsIsNoChange() {
        assertThat(changed(with(Map.of("extensions", List.of(".graphqls", ".graphql"))),
            with(Map.of("extensions", List.of(".graphql", ".graphqls"))))).isEmpty();
        assertThat(changed(context(), with(Map.of("extensions", List.of(".graphql"))))).isPresent();
    }

    @Test
    void anEditedSchemaFileIsNamed() throws IOException {
        var before = inputs(context());
        Files.writeString(schema, "type Query { b: Int }");

        assertThat(inputs(context()).changedSince(before)).contains("the schema file " + schema);
    }

    @Test
    void theTagASchemaFileIsConfiguredWithIsAnInput() {
        assertThat(changed(context(), with(Map.of("tag", "internal"))))
            .contains("<schemaInputs>, or the files they match");
    }

    /** A label names no file, so nothing can say that what it stands for is the same. */
    @Test
    void aSchemaThatIsNoFileAlwaysReadsAsChanged() {
        var labelled = with(Map.of("source", SchemaSource.named("inline")));

        assertThat(changed(labelled, labelled)).contains("the schema file inline");
    }

    /**
     * The store reads a rewrite of the same length at the same time as no change. Here that would
     * be stale generated code.
     */
    @Test
    void aClassRewrittenAtTheSameLengthAndTimeIsAChange() throws IOException {
        var before = inputs(context());
        var file = classes.resolve("A.class");
        var time = Files.getLastModifiedTime(file);
        Files.writeString(file, "other");
        Files.setLastModifiedTime(file, time);

        assertThat(inputs(context()).changedSince(before))
            .contains("the classpath entry " + classes);
    }

    @Test
    void anInheritedEntryIsReadToo() throws IOException {
        var before = inputs(context());
        Files.writeString(jar, "raj");

        assertThat(inputs(context()).changedSince(before)).contains("the classpath entry " + jar);
    }

    @Test
    void aClasspathEntryThatIsNotThereIsTheSameUntilItIs() throws IOException {
        Files.delete(classes.resolve("A.class"));
        Files.delete(classes);
        var before = inputs(context());
        assertThat(inputs(context()).changedSince(before)).isEmpty();

        Files.createDirectories(classes);
        assertThat(inputs(context()).changedSince(before))
            .contains("the classpath entry " + classes);
    }

    @Test
    void graphitronsOwnJarsAreInputs() throws IOException {
        var own = Files.writeString(tmp.resolve("graphitron.jar"), "1");
        var jars = List.of(new ClasspathEntry(own, ClasspathEntry.Origin.DECLARED, null));
        var before = RunInputs.of(context(), jars);
        Files.writeString(own, "2");

        assertThat(RunInputs.of(context(), jars).changedSince(before)).contains("graphitron's own " + own);
        assertThat(RunInputs.of(context(), List.of()).changedSince(RunInputs.of(context(), List.of()))).as("no jar named")
            .contains("the jars graphitron runs from");
    }

    /**
     * Where several files extend one type, the oldest file's members come first, so two files that
     * change places generate different code without a byte of either having changed.
     */
    @Test
    void theOrderTheSchemaFilesWereWrittenInIsAnInput() throws IOException {
        var other = Files.writeString(tmp.resolve("other.graphqls"), "extend type Query { b: Int }");
        var both = with(Map.of("also", SchemaSource.file(other)));
        Files.setLastModifiedTime(schema, FileTime.fromMillis(1_000));
        Files.setLastModifiedTime(other, FileTime.fromMillis(2_000));
        var before = inputs(both);

        Files.setLastModifiedTime(other, FileTime.fromMillis(3_000));
        assertThat(inputs(both).changedSince(before)).as("written again, in the same place").isEmpty();

        Files.setLastModifiedTime(schema, FileTime.fromMillis(4_000));
        assertThat(inputs(both).changedSince(before)).contains("the order the schema files were last written in");
    }

    @Test
    void theLocaleIsAnInput() {
        var locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.US);
            var before = inputs(context());
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(inputs(context()).changedSince(before)).contains("the default locale");
        } finally {
            Locale.setDefault(locale);
        }
    }

    /** The inputs of a run by a graphitron that is always the same. */
    private RunInputs inputs(RunContext context) {
        return RunInputs.of(context, List.of(new ClasspathEntry(tmp.resolve("graphitron.jar"),
            ClasspathEntry.Origin.DECLARED, null)));
    }

    private Optional<String> changed(RunContext before, RunContext after) {
        return inputs(after).changedSince(inputs(before));
    }

    private static DependencyVersions versions(List<Integer> order) {
        var observed = new LinkedHashMap<WatchedDependency, List<ObservedVersion>>();
        order.forEach(i -> observed.put(WatchedDependency.values()[i], List.of()));
        return new DependencyVersions(observed, Map.of());
    }

    private RunContext context() {
        return with(Map.of());
    }

    /** The run every case starts from, with the parts named in {@code changed} replaced. */
    @SuppressWarnings("unchecked")
    private RunContext with(Map<String, Object> changed) {
        var module = new WorkspaceModule("ex:m", tmp, classes, tmp.resolve("target"));
        var source = (SchemaSource) changed.getOrDefault("source", SchemaSource.file(schema));
        var recipe = new SchemaRecipe(tmp.resolve("pom.xml"), List.of(SchemaRecipe.Binding.pattern("*.graphqls")),
            (List<String>) changed.getOrDefault("extensions", List.of(".graphqls", ".graphql")));
        var inputs = new ArrayList<SchemaInput>();
        inputs.add(new SchemaInput(source, Optional.ofNullable((String) changed.get("tag")), Optional.empty()));
        if (changed.get("also") instanceof SchemaSource also) {
            inputs.add(new SchemaInput(also, Optional.empty(), Optional.empty()));
        }
        return new RunContext(
            inputs,
            (Path) changed.getOrDefault("basedir", tmp),
            (String) changed.getOrDefault("graphName", "graph"),
            (Path) changed.getOrDefault("outputDirectory", tmp.resolve("out")),
            (Path) changed.getOrDefault("resources", tmp.resolve("resources")),
            (String) changed.getOrDefault("outputPackage", "ex.generated"),
            (String) changed.getOrDefault("jooqPackage", "ex.jooq"),
            List.of(new ClasspathEntry(classes, ClasspathEntry.Origin.PROJECT, null, null,
                    ClasspathEntry.Kind.DIRECTORY, module),
                new ClasspathEntry(jar, ClasspathEntry.Origin.TRANSITIVE, "ex:lib", null,
                    ClasspathEntry.Kind.SNAPSHOT)),
            getClass().getClassLoader(), List.of(), LintConfig.empty(), SessionStateConfig.none(), null, null,
            null, recipe, null, OptionalInt.empty(), OutboxConfig.none());
    }
}

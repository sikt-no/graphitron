package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.config.ClasspathEntry;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.model.Build;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code generate} run again in the module a run has generated for: with nothing changed it shows
 * the last run's warnings and stops, and with anything changed it says what and generates.
 *
 * <p>The module's one table names a node type without its key columns, and the method computing one
 * of its fields is compiled without parameter names. A run warns of both, the first from the catalog
 * and the second from the code.
 *
 * <p>That first run is made once. Each case starts from the module as the run left it, put back where
 * it was made, since the record names the module's files by their whole paths.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GenerateAgainTest {

    private static final String UP_TO_DATE = "Nothing has changed since the last run: the generated code is up to date";

    private static final String JOOQ = PluginRealm.rootsProviding(
        GenerateAgainTest.class.getClassLoader(), PluginRealm.JOOQ_MARKER).get(0).toString();

    @TempDir
    static Path tmp;

    private Path basedir;
    private Path generatedOnce;
    private Path classes;
    private Path schema;
    private Path generated;
    private Path record;
    private Path graphitron;

    @BeforeAll
    void aModuleGeneratedOnce() throws Exception {
        basedir = Files.createDirectory(tmp.resolve("module"));
        generatedOnce = tmp.resolve("generated-once");
        classes = basedir.resolve("target/classes");
        schema = basedir.resolve("schema.graphqls");
        generated = basedir.resolve("target/generated-sources/graphitron/com/example/generated/Graphitron.java");
        record = basedir.resolve("target/graphitron-generate/com.example.generated");
        graphitron = Files.writeString(basedir.resolve("graphitron.jar"), "1");
        writeSchema("a");
        compileModule("1");
        assertThat(run(mojo()).infos).noneMatch(line -> line.startsWith("Generating again") || line.equals(UP_TO_DATE));
        assertThat(generated).exists();
        assertThat(record).exists();
        copy(basedir, generatedOnce);
    }

    @BeforeEach
    void theModuleIsAsThatRunLeftIt() throws IOException {
        try (var files = Files.walk(basedir)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
        copy(generatedOnce, basedir);
    }

    /** Copies the tree {@code from} to {@code to}, its times with it. */
    private static void copy(Path from, Path to) throws IOException {
        try (var files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Files.copy(file, to.resolve(from.relativize(file)), StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    @Test
    void nothingChangedLeavesEverythingAsItIsAndRegistersItWithMaven() throws Exception {
        var written = Files.getLastModifiedTime(generated);
        var recorded = Files.getLastModifiedTime(record);
        var mojo = mojo();

        assertThat(run(mojo).infos).contains(UP_TO_DATE);

        assertThat(Files.getLastModifiedTime(generated)).isEqualTo(written);
        assertThat(Files.getLastModifiedTime(record)).as("a run that is skipped records nothing").isEqualTo(recorded);
        assertThat(mojo.project.getCompileSourceRoots())
            .containsExactly(basedir.resolve("target/generated-sources/graphitron").toString());
        assertThat(mojo.project.getResources()).extracting(resource -> resource.getDirectory())
            .containsExactly(basedir.resolve("target/generated-resources/graphitron").toString());

        assertThat(LastRun.read(record).orElseThrow().warnings())
            .extracting(warning -> warning.message())
            .anySatisfy(message -> assertThat(message).startsWith("Parameter names are not available"))
            .anySatisfy(message -> assertThat(message).isEqualTo("KjerneJooqGenerator metadata on table 'x' is"
                + " malformed: only one of __NODE_TYPE_ID and __NODE_KEY_COLUMNS is declared"));
    }

    @Test
    void aGeneratedFileThatIsNotAsItWasLeftIsPutRight() throws Exception {
        var content = Files.readString(generated);

        Files.writeString(generated, content + "// edited");
        assertThat(run(mojo()).infos).contains("Generating again: the generated " + generated + " was edited");
        assertThat(generated).hasContent(content);

        Files.delete(generated);
        assertThat(run(mojo()).infos).contains("Generating again: the generated " + generated + " is gone");
        assertThat(generated).hasContent(content);

        var added = Files.writeString(generated.resolveSibling("Added.java"), "class Added {}");
        assertThat(run(mojo()).infos).contains("Generating again: " + added + " is not a generated file");
        assertThat(added).doesNotExist();

        assertThat(run(mojo()).infos).contains(UP_TO_DATE);
    }

    @Test
    void whatChangedIsNamed() throws Exception {
        writeSchema("b");
        assertThat(run(mojo()).infos).contains("Generating again: the schema file " + schema + " changed");

        compileModule("2");
        assertThat(run(mojo()).infos).contains("Generating again: the classpath entry " + classes + " changed");

        Files.writeString(graphitron, "2");
        assertThat(run(mojo()).infos).contains("Generating again: graphitron's own " + graphitron + " changed");

        var configured = mojo();
        configured.maxAllowedPageSize = 5;
        assertThat(run(configured).infos).contains("Generating again: <maxAllowedPageSize> changed");
    }

    @Test
    void theSwitchGeneratesAndRecords() throws Exception {
        var forced = mojo();
        forced.force = true;

        assertThat(run(forced).infos).contains("Generating again: graphitron.generate.force is set");
        assertThat(run(mojo()).infos).contains(UP_TO_DATE);
    }

    @Test
    void aFailedRunLeavesNoRecord() throws Exception {
        var valid = Files.readString(schema);
        Files.writeString(schema, valid.replace("compute", "missing"));
        assertThatThrownBy(() -> run(mojo())).isInstanceOf(MojoExecutionException.class);
        assertThat(record).doesNotExist();

        Files.writeString(schema, valid);
        assertThat(run(mojo()).infos).as("the files are there, and nothing vouches for them")
            .doesNotContain(UP_TO_DATE);
    }

    @Test
    void aBuildTheGoalRefusesIsRefusedWithNothingChanged() {
        var oldJooq = mojo();
        oldJooq.project.setArtifacts(Set.of(new DefaultArtifact("org.jooq", "jooq", "3.19.18", "compile", "jar",
            null, new DefaultArtifactHandler("jar"))));
        assertThatThrownBy(() -> run(oldJooq)).hasMessageContaining("org.jooq:jooq 3.20 or later");

        var secondJooq = configured(new Goal() {
            @Override
            RealmEvidence realmEvidence() {
                return new RealmEvidence(PluginRealm.empty(),
                    List.of(basedir.resolve("ours.jar"), basedir.resolve("second.jar")), COMPILED_JOOQ_VERSION);
            }
        });
        assertThatThrownBy(() -> run(secondJooq)).hasMessageContaining("Two jOOQs in the plugin classloader");
    }

    @Test
    void aRecordThatCannotBeReadIsNoRecord() throws Exception {
        Files.writeString(record, "file\tonly");

        assertThat(run(mojo()).infos).doesNotContain(UP_TO_DATE);
        assertThat(run(mojo()).infos).contains(UP_TO_DATE);
    }

    private void writeSchema(String field) throws IOException {
        Files.writeString(schema, """
            type Query {
                xs: [X!]!
            }
            type X @table(name: "x") {
                %s: Int @externalField(reference: {className: "ex.Computed", method: "compute"})
            }
            """.formatted(field));
    }

    /** The module's classes, without {@code -parameters}, as a consumer has them who has not turned it on. */
    private void compileModule(String computed) throws IOException {
        Files.createDirectories(classes);
        var sources = Files.createDirectories(basedir.resolve("java"));
        Files.writeString(sources.resolve("DefaultCatalog.java"), """
            package ex.jooq;
            public class DefaultCatalog extends org.jooq.impl.CatalogImpl {
                public static final DefaultCatalog DEFAULT_CATALOG = new DefaultCatalog();
                private DefaultCatalog() { super(""); }
                @Override public final java.util.List<org.jooq.Schema> getSchemas() { return java.util.List.of(Ex.EX); }
            }
            """);
        Files.writeString(sources.resolve("Ex.java"), """
            package ex.jooq;
            public class Ex extends org.jooq.impl.SchemaImpl {
                public static final Ex EX = new Ex();
                private Ex() { super(org.jooq.impl.DSL.name("ex"), null); }
                @Override public org.jooq.Catalog getCatalog() { return DefaultCatalog.DEFAULT_CATALOG; }
                @Override public final java.util.List<org.jooq.Table<?>> getTables() { return java.util.List.of(X.X); }
            }
            """);
        Files.writeString(sources.resolve("Tables.java"), """
            package ex.jooq;
            public class Tables {
                public static final X X = ex.jooq.X.X;
            }
            """);
        Files.writeString(sources.resolve("X.java"), """
            package ex.jooq;
            public class X extends org.jooq.impl.TableImpl<org.jooq.Record> {
                public static final X X = new X();
                public static final String __NODE_TYPE_ID = "X";
                public final org.jooq.TableField<org.jooq.Record, Integer> ID =
                    createField(org.jooq.impl.DSL.name("id"), org.jooq.impl.SQLDataType.INTEGER.nullable(false), this, "");
                private X() { super(org.jooq.impl.DSL.name("x"), Ex.EX); }
                @Override public org.jooq.UniqueKey<org.jooq.Record> getPrimaryKey() {
                    return org.jooq.impl.Internal.createUniqueKey(this, org.jooq.impl.DSL.name("x_pkey"),
                        new org.jooq.TableField[] { ID }, true);
                }
            }
            """);
        Files.writeString(sources.resolve("Computed.java"), """
            package ex;
            public class Computed {
                public static org.jooq.Field<Integer> compute(ex.jooq.X x) { return org.jooq.impl.DSL.inline(%s); }
            }
            """.formatted(computed));
        var arguments = new ArrayList<>(List.of("--release", "17", "-proc:none", "-nowarn", "-classpath",
            JOOQ, "-d", classes.toString()));
        try (var files = Files.list(sources)) {
            files.map(Path::toString).forEach(arguments::add);
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)))
            .as("the module compiles").isZero();
    }

    private GenerateMojo mojo() {
        return configured(new Goal());
    }

    private GenerateMojo configured(GenerateMojo mojo) {
        var project = new MavenProject() {
            @Override
            public List<String> getCompileClasspathElements() {
                return List.of(classes.toString(), JOOQ);
            }
        };
        project.setFile(basedir.resolve("pom.xml").toFile());
        var build = new Build();
        build.setDirectory(basedir.resolve("target").toString());
        build.setOutputDirectory(classes.toString());
        project.setBuild(build);
        var input = new SchemaInputBinding();
        input.pattern = "schema.graphqls";
        mojo.project = project;
        mojo.schemaInputs = List.of(input);
        mojo.outputPackage = "com.example.generated";
        mojo.jooqPackage = "ex.jooq";
        mojo.outputDirectory = basedir.resolve("target/generated-sources/graphitron").toString();
        return mojo;
    }

    private static InfoLog run(GenerateMojo mojo) throws MojoExecutionException {
        var log = new InfoLog();
        mojo.setLog(log);
        mojo.execute();
        return log;
    }

    /** The goal, which outside Maven has no class realm to name graphitron's jars by. */
    private class Goal extends GenerateMojo {
        @Override
        List<ClasspathEntry> pluginJars() {
            return List.of(new ClasspathEntry(graphitron, ClasspathEntry.Origin.DECLARED, null));
        }
    }

    private static final class InfoLog extends SystemStreamLog {
        private final List<String> infos = new ArrayList<>();

        @Override
        public void info(CharSequence content) {
            infos.add(content.toString());
        }
    }
}

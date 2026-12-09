package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.model.Tables.CODE_SCALAR_CONSTANT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static no.sikt.graphitron.model.test.TestRunContext.JOOQ_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run opens a store, fills it from its own configuration, and closes it.
 *
 * <p>What these pin is the direction. Nothing is parsed before the store is opened and nothing is
 * handed in already read: the caller supplies a configuration and the gatherer finds the files
 * itself, which is what makes the per-file rows possible at all.
 *
 * <p>One store is opened, filled by two runs and closed before any case asserts: a run over four
 * files, the catalog and a classpath, and a run over one file with no compiled code behind it. What
 * each case asks of the store is read while it is open.
 */
class GraphitronStoreTest {

    /** This module's own compiled classes, which every tier has on disk by the time it runs. */
    private static final List<ClasspathEntry> CLASSPATH =
        List.of(ClasspathEntry.project(Path.of("target", "classes")),
            no.sikt.graphitron.model.test.ClasspathCorpus.catalog());

    /** The run over every input. */
    private static final String FULL = "g";

    /** The run with no catalog and no classpath. */
    private static final String BARE = "bare";

    /** What the cases ask of the store, read before it closed. */
    private record Answers(List<String> declared, List<String> filmFields, int filmSources,
                           List<String> filmRefs, List<String> declarationsOfX, int films,
                           int filmTables, int classpathSources, String classpathOrigin,
                           int catalogConstants, int bareDeclarations, List<String> bareCompiledSources) {}

    private static Answers answers;

    @BeforeAll
    static void twoRuns(@TempDir Path tmp) {
        Path full = tmp.resolve(FULL);
        write(full, "film.graphqls", "type Film { title: String }\n");
        write(full, "actor.graphqls", "type Actor { name: String }\n");
        // Two documents declaring one name, which is the corpus a merged registry cannot hold and
        // the reason this gatherer reads the files itself.
        write(full, "first.graphqls", "type X { a: String }\n");
        write(full, "second.graphqls", "type X { b: Int }\n");
        Path bare = tmp.resolve(BARE);
        write(bare, "film.graphqls", "type Film { title: String }\n");
        var config = SubjectConfig.of(new SchemaRecipe(full.resolve("pom.xml"),
            List.of(SchemaRecipe.Binding.pattern("*.graphqls")), List.of("graphqls")),
            JOOQ_PACKAGE);

        try (var store = GraphitronStore.inMemory()) {
            GraphitronStore.capture(store, new GraphIdentity(FULL, full), config, CLASSPATH,
                Thread.currentThread().getContextClassLoader());
            GraphitronStore.capture(store, new GraphIdentity(BARE, bare), configOver(bare),
                List.of(), null);
            answers = read(store.dsl());
        }
    }

    private static Answers read(DSLContext dsl) {
        var t = GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
        var e = GRAPHQL_AST_ENTRY;
        var f = GRAPHQL_AST_FIELD_DEFINITION_ENTRY;
        String classpath = CLASSPATH.getFirst().path().toString();
        return new Answers(
            dsl.select(t.NAME).from(t).where(t.GRAPH_NAME.eq(FULL)).fetch(t.NAME),
            dsl.select(f.NAME).from(f)
                .where(f.GRAPH_NAME.eq(FULL), f.SOURCE_NAME.like("%" + FULL + "/film.graphqls"))
                .fetch(f.NAME),
            dsl.fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME.like("%" + FULL + "/film.graphqls")),
            dsl.selectDistinct(e.SOURCE_REF).from(e)
                .join(t).on(t.GRAPH_NAME.eq(e.GRAPH_NAME), t.SOURCE_NAME.eq(e.SOURCE_NAME),
                    t.SOURCE_LINE.eq(e.SOURCE_LINE), t.SOURCE_COLUMN.eq(e.SOURCE_COLUMN))
                .where(t.GRAPH_NAME.eq(FULL), t.NAME.eq("Film"))
                .fetch(e.SOURCE_REF),
            dsl.select(t.SOURCE_NAME).from(t).where(t.GRAPH_NAME.eq(FULL), t.NAME.eq("X")).fetch(t.SOURCE_NAME),
            dsl.fetchCount(t, t.GRAPH_NAME.eq(FULL).and(t.NAME.eq("Film"))),
            dsl.fetchCount(SQL_TABLE, SQL_TABLE.TABLE_NAME.eq("film")),
            dsl.fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME.eq(classpath)),
            dsl.select(STORE_GRAPH_DEPENDENCY.ORIGIN).from(STORE_GRAPH_DEPENDENCY)
                .where(STORE_GRAPH_DEPENDENCY.GRAPH_NAME.eq(FULL))
                .and(STORE_GRAPH_DEPENDENCY.SOURCE_NAME.eq(classpath))
                .fetchOne(STORE_GRAPH_DEPENDENCY.ORIGIN),
            dsl.fetchCount(CODE_SCALAR_CONSTANT, CODE_SCALAR_CONSTANT.CLASS_NAME.like(JOOQ_PACKAGE + ".%")),
            dsl.fetchCount(t, t.GRAPH_NAME.eq(BARE)),
            dsl.select(STORE_GRAPH_SOURCE.SOURCE_NAME).from(STORE_GRAPH_SOURCE)
                .join(STORE_SOURCE).on(STORE_SOURCE.SOURCE_NAME.eq(STORE_GRAPH_SOURCE.SOURCE_NAME))
                .where(STORE_GRAPH_SOURCE.GRAPH_NAME.eq(BARE),
                    STORE_SOURCE.SOURCE_KIND.in("DIRECTORY", "JAR", "JOOQ_SCHEMA", "PLATFORM"))
                .fetch(STORE_GRAPH_SOURCE.SOURCE_NAME));
    }

    @Test
    @DisplayName("a run opens a store, captures its configured schema into it, and closes it")
    void aRunCapturesItsOwnConfiguration() {
        assertThat(answers.declared())
            .as("both files were found and read, which no caller told the gatherer to do")
            .contains("Film", "Actor");
        assertThat(answers.filmFields())
            .as("and what is inside the braces came with them")
            .containsExactly("title");
    }

    /**
     * The two rows the entries hang their keys on. Asserted because a gatherer that wrote entries
     * without them could not have written entries at all, and one that wrote a source row with no
     * {@code source_ref} would leave every row it wrote looking like a reading the registry does
     * not vouch for.
     */
    @Test
    @DisplayName("the registry row and the graph row are written before the rows that need them")
    void theKeysTheEntriesHangOnAreWritten() {
        assertThat(answers.filmSources()).as("the file is in the source registry").isEqualTo(1);
        assertThat(answers.filmRefs())
            .as("and the twin vouches for the reading")
            .isNotEmpty()
            .allSatisfy(ref -> assertThat(ref).endsWith("film.graphqls"));
    }

    /**
     * Two documents declaring one name, which is the corpus a merged registry cannot hold and the
     * reason this gatherer reads the files itself. Both are rows.
     */
    @Test
    @DisplayName("two files declaring one type are both captured")
    void twoFilesDeclaringOneTypeAreBothCaptured() {
        assertThat(answers.declarationsOfX())
            .as("one row per declaration, the loser of the merge included")
            .hasSize(2);
    }

    /**
     * All three gatherers through one call, and the two ways compiled code is read. The census
     * parses the classpath's bytes; the catalog is queried as a live object, jOOQ building its
     * tables in static initialisers rather than declaring them in the bytes, so it arrives built.
     */
    @Test
    @DisplayName("one call fills the schema, the catalog and the census")
    void oneCallFillsAllThree() {
        assertThat(answers.films()).as("the schema the recipe named").isEqualTo(1);
        assertThat(answers.filmTables()).as("the database the jOOQ package describes").isEqualTo(1);
        // The third input is a classpath whose classes name no scalar constant, so the arm over it
        // admits nothing and says so with an empty partition rather than with silence. What the
        // call did read is the entry, and the configuration says how it reached the run.
        assertThat(answers.classpathSources()).as("and the classpath, read and registered").isEqualTo(1);
        assertThat(answers.classpathOrigin())
            .as("a dependency of the graph, under how it reached the run")
            .isEqualTo("PROJECT");
        assertThat(answers.catalogConstants())
            .as("and nothing from the generated jOOQ package, which the caller excludes").isZero();
    }

    /**
     * A run with no compiled code behind it, which is every run before the consumer's first
     * compile. Absence is per input rather than a mode: no catalog is no catalog rows, no
     * classpath is no census, and the schema is unaffected by either. The store holds the other
     * run's catalog and classpath, so what this graph sees of them is what it claims.
     */
    @Test
    @DisplayName("a run with no catalog and no classpath still captures its schema")
    void aRunWithNoCompiledCodeStillCapturesItsSchema() {
        assertThat(answers.bareDeclarations()).as("the schema still lands").isPositive();
        assertThat(answers.bareCompiledSources())
            .as("no catalog and no classpath claimed, so no catalog or code rows seen")
            .isEmpty();
    }

    private static SubjectConfig configOver(Path baseDir) {
        return SubjectConfig.of(new SchemaRecipe(baseDir.resolve("pom.xml"),
            List.of(SchemaRecipe.Binding.pattern("*.graphqls")), List.of("graphqls")));
    }

    private static void write(Path directory, String name, String sdl) {
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

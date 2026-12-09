package no.sikt.graphitron.model;

import no.sikt.graphitron.model.diagnostics.SchemaParseException;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactDocuments;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.FactStores;
import no.sikt.graphitron.model.test.RelationWrites;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.model.test.TestRunContext;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What went wrong when the documents were read and made into a schema, recorded rather than
 * re-derived: the cases a fact document cannot state. What a reading records is claimed in the
 * documents, each stage's refusal by the defect document that draws it and the sweep by the
 * schema-problem-swept and rewrite-refusal-swept scenarios; what is left here is a reading that
 * stops at the parse, how many statements a reading writes, several graphs in one store, and a
 * binding the documents have no vocabulary for.
 */
class GraphQLSchemaProblemsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * A file the parser rejected. The reading ends at the parse, so the refusal is the one thing it
     * records: neither file is registered or transcribed, the store keeping whatever its last clean
     * reading held, which for a first reading is nothing. A capture that fails at the parse leaves
     * nothing a document could be read from, so it reads into a store of its own.
     */
    @Test
    @DisplayName("a file that will not parse is a problem naming it, and nothing else is read")
    void aFileThatWillNotParseIsRecorded(@TempDir Path tmp) {
        Path ok = write(tmp, "ok.graphqls", "type Query { a: String }\n");
        Path broken = write(tmp, "broken.graphqls", "type Film { title: \n");
        String graph = "problems.parse";

        try (var store = FactStores.inMemory()) {
            DSLContext dsl = store.dsl();
            assertThatThrownBy(() -> CapturedStore.capture(dsl, new GraphIdentity(graph, tmp),
                    CapturedStore.corpusOf(List.of(ok, broken), tmp), null))
                .isInstanceOf(SchemaParseException.class);

            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.SOURCE_NAME,
                    GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS).from(GRAPHQL_SCHEMA_PROBLEM)
                        .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("the parser's refusal, attributed to the file it refused, under graphql-java's "
                    + "own class for it. An unterminated declaration is the base class itself; a "
                    + "document that parses and then does not stop is a subclass, which is why the "
                    + "diagnostic view reads this column rather than spelling one name as a literal")
                .anySatisfy(row -> {
                    assertThat(row.value1()).isEqualTo("PARSE");
                    assertThat(row.value2()).endsWith("broken.graphqls");
                    assertThat(row.value3()).isEqualTo("InvalidSyntaxException");
                });

            assertThat(dsl.fetchCount(STORE_SOURCE,
                    STORE_SOURCE.SOURCE_NAME.eq(broken.toString())))
                .as("the reading stopped before it registered anything")
                .isZero();

            assertThat(dsl.fetchCount(GRAPHQL_AST_TYPE_DECLARATION_ENTRY,
                    GRAPHQL_AST_TYPE_DECLARATION_ENTRY.GRAPH_NAME.eq(graph),
                    GRAPHQL_AST_TYPE_DECLARATION_ENTRY.NAME.eq("Query")))
                .as("nor did its sibling land: a capture that stops at the parse transcribes nothing")
                .isZero();
        }
    }

    /**
     * A problem the corpus no longer raises is deleted and one it raises again as it was is not
     * written: the reading stages its problems and merges them in. The rows each reading leaves are
     * the schema-problem-partly-fixed defect's claims; what no row can state is that the second
     * reading wrote nothing for the problem that stays, so its two shapes are read here into a lent
     * store, the second reading counted.
     */
    @Test
    @DisplayName("a problem that goes is deleted, and one that stays is not written again")
    void aProblemThatStaysIsNotRewritten() {
        FACTS.lend(null, List.of(), lent -> {
            Path folder = lent.directory().resolve("partly-fixed");
            String graph = lent.graphName();
            var p = GRAPHQL_SCHEMA_PROBLEM;

            var first = Scenario.T0;
            writeShape(folder, "shapes/schema-problem-partly-fixed/a-t0", first);
            CapturedStore.captureFolder(lent.dsl(), folder, graph, null, List.of(), SubjectConfig.none(),
                List.of(), first, false);
            assertThat(lent.dsl().fetchCount(p, p.GRAPH_NAME.eq(graph)))
                .as("the control: a problem for each missing type").isEqualTo(2);

            var writes = new RelationWrites("GRAPHQL_SCHEMA_PROBLEM");
            var second = first.plus(Duration.ofMinutes(1));
            writeShape(folder, "shapes/schema-problem-partly-fixed/a-t60", second);
            CapturedStore.captureFolder(writes.counting(lent.dsl()), folder, graph, null, List.of(),
                SubjectConfig.none(), List.of(), second, true);

            assertThat(writes.take())
                .as("what the reading fixing one of two problems wrote")
                .isEqualTo(Map.of("DELETE GRAPHQL_SCHEMA_PROBLEM", 1L));
            return null;
        });
    }

    /**
     * The prune is per graph, so one graph being read says nothing about another's problems. Worth
     * a case of its own because the prune deletes what the stage lacks rather than by key: a delete
     * that forgot its graph predicate would empty every sibling partition and no per-graph claim
     * in a document would see it, a document being one graph.
     */
    @Test
    @DisplayName("reading one graph leaves another graph's problems alone")
    void theSweepDoesNotReachAnotherGraph() {
        var catalog = CatalogInput.of(TestRunContext.of());
        var classpath = ClasspathCorpus.entries();
        FACTS.lend(catalog, classpath, lent -> {
            var dsl = lent.dsl();
            String broken = lent.document("defects/type-reference-missing", "broken", catalog, classpath);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM, GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(broken)))
                .as("the graph with the dangling reference").isEqualTo(1);

            String clean = lent.document("layouts/anchor", "clean", catalog, classpath);

            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM, GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(broken)))
                .as("a clean reading of another graph is not a fix for this one")
                .isEqualTo(1);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM, GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(clean)))
                .as("and the graph that read clean has none of its own").isZero();
            return null;
        });
    }

    /**
     * A source two bindings claim has two answers for its tag, which the attribution refuses. A
     * document's files are each read under one entry, so two bindings over one file are stated
     * here, in a lent store, as a build's recipe states them.
     */
    @Test
    @DisplayName("a source two bindings claim is a rewrite refusal, and the capture completes")
    void aSourceInTwoInputsIsRefused() {
        FACTS.lend(null, List.of(), lent -> {
            var dsl = lent.dsl();
            String graph = lent.graphName();
            Path directory = lent.directory().resolve("two-inputs");
            Path file = write(directory, "claimed.graphqls", "type Query { a: String }\n");
            var config = SubjectConfig.of(new SchemaRecipe(directory.resolve("pom.xml"), List.of(
                SchemaRecipe.Binding.pattern("*.graphqls"),
                SchemaRecipe.Binding.literal(SchemaSource.file(file))), List.of("graphqls")));
            CapturedStore.capture(dsl, new GraphIdentity(graph, directory), config, null);

            var p = GRAPHQL_SCHEMA_PROBLEM;
            assertThat(dsl.select(p.ERROR_CLASS).from(p)
                    .where(p.GRAPH_NAME.eq(graph), p.STAGE.eq("REWRITE")).fetch(p.ERROR_CLASS))
                .as("one refusal, the composition stopping at the first")
                .containsExactly("SourceInTwoInputs");
            assertThat(dsl.select(p.SOURCE_NAME).from(p)
                    .where(p.GRAPH_NAME.eq(graph), p.STAGE.eq("REWRITE"))
                    .fetchOne(p.SOURCE_NAME))
                .as("the row names the source both inputs claim")
                .isEqualTo(SchemaSource.file(file).sourceName());

            var asWritten = SchemaAssembly.of(
                SchemaLoader.parsePerSource(List.of(SchemaSource.file(file))).registry());
            var expected = asWritten.errors().stream()
                .map(error -> error.errorClass() + ": " + error.message())
                .distinct().toList();
            assertThat(dsl.select(p.ERROR_CLASS, p.MESSAGE).from(p)
                    .where(p.GRAPH_NAME.eq(graph), p.STAGE.eq("ASSEMBLY"))
                    .fetch(row -> row.value1() + ": " + row.value2()))
                .as("the assembly judged the corpus as written rather than a composition stopped partway")
                .containsExactlyInAnyOrderElementsOf(expected);
            return null;
        });
    }

    /**
     * A building block's text written into {@code folder} as the one file a reading reads, dated at
     * {@code at} as the scenario engine dates what it renders.
     */
    private static void writeShape(Path folder, String path, Instant at) {
        Path file = write(folder, "schema.graphqls", FactDocuments.buildingBlocks().get(path).sdl());
        try {
            Files.setLastModifiedTime(file, FileTime.from(at));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path write(Path directory, String name, String sdl) {
        try {
            Files.createDirectories(directory);
            return Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

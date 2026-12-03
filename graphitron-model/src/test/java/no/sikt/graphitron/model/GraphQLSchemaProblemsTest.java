package no.sikt.graphitron.model;

import no.sikt.graphitron.model.diagnostics.SchemaParseException;
import no.sikt.graphitron.model.capture.document.GraphQLAssemblyCapture;
import no.sikt.graphitron.model.capture.federation.FederationCapture;
import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLSourceCapture;
import no.sikt.graphitron.model.capture.document.GraphitronAstCapture;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.EntryFamilyFixture;
import no.sikt.graphitron.model.test.TestRunContext;
import no.sikt.graphitron.model.test.RelationWrites;
import org.jooq.DSLContext;
import org.jooq.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TYPE_DECLARATION_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_SCHEMA_PROBLEM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FEDERATION_LINK_IMPORT;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static no.sikt.graphitron.model.test.SeededStore.seedGraph;
import static no.sikt.graphitron.model.test.SeededStore.withSeededStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What went wrong when the documents were read and made into a schema, recorded rather than
 * re-derived.
 *
 * <p>Driven through the document gatherers rather than through the writer, because the claim is that a
 * reading records its own verdict. A case that ran the stages itself would pass over a capture that
 * recorded none of them.
 *
 * <p>One relation for every stage, the stage a column, so each case asserts which stage spoke
 * as well as what it said. Absence is success and is meant to be relied on: a graph that made a
 * schema has no rows here.
 */
class GraphQLSchemaProblemsTest {

    /**
     * The case's own graph, named for its method, so a store several cases capture into holds each
     * case's rows apart; every read below filters to it.
     */
    private final String graph;

    GraphQLSchemaProblemsTest(TestInfo info) {
        graph = "problems." + info.getTestMethod().orElseThrow().getName();
    }

    @Test
    @DisplayName("a corpus that makes a schema records no problem")
    void aCorpusThatBuildsRecordsNothing(@TempDir Path tmp) {
        write(tmp, "ok.graphqls", "type Query { a: String }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)))
                .as("it built, so there is nothing to say").isZero();
        });
    }

    /**
     * A name declared twice is the merge's own complaint, and it arrives in the same relation as
     * everything else.
     */
    @Test
    @DisplayName("a redefinition is a problem, and the entries still hold both declarations")
    void aRedefinitionIsRecorded(@TempDir Path tmp) {
        write(tmp, "first.graphqls", "type Query { a: String }\ntype X { a: String }\n");
        write(tmp, "second.graphqls", "type X { b: Int }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);

            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS,
                    GRAPHQL_SCHEMA_PROBLEM.MESSAGE).from(GRAPHQL_SCHEMA_PROBLEM)
                        .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("graphql-java's own class and sentence, kept verbatim, and the stage that spoke")
                .anySatisfy(row -> {
                    assertThat(row.value1()).isEqualTo("REGISTRY");
                    assertThat(row.value2()).isEqualTo("TypeRedefinitionError");
                    assertThat(row.value3()).contains("tried to redefine existing");
                });

            assertThat(dsl.select(GRAPHQL_AST_TYPE_DECLARATION_ENTRY.SOURCE_NAME)
                    .from(GRAPHQL_AST_TYPE_DECLARATION_ENTRY)
                    .where(GRAPHQL_AST_TYPE_DECLARATION_ENTRY.GRAPH_NAME.eq(graph),
                        GRAPHQL_AST_TYPE_DECLARATION_ENTRY.NAME.eq("X"))
                    .fetch(GRAPHQL_AST_TYPE_DECLARATION_ENTRY.SOURCE_NAME))
                .as("the corpus did not build and both declarations are still captured, which is "
                    + "what a report about the collision reads")
                .hasSize(2);
        });
    }

    /**
     * The build's own checks land here too, which is the half worth having: a reference that does not
     * resolve is one of about thirty things the merge never looks at.
     */
    @Test
    @DisplayName("a build check is a problem in the same relation as a merge complaint")
    void aBuildCheckIsRecordedTheSameWay(@TempDir Path tmp) {
        write(tmp, "dangling.graphqls", "type Query { a: Missing }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS)
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("nothing was declared twice, so only the build could have caught this")
                .anySatisfy(row -> {
                    assertThat(row.value1()).isEqualTo("ASSEMBLY");
                    assertThat(row.value2()).isEqualTo("MissingTypeError");
                });
        });
    }

    /**
     * A file the parser rejected. The reading ends at the parse, so the refusal is the one thing it
     * records: neither file is registered or transcribed, the store keeping whatever its last clean
     * reading held, which for a first reading is nothing.
     */
    @Test
    @DisplayName("a file that will not parse is a problem naming it, and nothing else is read")
    void aFileThatWillNotParseIsRecorded(@TempDir Path tmp) {
        write(tmp, "ok.graphqls", "type Query { a: String }\n");
        Path broken = write(tmp, "broken.graphqls", "type Film { title: \n");

        withSeededStore(graph, dsl -> {
            assertThatThrownBy(() -> read(dsl, tmp)).isInstanceOf(SchemaParseException.class);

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
        });
    }

    @Test
    @DisplayName("a problem the corpus no longer has is swept")
    void aProblemTheCorpusNoLongerHasIsSwept(@TempDir Path tmp) {
        write(tmp, "fixme.graphqls", "type Query { a: Missing }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph))).as("before the fix").isNotZero();

            write(tmp, "fixme.graphqls", "type Query { a: String }\n");
            read(dsl, tmp);

            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)))
                .as("the author fixed it, so the store stops claiming a problem that is over")
                .isZero();
        });
    }

    /**
     * A problem the corpus no longer raises is deleted and one it raises again as it was is not
     * written: the reading stages its problems and merges them in. The problem fixed is the last of
     * its stage, so the one left keeps its ordinal and so its row.
     */
    @Test
    @DisplayName("a problem that goes is deleted, and one that stays is not written again")
    void aProblemThatStaysIsNotRewritten(@TempDir Path tmp) {
        write(tmp, "fixme.graphqls", "type Query { a: Missing b: Gone }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            var p = GRAPHQL_SCHEMA_PROBLEM;
            var before = dsl.selectFrom(p).where(p.GRAPH_NAME.eq(graph)).orderBy(p.STAGE, p.ORDINAL).fetch();
            assertThat(before).as("a problem for each missing type").hasSize(2);
            var last = before.get(1);
            String fixed = last.getMessage().contains("Gone") ? "Gone" : "Missing";

            var writes = new RelationWrites("GRAPHQL_SCHEMA_PROBLEM");
            write(tmp, "fixme.graphqls", "type Query { a: Missing b: Gone }\n".replace(": " + fixed, ": String"));
            read(writes.counting(dsl), tmp);

            assertThat(writes.take())
                .as("what the reading fixing one of two problems wrote")
                .isEqualTo(Map.of("DELETE GRAPHQL_SCHEMA_PROBLEM", 1L));
            assertThat(dsl.selectFrom(p).where(p.GRAPH_NAME.eq(graph)).fetch())
                .as("the problem that stays, as it was").containsExactly(before.get(0));
        });
    }

    /**
     * The prune is per graph, so one graph being read says nothing about another's problems. Worth
     * a case of its own because the prune deletes what the stage lacks rather than by key: a delete
     * that forgot its graph predicate would empty every sibling partition and no per-graph assertion
     * above would see it.
     */
    @Test
    @DisplayName("reading one graph leaves another graph's problems alone")
    void theSweepDoesNotReachAnotherGraph(@TempDir Path tmp) throws IOException {
        Path broken = Files.createDirectories(tmp.resolve("broken"));
        Path clean = Files.createDirectories(tmp.resolve("clean"));
        write(broken, "dangling.graphqls", "type Query { a: Missing }\n");
        write(clean, "ok.graphqls", "type Query { a: String }\n");

        String sibling = graph + ".sibling";
        withSeededStore(graph, dsl -> {
            // The sibling's anchor row, which no document gatherer mints: the graph is the
            // registry row every relation it writes hangs a key on, so ModelCapture writes it and
            // a case reading a second graph states it the way withSeededStore states the first.
            seedGraph(dsl, sibling);
            read(dsl, graph, broken);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)))
                .as("the graph with the dangling reference").isNotZero();

            read(dsl, sibling, clean);

            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)))
                .as("a clean reading of another graph is not a fix for this one")
                .isNotZero();
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(sibling)))
                .as("and the graph that read clean has none of its own").isZero();
        });
    }

    /**
     * The same problem said twice is one problem. One missing type reached for from five fields
     * raises five errors whose sentences are byte-identical, the message naming the absent type and
     * the type that reached for it but never the field, so four of the five are a reader's tax and
     * nothing else. How many fields reached for it is a count over the entries.
     */
    @Test
    @DisplayName("a problem raised five times is recorded once")
    void duplicateProblemsAreRecordedOnce(@TempDir Path tmp) {
        write(tmp, "many.graphqls",
            "type Query { one: Gone, two: Gone, three: [Gone!]!, four: Gone, five: Gone }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);

            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS, GRAPHQL_SCHEMA_PROBLEM.MESSAGE)
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("one absent type is one problem, however many fields reached for it")
                .hasSize(1)
                .allSatisfy(row -> assertThat(row.value1()).isEqualTo("MissingTypeError"));
        });
    }

    // The loading rewrites. The assembly judges the corpus as the generator composes it, so a
    // federation @link's imports are declarations and the configured tags are applied; a rewrite
    // that refuses is recorded at its own stage and the assembly judges the corpus as written.

    /** A schema shaped like a federated consumer's: it declares nothing the {@code @link} imports. */
    private static final String LINKED = """
        extend schema @link(url: "https://specs.apollo.dev/federation/v2.10",
                            import: ["@key", "@shareable", "@tag", "@inaccessible"])

        type Query { film: Film }

        type Film @key(fields: "id") @shareable {
          id: ID!
          title: String @tag(name: "public") @inaccessible
        }
        """;

    /** The regression: every imported directive is declared, so nothing is undeclared. */
    @Test
    @DisplayName("a federation @link's imports are declared, so a linked schema records nothing")
    void aLinkedSchemaRecordsNothing(@TempDir Path tmp) {
        write(tmp, "linked.graphqls", LINKED);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.MESSAGE)
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("the @link imports @key, @shareable, @tag and @inaccessible, and @link itself")
                .isEmpty();
        });
    }

    /** A source two bindings claim has two answers for its tag, which the attribution refuses. */
    @Test
    @DisplayName("a source two bindings claim is a rewrite refusal, and the capture completes")
    void aSourceInTwoInputsIsRefused(@TempDir Path tmp) {
        Path file = write(tmp, "claimed.graphqls", "type Query { a: String }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp, List.of(
                SchemaRecipe.Binding.pattern("*.graphqls"),
                SchemaRecipe.Binding.literal(SchemaSource.file(file))), LocalDateTime.now());

            assertRefusedOnce(dsl, "SourceInTwoInputs", file);
            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.SOURCE_NAME).from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph),
                        GRAPHQL_SCHEMA_PROBLEM.STAGE.eq("REWRITE"))
                    .fetchOne(GRAPHQL_SCHEMA_PROBLEM.SOURCE_NAME))
                .as("the row names the source both inputs claim")
                .isEqualTo(SchemaSource.file(file).sourceName());
        });
    }

    @Test
    @DisplayName("two federation @links are a rewrite refusal, and the assembly judges the merged corpus")
    void twoFederationLinksAreRefused(@TempDir Path tmp) {
        Path file = write(tmp, "links.graphqls", TWO_LINKS);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertRefusedOnce(dsl, "MultipleFederationLinks", file);
        });
    }

    @Test
    @DisplayName("a federation version the library does not know is a rewrite refusal")
    void anUnsupportedFederationVersionIsRefused(@TempDir Path tmp) {
        Path file = write(tmp, "future.graphqls",
            LINKED.replace("federation/v2.10", "federation/v9.0"));

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertRefusedOnce(dsl, "UnsupportedFederationVersion", file);
        });
    }

    /** The author declaring what the {@code @link} imports was the workaround; it is now refused. */
    @Test
    @DisplayName("an author's own declaration of an imported directive is a rewrite refusal")
    void anAuthorsDeclarationCollides(@TempDir Path tmp) {
        Path file = write(tmp, "declared.graphqls", """
            directive @key(fields: String!, resolvable: Boolean) repeatable on OBJECT

            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])

            type Query { film: Film }
            type Film @key(fields: "id") { id: ID! }
            """);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp);
            assertRefusedOnce(dsl, "DeclarationCollision", file);
        });
    }

    /**
     * A configured tag the author's link does not import is imported for them: the link carries what
     * graphitron applies, so the composition refuses nothing and the assembly declares the tag.
     */
    @Test
    @DisplayName("a configured tag the author's @link does not import is imported, not refused")
    void aTagTheLinkDoesNotImportIsImported(@TempDir Path tmp) {
        write(tmp, "untagged.graphqls", """
            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])

            type Query { film: Film }
            type Film @key(fields: "id") { id: ID! }
            """);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp, List.of(tagged("*.graphqls")), LocalDateTime.now());
            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS).from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph))
                    .fetch(GRAPHQL_SCHEMA_PROBLEM.ERROR_CLASS))
                .isEmpty();
            assertThat(dsl.select(GRAPHITRON_FEDERATION_LINK_IMPORT.NAME)
                    .from(GRAPHITRON_FEDERATION_LINK_IMPORT)
                    .where(GRAPHITRON_FEDERATION_LINK_IMPORT.GRAPH_NAME.eq(graph))
                    .orderBy(GRAPHITRON_FEDERATION_LINK_IMPORT.ORDINAL)
                    .fetch(GRAPHITRON_FEDERATION_LINK_IMPORT.NAME))
                .containsExactly("@key", "@tag");
        });
    }

    /**
     * The sweep names the rewrite stage, or a refusal the author fixed would stand forever and the
     * store would read as stale over a corpus that is sound.
     */
    @Test
    @DisplayName("a fixed rewrite refusal is swept on the next reading")
    void aFixedRefusalClears(@TempDir Path tmp) {
        write(tmp, "links.graphqls", TWO_LINKS);
        var first = LocalDateTime.of(2026, 1, 1, 12, 0);
        var second = first.plusMinutes(1);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp, List.of(SchemaRecipe.Binding.pattern("*.graphqls")), first);
            assertThat(dsl.fetchCount(GRAPHQL_SCHEMA_PROBLEM,
                    GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph),
                    GRAPHQL_SCHEMA_PROBLEM.STAGE.eq("REWRITE")))
                .as("the control: two @links are refused").isEqualTo(1);

            write(tmp, "links.graphqls", """
                extend schema @link(url: "https://specs.apollo.dev/federation/v2.10",
                                    import: ["@key", "@shareable"])

                type Query { film: Film }
                type Film @key(fields: "id") @shareable { id: ID! }
                """);
            read(dsl, tmp, List.of(SchemaRecipe.Binding.pattern("*.graphqls")), second);

            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.MESSAGE)
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("one @link now, so neither the refusal nor what the assembly said after it stands")
                .isEmpty();
        });
    }

    /** The synthesis path: with a tag configured and no {@code @link}, the rewrites write one. */
    @Test
    @DisplayName("a configured tag with no @link synthesises one, and records nothing")
    void aTagWithNoLinkRecordsNothing(@TempDir Path tmp) {
        write(tmp, "plain.graphqls", "type Query { films: [Film!] }\ntype Film { title: String }\n");

        withSeededStore(graph, dsl -> {
            read(dsl, tmp, List.of(tagged("*.graphqls")), LocalDateTime.now());
            assertThat(dsl.select(GRAPHQL_SCHEMA_PROBLEM.STAGE, GRAPHQL_SCHEMA_PROBLEM.MESSAGE)
                    .from(GRAPHQL_SCHEMA_PROBLEM)
                    .where(GRAPHQL_SCHEMA_PROBLEM.GRAPH_NAME.eq(graph)).fetch())
                .as("the synthesised @link imports @tag, so the tag applications are declared")
                .isEmpty();
        });
    }

    /**
     * The decode walks the corpus as written, so a tag configuration that changes what the
     * assembly judges changes no transcription and no decode. Driven through the whole pass, which
     * is the only place the decode runs: the file read alone, and the scenario reading it under a
     * configured tag, each into a store of its own under one graph and one folder, so the two
     * readings differ by the configuration and nothing else. That the tagged reading assembled
     * cleanly is the scenario's own claim.
     */
    @Test
    @DisplayName("the transcription and the decode do not vary with the tag configuration")
    void theDecodeDoesNotVaryWithConfiguration(@TempDir Path tmp) {
        var catalog = CatalogInput.of(TestRunContext.of());
        var untagged = new LinkedHashMap<String, List<String>>();
        try (var store = CapturedStore.ownStoreOfDocument(tmp, "shapes/federation-authored-tag", graph,
                catalog, List.<ClasspathEntry>of())) {
            untagged.putAll(transcribed(store.dsl()));
        }
        var tagged = new LinkedHashMap<String, List<String>>();
        try (var store = CapturedStore.ownStoreOfDocument(tmp,
                "scenarios/federation-authored-tag-configured", graph, catalog, List.<ClasspathEntry>of())) {
            tagged.putAll(transcribed(store.dsl()));
        }

        assertThat(untagged.values().stream().filter(rows -> !rows.isEmpty()).count())
            .as("a comparison over relations nobody wrote to agrees by being empty")
            .isGreaterThan(5);
        var differing = new ArrayList<String>();
        untagged.forEach((relation, rows) -> {
            if (!rows.equals(tagged.get(relation))) {
                differing.add(relation);
            }
        });
        assertThat(differing).as("relations whose rows varied with the tag configuration").isEmpty();
    }

    /**
     * An author who declares a directive graphitron imports meets the imported one: the link still
     * imports what graphitron applies, and the collision is refused at the author's declaration,
     * which is the one to remove.
     */
    @Test
    @DisplayName("an author's own @tag beside a configured tag collides with the imported one")
    void anAuthorsOwnTagCollides(@TempDir Path tmp) {
        Path file = write(tmp, "declared.graphqls", """
            directive @tag(name: String!) repeatable on FIELD_DEFINITION | OBJECT

            type Query { film: String }
            """);

        withSeededStore(graph, dsl -> {
            read(dsl, tmp, List.of(tagged("*.graphqls")), LocalDateTime.now());
            assertRefusedOnce(dsl, "DeclarationCollision", file);
        });
    }

    private static final String TWO_LINKS = """
        extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])
        extend schema @link(url: "https://specs.apollo.dev/federation/v2.9", import: ["@shareable"])

        type Query { film: Film }
        type Film @key(fields: "id") @shareable { id: ID! }
        """;

    private static SchemaRecipe.Binding tagged(String glob) {
        return new SchemaRecipe.Binding(new SchemaRecipe.Entry.Pattern(glob),
            Optional.of("public"), Optional.empty());
    }

    /**
     * Exactly one rewrite row, naming {@code variant}, and the assembly rows after it the merged
     * corpus's own: what graphql-java says of the documents as written, computed here from the
     * files rather than read back from anything the capture holds.
     */
    private void assertRefusedOnce(DSLContext dsl, String variant, Path file) {
        var p = GRAPHQL_SCHEMA_PROBLEM;
        assertThat(dsl.select(p.ERROR_CLASS).from(p)
                .where(p.GRAPH_NAME.eq(graph), p.STAGE.eq("REWRITE")).fetch(p.ERROR_CLASS))
            .as("one refusal, the composition stopping at the first")
            .containsExactly(variant);

        var asWritten = SchemaAssembly.of(
            SchemaLoader.parsePerSource(List.of(SchemaSource.file(file))).registry());
        var expected = asWritten.errors().stream()
            .map(error -> error.errorClass() + ": " + error.message())
            .distinct().toList();
        assertThat(dsl.select(p.ERROR_CLASS, p.MESSAGE).from(p)
                .where(p.GRAPH_NAME.eq(graph), p.STAGE.eq("ASSEMBLY"))
                .fetch(row -> row.value1() + ": " + row.value2()))
            .as("the assembly judged the merged corpus rather than a composition stopped partway")
            .containsExactlyInAnyOrderElementsOf(expected);
    }

    /**
     * Every {@code graphql_} relation but the two the composition writes, and the
     * {@code graphitron_} entry relations,
     * as sorted rendered rows: the transcription and the decode, which are functions of the
     * documents alone.
     */
    private static Map<String, List<String>> transcribed(DSLContext dsl) {
        var rows = new LinkedHashMap<String, List<String>>();
        for (Table<?> relation : Public.PUBLIC.getTables()) {
            String name = relation.getName().toLowerCase(Locale.ROOT);
            // The composition's refusals record the configuration on purpose.
            boolean inScope = (name.startsWith("graphql_") && !name.equals("graphql_schema_problem"))
                || EntryFamilyFixture.entryRelations().contains(name);
            if (inScope) {
                rows.put(name, dsl.selectFrom(relation).fetch().stream()
                    .map(record -> record.intoList().toString()).sorted().toList());
            }
        }
        return rows;
    }

    /** One reading of everything the directory holds, which is what a run does. */
    private void read(DSLContext dsl, Path baseDir) {
        read(dsl, graph, baseDir);
    }

    /** {@link #read(DSLContext, Path)} under a graph the case names, for the two-graph case. */
    private static void read(DSLContext dsl, String graphName, Path baseDir) {
        read(dsl, graphName, baseDir, List.of(SchemaRecipe.Binding.pattern("*.graphqls")),
            LocalDateTime.now());
    }

    /** {@link #read(DSLContext, Path)} under bindings the case states, at an instant it states. */
    private void read(DSLContext dsl, Path baseDir, List<SchemaRecipe.Binding> bindings,
                             LocalDateTime readAt) {
        read(dsl, graph, baseDir, bindings, readAt);
    }

    private static void read(DSLContext dsl, String graphName, Path baseDir,
                             List<SchemaRecipe.Binding> bindings, LocalDateTime readAt) {
        var graph = new GraphIdentity(graphName, baseDir);
        var config = SubjectConfig.of(new SchemaRecipe(baseDir.resolve("pom.xml"), bindings,
            List.of("graphqls")));
        var reading = GraphQLSourceCapture.capture(dsl, graph, config, readAt);
        SchemaLoader.throwIfUnparsed(reading.failures());
        var documents = reading.documents();
        GraphQLAstCapture.capture(dsl, graph, documents, readAt);
        FederationCapture.capture(dsl, graphName, readAt);
        GraphitronAstCapture.capture(dsl, graph, documents, readAt);
        GraphQLAssemblyCapture.capture(dsl, graph, reading, readAt);
    }

    private static Path write(Path directory, String name, String sdl) {
        try {
            return Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

package no.sikt.graphitron.model;

import no.sikt.graphitron.model.capture.document.GraphQLAstCapture;
import no.sikt.graphitron.model.capture.document.GraphQLSourceCapture;
import no.sikt.graphitron.model.capture.document.GraphitronAstCapture;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.ModelCapture;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.diagnostics.SchemaParseException;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.RelationWrites;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_TOUCHED_COORDINATE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHQL_FIELD;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a reading does to the scope of each document it is accountable for.
 *
 * <p>One rule, asserted five ways: a reading brings each {@code (graph, source)} scope into line
 * with what that document now states. The interesting half is the documents that state nothing.
 * A file that stopped parsing and a file that left the corpus are both easy to leave out of the
 * list a gatherer walks, and leaving either out fails nowhere: the rows of the last good reading
 * simply stand, indefinitely, as though the author had never touched anything.
 *
 * <p>The instants are stated rather than taken from the clock. The touched coordinates tell one
 * reading's from the last one's by them, so two readings a few microseconds apart is exactly the
 * case where a test would pass while proving nothing.
 */
class DocumentStateCaptureTest {

    /**
     * The pool, which lends each case a store: every case writes, reads again on a stated instant
     * and sweeps, which is the capture's own lifecycle and not a reading of a document's graph, so
     * it writes under graphs of its own in a store that holds other graphs.
     */
    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The case's own graphs, named for the lent one, so one case's deletes and stated instants never
     * meet another graph's rows in the store it was lent.
     */
    private static String graph;
    private static String otherGraph;

    private static final LocalDateTime FIRST = LocalDateTime.parse("2024-01-01T10:00:00");
    private static final LocalDateTime SECOND = LocalDateTime.parse("2024-01-02T10:00:00");
    private static final LocalDateTime THIRD = LocalDateTime.parse("2024-01-03T10:00:00");

    private static final String WIDGET = "type Widget { id: ID! name: String }\n";
    private static final String QUERY = "type Query { widgets: [Widget!]! }\n";

    /**
     * The skip is safe only because the stamp is written after the rows it vouches for. A reading
     * stopped between the source reading and the transcription, a cancelled build or a killed dev
     * session, leaves the claim vouching for nothing, so the next reading transcribes the document
     * rather than skipping it on the word of rows nobody wrote.
     */
    @Test
    @DisplayName("a reading stopped before its transcription has the document transcribed next time")
    void aStoppedReadingVouchesForNothing() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", WIDGET);
            readStoppedAfterTheClaim(dsl, directory, FIRST);
            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("the stopped reading transcribed nothing").isZero();

            read(dsl, directory, SECOND);

            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("the next reading transcribes the unchanged document").isPositive();
        });
    }

    /**
     * A file the author has just broken, saved together with an edit to the file beside it. The
     * reading stops at the parse and the store keeps the last clean reading of both, so nothing the
     * capture skipped is stamped as transcribed: once the break is fixed, the neighbour's edit is
     * read rather than taken as already settled.
     */
    @Test
    @DisplayName("a document that stopped parsing ends the reading, and its neighbour's edit is read once it parses")
    void anUnparsableDocumentEndsTheReading() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", WIDGET);
            write(directory, "query.graphqls", QUERY);
            read(dsl, directory, FIRST);
            var widget = positions(dsl, directory, "widget.graphqls");
            var query = positions(dsl, directory, "query.graphqls");

            write(directory, "widget.graphqls", "type Widget { ");
            write(directory, "query.graphqls", QUERY + "type Gadget { id: ID! }\n");
            assertThatThrownBy(() -> read(dsl, directory, SECOND))
                .isInstanceOf(SchemaParseException.class);
            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("the broken file keeps its last clean reading")
                .isEqualTo(widget);
            assertThat(positions(dsl, directory, "query.graphqls"))
                .as("and so does the file edited beside it")
                .isEqualTo(query);

            write(directory, "widget.graphqls", WIDGET);
            read(dsl, directory, THIRD);
            assertThat(positions(dsl, directory, "query.graphqls"))
                .as("the neighbour's edit, never stamped as transcribed, is read now")
                .isGreaterThan(query);
        });
    }

    /**
     * A file still on disk that the configuration has stopped naming. The same fact to every writer
     * as a deletion, the document being out of this graph's corpus either way, and a different fact
     * to the store: the file is still there, and another graph may be reading it.
     */
    @Test
    @DisplayName("a document the configuration dropped loses its rows and keeps its source row")
    void aDeconfiguredDocumentLosesItsRows() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", WIDGET);
            write(directory, "query.graphqls", QUERY);
            read(dsl, directory, FIRST, "*.graphqls");
            assertThat(positions(dsl, directory, "widget.graphqls")).isPositive();

            read(dsl, directory, SECOND, "query.graphqls");

            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("a document this graph no longer reads leaves no rows behind under it")
                .isZero();
            assertThat(dsl.fetchCount(STORE_GRAPH_SOURCE,
                STORE_GRAPH_SOURCE.GRAPH_NAME.eq(graph)
                    .and(STORE_GRAPH_SOURCE.SOURCE_NAME.eq(name(directory, "widget.graphqls")))))
                .as("nor a claim on it")
                .isZero();
            assertThat(dsl.fetchCount(STORE_SOURCE,
                STORE_SOURCE.SOURCE_NAME.eq(name(directory, "widget.graphqls"))))
                .as("but the file is still a file, and the store is shared with graphs that may"
                    + " still be reading it")
                .isOne();
        });
    }

    /**
     * A file the author deleted that another graph still reads. Two graphs read one directory; the
     * file goes; the graph that runs next drops its own claim on it, and its reclaim must leave the
     * source alone, since the other graph still holds rows read from it. Before the reclaim asked
     * about other graphs' claims, the foreign key from that claim failed the whole delete and the
     * capture of the graph that happened to run with it.
     *
     * <p>Then the other graph reads, lets go of its own claim, and the source goes with it: each
     * graph sweeps its own, and the last one out forgets the file.
     */
    @Test
    @DisplayName("a deleted document another graph still claims keeps its source row until that graph reads")
    void aDeletedDocumentAnotherGraphClaimsWaitsForIt() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", WIDGET);
            write(directory, "query.graphqls", QUERY);
            read(dsl, otherGraph, directory, FIRST, "*.graphqls");
            read(dsl, graph, directory, FIRST, "*.graphqls");
            String widget = name(directory, "widget.graphqls");

            delete(directory, "widget.graphqls");
            read(dsl, graph, directory, SECOND, "*.graphqls");

            assertThat(claimants(dsl, widget))
                .as("the graph that read let go of its own claim and only its own")
                .containsExactly(otherGraph);
            assertThat(dsl.fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME.eq(widget)))
                .as("and left the source the other graph still claims")
                .isOne();
            assertThat(positions(dsl, otherGraph, directory, "widget.graphqls"))
                .as("along with the rows that graph read from it")
                .isPositive();

            read(dsl, otherGraph, directory, THIRD, "*.graphqls");

            assertThat(claimants(dsl, widget))
                .as("the other graph lets go of its claim on its own reading")
                .isEmpty();
            assertThat(dsl.fetchCount(STORE_SOURCE, STORE_SOURCE.SOURCE_NAME.eq(widget)))
                .as("and, the last one out, forgets the file")
                .isZero();
            assertThat(positions(dsl, otherGraph, directory, "widget.graphqls"))
                .as("with its rows")
                .isZero();
        });
    }

    /** A widget whose last field carries an application with an argument, the edits below' subject. */
    private static final String EDITED = """
        type Widget {
          id: ID!
          name: String @deprecated(reason: "old")
        }
        """;

    /**
     * A document opened again whose positions and text say what they said, its bytes changed only
     * by a comment after the last of them, writes no {@code graphql_} row: the entries and the
     * anchors alike are staged and merged, and a row restated as it stands is not written. The
     * document beside it is not opened at all.
     */
    @Test
    @DisplayName("a document opened again unchanged writes no graphql_ row")
    void anUnchangedDocumentWritesNothing() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", EDITED);
            write(directory, "query.graphqls", QUERY);
            read(dsl, directory, FIRST);
            var widget = positions(dsl, directory, "widget.graphqls");
            var writes = new RelationWrites("GRAPHQL_");

            write(directory, "widget.graphqls", EDITED + "# a note after the last declaration\n");
            read(writes.counting(dsl), directory, SECOND);

            assertThat(rewritten(writes))
                .as("rows the reading of a document whose positions and text stand wrote")
                .isEmpty();
            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("and every one of them stands").isEqualTo(widget);
            assertThat(touched(dsl))
                .as("the document was opened, so the anchors' scope is its coordinates")
                .contains("Widget", "Widget.name");
        });
    }

    /**
     * An edit in place writes the rows it changed and no other: a field's type is its entry and its
     * anchor, and an applied argument's value is its entry, its value and the application's
     * argument. The document not opened keeps its rows, written by no statement.
     */
    @Test
    @DisplayName("an edit in place writes only the rows it changed, and a document not opened keeps its own")
    void anEditInPlaceWritesOnlyItsRows() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", EDITED);
            write(directory, "query.graphqls", QUERY);
            read(dsl, directory, FIRST);
            var query = positions(dsl, directory, "query.graphqls");
            var writes = new RelationWrites("GRAPHQL_");

            write(directory, "widget.graphqls", EDITED.replace("name: String", "name: Bigint"));
            read(writes.counting(dsl), directory, SECOND);
            assertThat(rewritten(writes))
                .as("rows a field's type changed in place wrote")
                .isEqualTo(Map.of("MERGE GRAPHQL_AST_FIELD_DEFINITION_ENTRY", 1L, "MERGE GRAPHQL_FIELD", 1L));
            assertThat(dsl.select(GRAPHQL_FIELD.NAMED_TYPE).from(GRAPHQL_FIELD)
                    .where(GRAPHQL_FIELD.GRAPH_NAME.eq(graph), GRAPHQL_FIELD.TYPE_NAME.eq("Widget"),
                        GRAPHQL_FIELD.FIELD_NAME.eq("name"))
                    .fetch(GRAPHQL_FIELD.NAMED_TYPE))
                .as("and the anchor says what the document says now").containsExactly("Bigint");

            write(directory, "widget.graphqls", EDITED.replace("name: String", "name: Bigint")
                .replace("\"old\"", "\"new\""));
            read(writes.counting(dsl), directory, THIRD);
            assertThat(rewritten(writes))
                .as("rows an applied argument's value changed in place wrote")
                .isEqualTo(Map.of("MERGE GRAPHQL_AST_APPLIED_ARGUMENT_ENTRY", 1L,
                    "MERGE GRAPHQL_AST_VALUE_ENTRY", 1L, "MERGE GRAPHQL_DIRECTIVE_APPLICATION_ARG", 1L));
            assertThat(positions(dsl, directory, "query.graphqls"))
                .as("the document not opened keeps its rows").isEqualTo(query);
            assertThat(dsl.fetchCount(GRAPHQL_FIELD, GRAPHQL_FIELD.GRAPH_NAME.eq(graph)
                    .and(GRAPHQL_FIELD.TYPE_NAME.eq("Query"))))
                .as("and its anchors").isOne();
        });
    }

    /**
     * A field the author removed goes, and what was written at or under it goes with it: its entry,
     * its application and the argument and value under that, its coordinate and every anchor keyed
     * at it. Only deletes are written, the field beside it standing.
     */
    @Test
    @DisplayName("a removed field goes with its dependents, and the reading only deletes")
    void aRemovedFieldGoesWithItsDependents() {
        run(dsl -> {
            Path directory = temporaryDirectory();
            write(directory, "widget.graphqls", EDITED);
            write(directory, "query.graphqls", QUERY);
            read(dsl, directory, FIRST);
            var widget = positions(dsl, directory, "widget.graphqls");
            var writes = new RelationWrites("GRAPHQL_");

            write(directory, "widget.graphqls", EDITED.replace(
                "  name: String @deprecated(reason: \"old\")\n", ""));
            read(writes.counting(dsl), directory, SECOND);

            assertThat(rewritten(writes))
                .as("what the reading removing a field wrote: deletes alone")
                .containsKey("DELETE GRAPHQL_AST_ENTRY")
                .allSatisfy((statement, rows) -> assertThat(statement).startsWith("DELETE "));
            assertThat(positions(dsl, directory, "widget.graphqls"))
                .as("the field, its application, the argument and its value")
                .isEqualTo(widget - 4);
            assertThat(dsl.select(GRAPHQL_ELEMENT.COORDINATE).from(GRAPHQL_ELEMENT)
                    .where(GRAPHQL_ELEMENT.GRAPH_NAME.eq(graph), GRAPHQL_ELEMENT.COORDINATE.startsWith("Widget"))
                    .fetch(GRAPHQL_ELEMENT.COORDINATE))
                .as("the coordinates the document still declares").containsExactlyInAnyOrder("Widget", "Widget.id");
            assertThat(dsl.fetchCount(GRAPHQL_DIRECTIVE_APPLICATION, GRAPHQL_DIRECTIVE_APPLICATION.GRAPH_NAME.eq(graph)
                    .and(GRAPHQL_DIRECTIVE_APPLICATION.COORDINATE.eq("Widget.name"))))
                .as("and no application at the removed one").isZero();
            assertThat(dsl.fetchCount(GRAPHQL_FIELD, GRAPHQL_FIELD.GRAPH_NAME.eq(graph)
                    .and(GRAPHQL_FIELD.TYPE_NAME.eq("Widget"))))
                .as("the field beside it stands").isOne();
        });
    }

    // ------------------------------------------------------------------------------- the reading

    /** A case's body against the class's store. */
    private static void run(Consumer<DSLContext> body) {
        FACTS.lend(null, List.of(), lent -> {
            graph = lent.graphName();
            otherGraph = lent.graphName() + "-other";
            body.accept(lent.dsl());
            return null;
        });
    }

    /** One reading of everything the configuration names, which is what a run does. */
    private static void read(DSLContext dsl, Path baseDir, LocalDateTime readAt) {
        read(dsl, baseDir, readAt, "*.graphqls");
    }

    private static void read(DSLContext dsl, Path baseDir, LocalDateTime readAt, String pattern) {
        read(dsl, graph, baseDir, readAt, pattern);
    }

    private static void read(DSLContext dsl, String graphName, Path baseDir, LocalDateTime readAt,
                             String pattern) {
        var graph = new GraphIdentity(graphName, baseDir);
        ModelCapture.writeGraph(dsl, graph, readAt);
        var reading = GraphQLSourceCapture.capture(dsl, graph, corpus(baseDir, pattern), readAt);
        SchemaLoader.throwIfUnparsed(reading.failures());
        var documents = reading.documents();
        GraphQLAstCapture.capture(dsl, graph, documents, readAt);
        GraphitronAstCapture.capture(dsl, graph, documents, readAt);
        GraphQLSourceCapture.vouch(dsl, graphName, documents);
        GraphQLSourceCapture.reclaim(dsl, documents);
    }

    /** A reading stopped right after the source reading committed, before any transcription. */
    private static void readStoppedAfterTheClaim(DSLContext dsl, Path baseDir, LocalDateTime readAt) {
        var identity = new GraphIdentity(graph, baseDir);
        ModelCapture.writeGraph(dsl, identity, readAt);
        GraphQLSourceCapture.capture(dsl, identity, corpus(baseDir, "*.graphqls"), readAt);
    }

    private static SubjectConfig corpus(Path baseDir, String pattern) {
        return SubjectConfig.of(new SchemaRecipe(baseDir.resolve("pom.xml"),
            List.of(SchemaRecipe.Binding.pattern(pattern)), List.of("graphqls")));
    }

    // --------------------------------------------------------------------------- what it wrote

    /**
     * The rows a reading wrote into the {@code graphql_} relations, by statement and relation, its
     * touched coordinates aside: those are the scope the reading re-derives, rewritten whenever a
     * document is opened.
     */
    private static Map<String, Long> rewritten(RelationWrites writes) {
        var taken = new java.util.TreeMap<>(writes.take());
        taken.keySet().removeIf(statement -> statement.endsWith(" GRAPHQL_AST_TOUCHED_COORDINATE"));
        return taken;
    }

    /** The coordinates the latest reading of the case's graph touched. */
    private static List<String> touched(DSLContext dsl) {
        var t = GRAPHQL_AST_TOUCHED_COORDINATE;
        return dsl.select(t.COORDINATE).from(t).where(t.GRAPH_NAME.eq(graph)).fetch(t.COORDINATE);
    }

    private static int positions(DSLContext dsl, Path directory, String file) {
        return positions(dsl, graph, directory, file);
    }

    private static int positions(DSLContext dsl, String graph, Path directory, String file) {
        return dsl.fetchCount(GRAPHQL_AST_ENTRY, GRAPHQL_AST_ENTRY.GRAPH_NAME.eq(graph)
            .and(GRAPHQL_AST_ENTRY.SOURCE_NAME.eq(name(directory, file))));
    }

    /** The graphs claiming one source, in name order. */
    private static List<String> claimants(DSLContext dsl, String sourceName) {
        return dsl.select(STORE_GRAPH_SOURCE.GRAPH_NAME).from(STORE_GRAPH_SOURCE)
            .where(STORE_GRAPH_SOURCE.SOURCE_NAME.eq(sourceName))
            .orderBy(STORE_GRAPH_SOURCE.GRAPH_NAME)
            .fetch(STORE_GRAPH_SOURCE.GRAPH_NAME);
    }

    private static String name(Path directory, String file) {
        return directory.resolve(file).toString();
    }

    // ------------------------------------------------------------------------------- the corpus

    private static void write(Path directory, String name, String sdl) {
        try {
            Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void delete(Path directory, String name) {
        try {
            Files.delete(directory.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("document-state");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

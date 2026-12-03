package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.Public;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.ModelCapture;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_NODE_ID_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_TABLE_ENTRY;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a reading writes to the decode relations: only what the documents it opened now say
 * differently. The decode is staged across every opened document and merged, so a document
 * reopened with its graphitron directives as they were writes no row, an argument changed in place
 * writes that application's row and nothing else, a row the document no longer states goes with what
 * hangs off it, and a document the reading did not open keeps its rows.
 *
 * <p>Each case edits a document between readings, which a fact document cannot state, so the cases
 * read the corpus themselves, as {@code DocumentStateCaptureTest} does, in a store lent from the pool.
 * Edits keep every other position where it was, so what a case counts is what the edit changed in
 * the decode and not the positions the transcription moved.
 */
class GraphitronEntryStageTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final LocalDateTime FIRST = LocalDateTime.parse("2024-01-01T10:00:00");
    private static final LocalDateTime SECOND = LocalDateTime.parse("2024-01-02T10:00:00");
    private static final LocalDateTime THIRD = LocalDateTime.parse("2024-01-03T10:00:00");

    private static final String FILMS = """
        type Query {
          films: [Film!]!
        }
        type Film @table(name: "film") @node(keyColumns: ["film_id"]) {
          title: String @field(name: "title")
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
          languageId: ID @nodeId(typeName: "Language")
        }
        type Language @table(name: "language") {
          name: String
        }
        type DbErr @error(handlers: [
          {handler: DATABASE, code: "23505"},
          {handler: GENERIC, className: "java.lang.IllegalStateException"}
        ]) {
          path: [String!]!
          message: String!
        }
        """;

    private static final String ACTORS = """
        type Actor @table(name: "actor") {
          firstName: String @field(name: "first_name")
        }
        """;

    @Test
    @DisplayName("every graphitron_ast_ entry relation is one the stage writes")
    void everyEntryRelationIsStaged() {
        var entries = Public.PUBLIC.getTables().stream()
            .filter(table -> name(table).startsWith("graphitron_ast_") && name(table).endsWith("_entry"))
            .map(GraphitronEntryStageTest::name)
            .collect(Collectors.toCollection(TreeSet::new));
        assertThat(GraphitronEntryStage.RELATIONS.stream().map(GraphitronEntryStageTest::name).toList())
            .as("a decode relation the stage does not list is neither pruned nor merged")
            .containsExactlyInAnyOrderElementsOf(entries);
    }

    @Test
    @DisplayName("a document reopened with its graphitron directives unchanged writes no entry row")
    void aReopenedDocumentWithItsDirectivesUnchangedWritesNothing() {
        run((dsl, graph) -> {
            Path directory = temporaryDirectory();
            write(directory, "films.graphqls", FILMS);
            read(dsl, graph, directory, FIRST, "*.graphqls");
            var before = rows(dsl, graph);
            assertThat(before).as("the cold reading decodes every relation the case reads").isNotEmpty();

            write(directory, "films.graphqls", FILMS + "type Extra {\n  id: ID\n}\n");
            var written = read(dsl, graph, directory, SECOND, "*.graphqls");

            assertThat(written).as("rows written to the decode relations").isEmpty();
            assertThat(rows(dsl, graph)).isEqualTo(before);
        });
    }

    @Test
    @DisplayName("an argument changed in place writes its application's row and no other")
    void anArgumentChangedInPlaceWritesOnlyItsRow() {
        run((dsl, graph) -> {
            Path directory = temporaryDirectory();
            write(directory, "films.graphqls", FILMS);
            read(dsl, graph, directory, FIRST, "*.graphqls");

            write(directory, "films.graphqls", FILMS.replace("@table(name: \"film\")", "@table(name: \"flim\")"));
            var written = read(dsl, graph, directory, SECOND, "*.graphqls");

            assertThat(written).containsExactlyEntriesOf(Map.of("MERGE GRAPHITRON_AST_TABLE_ENTRY", 1L));
            var t = GRAPHITRON_AST_TABLE_ENTRY;
            assertThat(dsl.select(t.TABLE_REF).from(t).where(t.GRAPH_NAME.eq(graph)).fetch(t.TABLE_REF))
                .containsExactlyInAnyOrder("flim", "language");
        });
    }

    @Test
    @DisplayName("an application removed takes its entries and their children, and one restated drops the row it no longer states")
    void aRowNoLongerStatedGoesWithItsChildren() {
        run((dsl, graph) -> {
            Path directory = temporaryDirectory();
            write(directory, "films.graphqls", FILMS);
            read(dsl, graph, directory, FIRST, "*.graphqls");
            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY)).isOne();

            // The generic handler restated as a database one, at the same position; and @nodeId
            // naming the node by its typeId rather than its type, padded to keep the line's length.
            write(directory, "films.graphqls", FILMS
                .replace("{handler: GENERIC, className: \"java.lang.IllegalStateException\"}",
                    "{handler: DATABASE, code: \"23503\"}")
                .replace("@nodeId(typeName: \"Language\")", "@nodeId(typeId: \"Language\"  )"));
            read(dsl, graph, directory, SECOND, "*.graphqls");

            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_GENERIC_HANDLER_ENTRY))
                .as("the handler no longer generic leaves the generic relation").isZero();
            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY))
                .as("and is a database handler beside the other").isEqualTo(2);
            assertThat(count(dsl, graph, GRAPHITRON_AST_NODE_ID_ENTRY))
                .as("an application that stopped naming a type leaves the relation naming one").isZero();
            assertThat(count(dsl, graph, GRAPHITRON_AST_FOREIGN_NODE_ID_ENTRY)).isOne();

            // The whole @error application blanked out, every other position kept.
            int from = FILMS.indexOf("@error(");
            int to = FILMS.indexOf("]) {", from) + 2;
            var blanked = FILMS.substring(0, from)
                + FILMS.substring(from, to).replaceAll("[^\\n]", " ") + FILMS.substring(to);
            write(directory, "films.graphqls", blanked);
            read(dsl, graph, directory, THIRD, "*.graphqls");

            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_ENTRY)).isZero();
            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_HANDLER_ENTRY)).isZero();
            assertThat(count(dsl, graph, GRAPHITRON_AST_ERROR_DATABASE_HANDLER_ENTRY)).isZero();
            assertThat(count(dsl, graph, GRAPHITRON_AST_TABLE_ENTRY)).as("and nothing else goes").isEqualTo(2);
        });
    }

    @Test
    @DisplayName("a document the reading did not open keeps its rows while another is reopened")
    void anUnopenedDocumentKeepsItsRows() {
        run((dsl, graph) -> {
            Path directory = temporaryDirectory();
            write(directory, "films.graphqls", FILMS);
            write(directory, "actors.graphqls", ACTORS);
            read(dsl, graph, directory, FIRST, "*.graphqls");
            var actors = rows(dsl, graph, directory.resolve("actors.graphqls"));
            assertThat(actors).isNotEmpty();

            write(directory, "films.graphqls", FILMS.replace("@table(name: \"film\")", "@table(name: \"flim\")"));
            var written = read(dsl, graph, directory, SECOND, "*.graphqls");

            assertThat(written).containsExactlyEntriesOf(Map.of("MERGE GRAPHITRON_AST_TABLE_ENTRY", 1L));
            assertThat(rows(dsl, graph, directory.resolve("actors.graphqls"))).isEqualTo(actors);
        });
    }

    @Test
    @DisplayName("a document the reading dropped loses its entry rows, and the one it kept keeps them")
    void aDroppedDocumentLosesItsRows() {
        run((dsl, graph) -> {
            Path directory = temporaryDirectory();
            write(directory, "films.graphqls", FILMS);
            write(directory, "actors.graphqls", ACTORS);
            read(dsl, graph, directory, FIRST, "*.graphqls");
            var films = rows(dsl, graph, directory.resolve("films.graphqls"));
            assertThat(rows(dsl, graph, directory.resolve("actors.graphqls"))).isNotEmpty();

            read(dsl, graph, directory, SECOND, "films.graphqls");

            assertThat(rows(dsl, graph, directory.resolve("actors.graphqls"))).isEmpty();
            assertThat(rows(dsl, graph, directory.resolve("films.graphqls"))).isEqualTo(films);
        });
    }

    // ------------------------------------------------------------------------------- the reading

    private static void run(BiConsumer<DSLContext, String> body) {
        FACTS.lend(null, List.of(), lent -> {
            body.accept(lent.dsl(), lent.graphName());
            return null;
        });
    }

    /** A statement writing a decode relation, and which; a stage table's name starts otherwise. */
    private static final Pattern WRITE = Pattern.compile(
        "(?is)^\\s*(insert|merge|delete|update)(?:\\s+into|\\s+from)?\\s+(?:\"?PUBLIC\"?\\.)?\"?(GRAPHITRON_AST_\\w+)\"?");

    /**
     * One reading of everything {@code pattern} names, which is what a run does, and the rows its
     * statements wrote to the decode relations, by statement and relation. Rows a cascade deletes
     * are the database's and are not counted.
     */
    private static Map<String, Long> read(DSLContext plain, String graphName, Path baseDir, LocalDateTime readAt,
                                          String pattern) {
        var written = new TreeMap<String, Long>();
        var dsl = plain.configuration().deriveAppending(new ExecuteListener() {
            @Override
            public void end(ExecuteContext ctx) {
                var matched = ctx.sql() == null ? null : WRITE.matcher(ctx.sql());
                if (matched != null && matched.find() && ctx.rows() > 0) {
                    written.merge(matched.group(1).toUpperCase(Locale.ROOT) + " "
                        + matched.group(2).toUpperCase(Locale.ROOT), (long) ctx.rows(), Long::sum);
                }
            }
        }).dsl();
        var graph = new GraphIdentity(graphName, baseDir);
        ModelCapture.writeGraph(dsl, graph, readAt);
        var reading = GraphQLSourceCapture.capture(dsl, graph, SubjectConfig.of(new SchemaRecipe(
            baseDir.resolve("pom.xml"), List.of(SchemaRecipe.Binding.pattern(pattern)), List.of("graphqls"))),
            readAt);
        SchemaLoader.throwIfUnparsed(reading.failures());
        var documents = reading.documents();
        GraphQLAstCapture.capture(dsl, graph, documents, readAt);
        GraphitronAstCapture.capture(dsl, graph, documents, readAt);
        GraphQLSourceCapture.vouch(dsl, graphName, documents);
        GraphQLSourceCapture.reclaim(dsl, documents);
        return written;
    }

    // --------------------------------------------------------------------------- what it wrote

    /** Every decode row of {@code graph}, by relation, a relation holding none left out. */
    private static Map<String, TreeSet<String>> rows(DSLContext dsl, String graph) {
        return rows(dsl, graph, null);
    }

    /** {@link #rows(DSLContext, String)} of one document, or of every one where {@code source} is null. */
    private static Map<String, TreeSet<String>> rows(DSLContext dsl, String graph, Path source) {
        var held = new TreeMap<String, TreeSet<String>>();
        for (Table<?> relation : GraphitronEntryStage.RELATIONS) {
            var where = relation.field(GRAPHITRON_AST_TABLE_ENTRY.GRAPH_NAME).eq(graph);
            if (source != null) {
                where = where.and(relation.field(GRAPHITRON_AST_TABLE_ENTRY.SOURCE_NAME).eq(source.toString()));
            }
            var found = dsl.selectFrom(relation).where(where).fetch().stream()
                .map(row -> Arrays.toString(row.intoArray()))
                .collect(Collectors.toCollection(TreeSet::new));
            if (!found.isEmpty()) {
                held.put(name(relation), found);
            }
        }
        return held;
    }

    private static int count(DSLContext dsl, String graph, Table<?> relation) {
        return dsl.fetchCount(relation, relation.field(GRAPHITRON_AST_TABLE_ENTRY.GRAPH_NAME).eq(graph));
    }

    private static String name(Table<?> table) {
        return table.getName().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------------------- the corpus

    private static void write(Path directory, String name, String sdl) {
        try {
            Files.writeString(directory.resolve(name), sdl, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("entry-stage");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.completions.TableCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Table-name completion off the graph's catalog census. The candidates are {@code sql_table} rows
 * scoped to the document's graph, so what a popup can offer is what a capture wrote for that module
 * and nothing a sibling module wrote.
 *
 * <p>The census is captured from the fixture module's real generated jOOQ model, which is what makes
 * the class FQN the description arm joins on a real one. The description reads
 * {@code scenarios/java-source-declarations}, whose graph names the generated catalog's source root,
 * so a candidate's Javadoc is the generated class's own. The table grain's precedence holds a store
 * of its own, for the reason its case gives.
 */
class TableCompletionsTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A graph naming the generated catalog's source root. */
    private static final String PARSED = "scenarios/java-source-declarations";

    /** The generated actor table's source. */
    private static final JavaSource ACTOR =
        JavaSource.of(JavaSource.CATALOG, "no.sikt.graphitron.rewrite.test.jooq.public_.tables.Actor");

    @Test
    void tableNameCompletionReturnsTheCatalogsTables() {
        // Cursor sits inside the empty quoted string after `name: `.
        String source = """
            type Film @table(name: "") {
                title: String
            }
            """;
        Point cursor = new Point(0, source.indexOf('"') + 1);

        assertThat(labels(source, cursor))
            .contains("film", "actor", "language")
            // Ordered by name, which the census can state and the incumbent projection could
            // not: its order was the generated Tables class's field order.
            .containsSubsequence("actor", "film", "language");
    }

    @Test
    void referenceElementTableNestedFieldAlsoCompletesCatalogTables() {
        // ReferenceElement.table is a CatalogTableBinding in the canonical overlay. The same
        // provider that fires on @table(name:) also fires on @reference(path: [{table:}]): the
        // directive-name switch dropped, dispatch goes through the coordinate's behavior arm.
        String source = """
            type Film @table(name: "film") {
                actors: [Actor!]! @reference(path: [{table: ""}])
            }
            """;
        int line = 1;
        Point cursor = new Point(line, source.split("\n")[line].indexOf("\"\"") + 1);

        assertThat(labels(source, cursor)).contains("film", "language");
    }

    @Test
    void cursorOutsideArgumentReturnsEmpty() {
        String source = """
            type Film @table(name: "film") {
                title: String
            }
            """;
        // Cursor on the directive name, not inside an argument.
        Point cursor = new Point(0, source.indexOf("@table") + 1);

        assertThat(labels(source, cursor)).isEmpty();
    }

    /**
     * The generated table class's Javadoc documents the candidate. It is the join the FQN capture
     * exists for: the class lives in the generated package, which the class census excludes by
     * design, so the description reaches the popup through {@code sql_table.class_fqn} meeting a
     * {@code java_class_declaration} row written on the source's own cadence.
     *
     * <p>Asserted on {@code actor}, which the fixture database declares no comment on, and that
     * choice is the subject rather than an incidental one: at the table grain the database comment
     * wins, so on a commented table the Javadoc never reaches the popup and this join would be
     * untestable through it. The precedence itself is the case below.
     */
    @Test
    void theGeneratedClassJavadocDocumentsTheCandidate() {
        String source = """
            type Film @table(name: "") {
                title: String
            }
            """;
        Point cursor = new Point(0, source.indexOf('"') + 1);

        assertThat(documentationOf(items(StoreFixture.CENSUS, source, cursor), "actor"))
            .as("no source is parsed beside this graph, and the database declares no comment on actor")
            .isEmpty();

        assertThat(documentationOf(items(PARSED, source, cursor), "actor"))
            .isEqualTo(ACTOR.doc("class Actor "));
    }

    /**
     * The table grain's precedence, which this surface owns its own copy of: the database comment
     * wins over the generated class Javadoc. For a table the generated Javadoc is boilerplate naming
     * the table back at the reader, while the comment is what somebody wrote on purpose, so a
     * commented table documents itself with the comment even once its class has been parsed. The
     * column grain inverts this, for the reason {@code FieldCompletions} states.
     *
     * <p>Its own store, with a stand-in for the generated class: jOOQ writes a commented table's
     * comment as its class's Javadoc, so no real generated file disagrees with its table and the
     * precedence is observable only on a class out of step with its database, a stand-in here, and
     * the parse writes {@code java_} rows, which no graph keys.
     */
    @Test
    void theDatabaseCommentWinsOverTheGeneratedClassJavadoc(@TempDir Path tmp) {
        String source = """
            type Foo @table(name: "") {
                bar: Int
            }
            """;
        Point cursor = new Point(0, source.indexOf('"') + 1);

        try (var fixture = StoreFixture.held().ofCatalog(tmp, "type Query { placeholder: Int }\n")) {
            assertThat(documentationOf(items(fixture.handle(), source, cursor), "film"))
                .as("the comment answers before anything has parsed the generated class")
                .isEqualTo("One film in the rental catalogue.");

            fixture.withJavaSource(tmp.resolve("generated"), fixture.tableClassFqn("film"), """
                /** Movies the rental store carries. */
                public class Film {
                }
                """);

            assertThat(documentationOf(items(fixture.handle(), source, cursor), "film"))
                .as("and keeps answering once the class is parsed, rather than being displaced")
                .isEqualTo("One film in the rental catalogue.");
        }
    }

    /**
     * The census is the graph's, not the store's. A graph that read no catalog completes nothing
     * here, which is the partition doing its job rather than a degraded answer: absence of a census
     * is an answer.
     */
    @Test
    void aGraphThatReadNoCatalogHasNoTablesToOffer() {
        String source = """
            type Film @table(name: "") {
                title: String
            }
            """;
        Point cursor = new Point(0, source.indexOf('"') + 1);

        assertThat(labels(source, cursor)).contains("film");
        List<String> noCatalog = FACTS.read("scenarios/result-handed-record", graph -> labels(graph.handle(), source, cursor));
        assertThat(noCatalog).isEmpty();
    }

    private static String documentationOf(List<CompletionItem> items, String label) {
        var item = items.stream().filter(i -> label.equals(i.getLabel())).findFirst()
            .orElseThrow(() -> new AssertionError("no candidate labelled " + label));
        var documentation = item.getDocumentation();
        return documentation == null ? "" : documentation.getRight().getValue();
    }

    /** The candidates offered over {@code path}'s graph. */
    private static List<CompletionItem> items(String path, String source, Point cursor) {
        return FACTS.read(path, graph -> items(graph.handle(), source, cursor));
    }

    /** The labels offered over the census document's graph. */
    private static List<String> labels(String source, Point cursor) {
        return FACTS.read(StoreFixture.CENSUS, graph -> labels(graph.handle(), source, cursor));
    }

    private static List<String> labels(StoreHandle handle, String source, Point cursor) {
        return items(handle, source, cursor).stream().map(CompletionItem::getLabel).toList();
    }

    private static List<CompletionItem> items(StoreHandle handle, String source, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        return vocab().locateAt(directive, cursor, bytes)
            .map(location -> TableCompletions.generate(
                vocab(), handle, CompletionContext.from(location, bytes)))
            .orElseGet(List::of);
    }
}

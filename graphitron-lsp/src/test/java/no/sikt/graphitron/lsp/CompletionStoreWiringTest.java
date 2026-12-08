package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.lsp.completions.ClassNameCompletions;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.completions.Completions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.lsp.state.StoreAccess;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.model.read.SourceUri;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.CapturedStore;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Completion end to end through the session's store: the request boundary resolves the open document
 * to its graph, the arm queries inside that read, and the answer is that graph's classpath and no other's.
 *
 * <p>Two properties a per-arm test cannot reach. That a store shared by a whole workspace does not
 * leak one module's classes into another module's popup, which is the failure the scoping predicate
 * exists to prevent and which no projection could even have. And that a session with no store
 * completes nothing at all, the argument-name fallback included: every arm reads facts now, and the
 * directive vocabulary is rows a capture writes rather than a second source read off the bundled
 * definitions. The pre-capture state is what that costs.
 *
 * <p>The two modules are two graphs of different classpaths in one store, which is the pool's mixed
 * store: no document's graph is captured over a classpath of its own beside another's.
 */
class CompletionStoreWiringTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A document whose graph declares one node type, {@code Film}, and no container of one. */
    private static final String ONE_NODE = "defects/node-id-decode-mapped-parameter";

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    /** What the corpus's own classes start with, which the library's do not. */
    private static final String CORPUS = "no.sikt.";
    private static final String FILM_SERVICE = "no.sikt.graphitron.rewrite.test.services.FilmService";
    private static final String EXTENDED_SCALARS = "graphql.scalars.ExtendedScalars";

    /** A cursor inside {@code @service}'s empty className value, the class-name arm's trigger. */
    private static final String SOURCE =
        "type Query { x: Int @service(service: {className: \"\", method: \"foo\"}) }\n";

    @Test
    void oneGraphsPopupDoesNotOfferAnothersClasses() {
        inTwoModules(modules -> {
            var api = classNames(modules.handle(modules.api()));
            var billing = classNames(modules.handle(modules.billing()));
            assertThat(api).contains(FILM_SERVICE).allMatch(name -> name.startsWith(CORPUS));
            assertThat(billing)
                .as("the sibling module's classes are in the same store and are not candidates here")
                .contains(EXTENDED_SCALARS).noneMatch(name -> name.startsWith(CORPUS));
        });
    }

    @Test
    void theOpenDocumentsOwnGraphAnswersForIt() {
        inTwoModules(modules -> {
            // Never closed: the reader is the pool's, which closes it with the store.
            var access = new StoreAccess(modules.lent().reader(), modules.lent().reader(),
                modules.lent().reader(), modules.api());
            var workspace = new Workspace();
            workspace.setStore(access);
            String uri = SourceUri.of(modules.sourceName(modules.api()));
            workspace.didOpen(uri, 1, SOURCE);

            assertThat(completionAt(workspace, uri)).extracting(CompletionItem::getLabel)
                .as("the open document's graph answers, not the other module's in the same store")
                .contains(FILM_SERVICE).allMatch(name -> name.startsWith(CORPUS));
        });
    }

    @Test
    void aSessionWithNoStoreOffersNothingForAStoreBackedArm() {
        var workspace = new Workspace();
        String uri = "file:///tmp/unstored.graphqls";
        workspace.didOpen(uri, 1, SOURCE);

        assertThat(completionAt(workspace, uri))
            .as("no store is not a degraded store: there is no census to complete against")
            .isEmpty();
    }

    /**
     * The argument-name fallback goes dark with the rest of them. It used to answer off the bundled
     * directive definitions the language server ships, which made it the one arm a session with no
     * facts could still serve; reading {@code graphql_directive_argument} instead means graphitron's
     * own vocabulary is rows a capture wrote, and a graph nobody has captured has none of them. The
     * trade is a second reader of one question against arg-name completion before the first capture.
     */
    @Test
    void aSessionWithNoStoreDoesNotCompleteArgumentNamesEither() {
        var workspace = new Workspace();
        String uri = "file:///tmp/unstored.graphqls";
        String source = "type Query { x: Int @service(service: {className: \"x\"}, ) }\n";
        workspace.didOpen(uri, 1, source);

        // Cursor on the space after the comma, where the next argument name would go.
        assertThat(completionAt(workspace, uri, source, new Point(0, source.indexOf(", ") + 2)))
            .isEmpty();
    }

    /**
     * A buffer that will not parse is not an obstacle to answering. Tree-sitter names the coordinate
     * under the cursor out of a tree carrying an error, and the store supplies the list, whose one
     * candidate is declared by what the graph captured, which this buffer never mentions. Nothing
     * about the open document's syntax reaches the query, which is the whole of the division of
     * labour: the invalid buffer is the question rather than a reason to decline it.
     */
    @Test
    void aBufferThatWillNotParseCompletesAgainstWhatTheGraphDeclares() {
        try (var access = StoreFixture.access(FACTS, ONE_NODE)) {
            var workspace = new Workspace();
            workspace.setStore(access);
            String uri = SourceUri.of(StoreFixture.documentFiles(FACTS, ONE_NODE).getFirst().toString());
            String broken = """
                extend type
                type Query {
                    x(id: ID @nodeId(typeName: "")): Int
                }
                """;
            workspace.didOpen(uri, 1, broken);

            assertThat(parsesCleanly(broken))
                .as("the case is about a buffer the parser refuses; a well-formed one proves nothing")
                .isFalse();

            int line = 2;
            var cursor = new Point(line, broken.split("\n")[line].indexOf("\"\"") + 1);

            assertThat(completionAt(workspace, uri, broken, cursor)).extracting(CompletionItem::getLabel)
                .as("the candidate is the graph's one node, which this buffer never mentions")
                .containsExactly("Film");
        }
    }

    /**
     * Runs {@code body} over two modules' graphs in the pool's mixed store, each its own schema file
     * over a classpath of its own: {@code api} the service corpus, {@code billing} the scalars.
     */
    private static void inTwoModules(Consumer<Modules> body) {
        FACTS.lendMixed("completion-store-wiring", null, lent -> {
            var modules = new Modules(lent);
            CapturedStore.captureInline(lent.dsl(), lent.directory(), "api", modules.api(),
                "type Query { x: Int }\n", null, List.of(ClasspathCorpus.service()));
            CapturedStore.captureInline(lent.dsl(), lent.directory(), "billing", modules.billing(),
                "type Query { y: Int }\n", null, List.of(ClasspathCorpus.scalars()));
            body.accept(modules);
            return null;
        });
    }

    /** The two modules' graphs, named after the lent one, each schema file named for its module. */
    private record Modules(FactGraphs.LentGraph lent) {

        String api() {
            return lent.graphName() + ".api";
        }

        String billing() {
            return lent.graphName() + ".billing";
        }

        StoreHandle handle(String graph) {
            return new StoreHandle(lent.dsl(), graph);
        }

        /** The module's schema file, which is stemmed by the part of its graph name after the lent one. */
        String sourceName(String graph) {
            String stem = graph.substring(lent.graphName().length() + 1);
            return SchemaSource.file(CapturedStore.fixtureFile(lent.directory(), stem)).sourceName();
        }
    }

    private static boolean parsesCleanly(String source) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        return !parser.parse(source).orElseThrow().getRootNode().hasError();
    }

    private static List<String> classNames(StoreHandle handle) {
        var bytes = SOURCE.getBytes(StandardCharsets.UTF_8);
        Point cursor = new Point(0, SOURCE.indexOf('"') + 1);
        var directive = directiveAt(bytes, cursor);
        var location = vocab().locateAt(directive, cursor, bytes).orElseThrow();
        return ClassNameCompletions.generate(vocab(), handle, CompletionContext.from(location, bytes))
            .stream().map(CompletionItem::getLabel).toList();
    }

    private static List<CompletionItem> completionAt(Workspace workspace, String uri) {
        return completionAt(workspace, uri, SOURCE, new Point(0, SOURCE.indexOf('"') + 1));
    }

    private static List<CompletionItem> completionAt(
        Workspace workspace, String uri, String source, Point cursor
    ) {
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var directive = directiveAt(bytes, cursor);
        return Completions.at(workspace, uri, directive, cursor,
            new Position(cursor.row(), cursor.column()), bytes);
    }

    private static Directives.Directive directiveAt(byte[] bytes, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var tree = parser.parse(new String(bytes, StandardCharsets.UTF_8)).orElseThrow();
        return Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected a directive at " + cursor));
    }
}

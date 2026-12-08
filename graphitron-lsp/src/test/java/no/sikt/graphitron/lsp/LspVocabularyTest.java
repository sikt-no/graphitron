package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.parsing.Behavior;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.lsp.parsing.SchemaCoordinate;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the vocabulary binds, and where a cursor lands on nothing.
 *
 * <p>Whether the overlay graphitron ships agrees with the SDL graphitron ships is
 * {@link DriftDetectionTest}'s question; this one pins the vocabulary's behaviour at its edges: an
 * overlay entry the graph does not back, a vocabulary with no surface at all, and cursor positions
 * that key no leaf.
 */
class LspVocabularyTest {

    private static LspVocabulary bundled() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * An overlay entry the graph does not back is inert rather than fatal. The vocabulary used to
     * refuse to be built at all in this case, which was tenable while it parsed a file shipped in the
     * jar; a graph that has not been captured yet would now take the whole editor down with it.
     * Whether the shipped overlay and the shipped SDL agree is asserted where that is the subject.
     */
    @Test
    void anOverlayCoordinateTheGraphDoesNotDeclareBindsNothingAndBreaksNothing() {
        var fictional = new SchemaCoordinate.DirectiveArg("notADirective", "nope");
        var overlay = Map.<SchemaCoordinate, Behavior>of(fictional, new Behavior.CatalogTableBinding());

        var vocab = FACTS.read(StoreFixture.CENSUS, graph -> LspVocabulary.load(overlay, graph.handle()));

        assertThat(vocab.overlay()).containsKey(fictional);
    }

    /** A cursor inside a directive the graph never captured keys no coordinate. */
    @Test
    void aVocabularyWithNoSurfaceResolvesNothing() {
        var empty = LspVocabulary.empty();
        String source = """
            type Foo @demo(name: "x") { id: ID }
            """;

        assertThat(leavesForDirective(empty, source, "@demo")).isEmpty();
    }

    /** A cursor on a top-level argument's key, not its value, keys no leaf. */
    @Test
    void aCursorOnAnArgumentKeyLocatesNothing() {
        String source = "type Foo @table(name: \"film\") { x: Int }\n";
        Point cursor = new Point(0, source.indexOf("name") + 1);

        assertThat(bundled().locateAt(directiveAt(source, cursor), cursor, bytes(source))).isEmpty();
    }

    /** A directive the vocabulary does not know keys no leaf, even when it parses cleanly. */
    @Test
    void aCursorInsideAnUnknownDirectiveLocatesNothing() {
        String source = "type Foo @notADirective(name: \"x\") { bar: Int }\n";
        Point cursor = new Point(0, source.indexOf("\"x\"") + 1);

        assertThat(bundled().locateAt(directiveAt(source, cursor), cursor, bytes(source))).isEmpty();
    }

    /** Inside an empty object literal in a list, outside any field, there is no leaf under the cursor. */
    @Test
    void aCursorInsideAnEmptyObjectLiteralLocatesNothing() {
        String source = "type Foo @table(name: \"film\") { bar: Int @reference(path: [{}]) }\n";
        Point cursor = new Point(0, source.indexOf("{}") + 1);

        assertThat(bundled().locateAt(directiveAt(source, cursor), cursor, bytes(source))).isEmpty();
    }

    private static Directives.Directive directiveAt(String source, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var tree = parser.parse(source).orElseThrow();
        return Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at " + cursor));
    }

    private static byte[] bytes(String source) {
        return source.getBytes(StandardCharsets.UTF_8);
    }

    private static java.util.List<LspVocabulary.Leaf> leavesForDirective(
        LspVocabulary vocabulary, String source, String directiveTokenStart
    ) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var tree = parser.parse(source).orElseThrow();
        int idx = source.indexOf(directiveTokenStart);
        if (idx < 0) throw new AssertionError("missing " + directiveTokenStart);
        var pos = pointAt(source, idx + directiveTokenStart.length() - 1);
        var directive = Directives.findContaining(tree.getRootNode(), pos)
            .orElseThrow(() -> new AssertionError("no directive at " + pos));
        return vocabulary.leafCoordinates(directive, source.getBytes(StandardCharsets.UTF_8));
    }

    private static Point pointAt(String source, int offset) {
        int line = 0, col = 0;
        for (int i = 0; i < offset; i++) {
            if (source.charAt(i) == '\n') { line++; col = 0; } else col++;
        }
        return new Point(line, col);
    }
}

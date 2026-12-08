package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.parsing.Behavior;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.lsp.parsing.Nodes;
import no.sikt.graphitron.lsp.parsing.SchemaCoordinate;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the vocabulary binds, and where a directive's shape comes from.
 *
 * <p>The overlay is a hand-written table and the shape is the graph's own capture, so this pairs a
 * caller-supplied overlay with a fact document whose SDL declares the coordinates it names. Whether the
 * overlay graphitron ships agrees with the SDL graphitron ships is {@link DriftDetectionTest}'s
 * question; this one is about the two halves fitting together at all.
 *
 * <p>{@code defects/one-of-literal-two-fields} declares a directive of an author's own rather than
 * graphitron's, which is the point: the shape comes from whatever the graph captured, so a directive
 * nobody at Sikt wrote resolves the same way {@code @table} does. The descent case reads graphitron's
 * own {@code @reference} through {@code scenarios/field-key-row}.
 */
class LspVocabularyTest {

    /** Declares an author's own directive whose argument is an input object: {@code @pickTwo(by: Pick!)}. */
    private static final String AUTHORED = "defects/one-of-literal-two-fields";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void behaviorIsBoundAtEveryCoordinateTheOverlayNames() {
        var overlay = Map.<SchemaCoordinate, Behavior>of(
            new SchemaCoordinate.DirectiveArg("pickTwo", "by"),
                new Behavior.CatalogTableBinding(),
            new SchemaCoordinate.InputField("Pick", "title"),
                new Behavior.ClassNameBinding()
        );

        var vocab = FACTS.read(AUTHORED, graph -> LspVocabulary.load(overlay, graph.handle()));

        assertThat(vocab.behaviorAt(new SchemaCoordinate.DirectiveArg("pickTwo", "by")))
            .containsInstanceOf(Behavior.CatalogTableBinding.class);
        assertThat(vocab.behaviorAt(new SchemaCoordinate.InputField("Pick", "title")))
            .containsInstanceOf(Behavior.ClassNameBinding.class);
    }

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

    /**
     * List-fanout pin: a directive arg whose AST value is a
     * {@code list_value} fans out to one {@link LspVocabulary.Leaf} per
     * scalar element. The leaf's {@code valueNode} is always the scalar
     * element node, never the enclosing list; consumers downstream
     * ({@code Diagnostics.validateCatalogColumn},
     * {@code Hovers.richerHover}) treat the leaf value as a single
     * scalar, so the contract has to hold at emit time.
     */
    @Test
    void leafCoordinates_listValueFansOutOneLeafPerElement() {
        String source = """
            type Foo implements Node @table(name: "film") @node(keyColumns: ["a", "b"]) {
                id: ID
            }
            """;

        var leaves = leavesForDirective(BundledVocabulary.get(), source, "@node");

        var nodeArgLeaves = leaves.stream()
            .filter(l -> l.coord() instanceof SchemaCoordinate.DirectiveArg da
                && da.directive().equals("node")
                && da.arg().equals("keyColumns"))
            .toList();
        assertThat(nodeArgLeaves).hasSize(2);
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        assertThat(nodeArgLeaves)
            .extracting(l -> Nodes.unquote(Nodes.text(l.valueNode(), bytes)))
            .containsExactly("a", "b");
        // The leaves carry the scalar element node, not the enclosing list_value.
        assertThat(nodeArgLeaves)
            .allMatch(l -> !"list_value".equals(l.valueNode().getType()));
    }

    /** The descent follows the captured input-object tree however deep an author nests a literal. */
    @Test
    void leafCoordinatesDescendTheCapturedInputObjectTree() {
        String source = """
            type Foo { id: ID @reference(path: [{condition: {className: "x"}}]) }
            """;

        var vocabulary = FACTS.read(StoreFixture.CENSUS, graph -> LspVocabulary.load(graph.handle()));
        var leaves = leavesForDirective(vocabulary, source, "@reference");

        assertThat(leaves).extracting(LspVocabulary.Leaf::coord)
            .contains(new SchemaCoordinate.InputField("ExternalCodeReference", "className"));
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

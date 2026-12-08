package no.sikt.graphitron.lsp;

import org.junit.jupiter.api.extension.RegisterExtension;
import no.sikt.graphitron.model.test.FactGraphs;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.completions.ArgMappingCompletions;
import no.sikt.graphitron.lsp.completions.CompletionContext;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.read.StoreHandle;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * argMapping completion: the left side offers the named method's parameter names out of
 * {@code code_method_parameter}, the right side offers the enclosing field's GraphQL argument names
 * read off the buffer, and dot-paths defer. All single-line / ASCII, so the LSP character column
 * equals the tree-sitter byte column.
 */
class ArgMappingCompletionsTest {

    private static LspVocabulary vocab() {
        return BundledVocabulary.get(FACTS);
    }

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String CLASS = "no.sikt.graphitron.rewrite.test.services.ArgMappedService";
    private static final String NAMELESS = "no.sikt.graphitron.rewrite.test.nameless.NamelessService";

    /** A document captured over a classpath that lacks the classpath corpus's service classes. */
    private static final String LIBRARY_ONLY = "defects/type-backing-partition-library-named";

    @Test
    void leftSideOffersMethodParameterNames() {
        String source = field("argMapping: \"\"");
        int col = source.indexOf("argMapping: \"") + "argMapping: \"".length();

        // Declaration order, which is the order an author reads the parameter list in.
        assertThat(corpus(source, col)).containsExactly("film", "limit");
    }

    /**
     * Every overload's parameter names, deduplicated. The schema names a method by name alone, so no
     * reading can say which overload an author meant; the projection resolved to whichever came first,
     * which quietly hid the other one's names.
     */
    @Test
    void leftSideOffersEveryOverloadsParameterNames() {
        String source = field(CLASS, "pick", "argMapping: \"\"");
        int col = source.indexOf("argMapping: \"") + "argMapping: \"".length();

        assertThat(corpus(source, col)).containsExactly("film", "limit");
    }

    @Test
    void leftSideSuppressedWhenParameterNamesAbsent() {
        String source = field(NAMELESS, "compute", "argMapping: \"\"");
        int col = source.indexOf("argMapping: \"") + "argMapping: \"".length();

        assertThat(corpus(source, col)).isEmpty();
    }

    @Test
    void leftSideSuppressedWhenTheClassWasNeverWalked() {
        String source = field("argMapping: \"\"");
        int col = source.indexOf("argMapping: \"") + "argMapping: \"".length();

        // A graph read over the classpath-fixture library alone, which does not hold the class.
        List<String> labels = FACTS.read(LIBRARY_ONLY, graph -> labels(graph.handle(), source, col));
        assertThat(labels).isEmpty();
    }

    @Test
    void rightSideOffersEnclosingFieldArguments() {
        String source = field("argMapping: \"film: \"");
        int col = source.indexOf("film: ") + "film: ".length();

        assertThat(corpus(source, col))
            .containsExactlyInAnyOrder("first", "after");
    }

    @Test
    void rightSideDefersOnDotPath() {
        String source = field("argMapping: \"film: after.\"");
        int col = source.indexOf("after.") + "after.".length();

        assertThat(corpus(source, col)).isEmpty();
    }

    /** The labels at {@code col} against the classpath corpus, read the way a run reads it. */
    private static List<String> corpus(String source, int col) {
        return FACTS.read(StoreFixture.CENSUS, graph -> labels(graph.handle(), source, col));
    }

    /**
     * Field carrying GraphQL args {@code first} / {@code after} and a @service whose argMapping
     * content is supplied by the caller.
     */
    private static String field(String argMapping) {
        return field(CLASS, "compute", argMapping);
    }

    private static String field(String className, String method, String argMapping) {
        return "type Query { f(first: Int, after: String): Int "
            + "@service(service: {className: \"" + className + "\", method: \"" + method + "\", "
            + argMapping + "}) }\n";
    }

    private static List<String> labels(StoreHandle handle, String source, int col) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var cursor = new Point(0, col);
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor"));
        var locOpt = vocab().locateAt(directive, cursor, bytes);
        if (locOpt.isEmpty()) return List.of();
        var context = CompletionContext.from(locOpt.get(), bytes);
        return ArgMappingCompletions.generate(
                vocab(), handle, context, directive, cursor, new Position(0, col), bytes)
            .stream().map(CompletionItem::getLabel).toList();
    }
}

package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.completions.ArgNameCompletions;
import no.sikt.graphitron.lsp.parsing.Directives;
import no.sikt.graphitron.lsp.parsing.GraphqlLanguage;
import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Argument-name completion off the SDL census. Pins the two cursor-position cases: top-level (cursor
 * inside a directive's parens but not on any argument) and nested (cursor inside a nested
 * {@code object_value} but not on any object_field).
 *
 * <p>Every graph captures graphitron's bundled directive vocabulary, which capture reads like any
 * schema file, and an author's own directives come back through the same relation, so the cases
 * below are the same query with a different name in it, where the incumbent had a bundled arm and a
 * user arm that behaved differently. The bundled cases read the census document; the user-declared
 * ones read documents declaring directives of their own: {@code @paged}, taking scalars, and
 * {@code @pickTwo}, taking an input object.
 */
class ArgNameCompletionsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** Declares {@code @paged(defaultFirstValue: Int, pagedName: String)}. */
    private static final String PAGED = "scenarios/directive-deprecation";

    @Test
    void cursorAfterCommaCompletesRemainingArgNames() {
        // @service(service: {...}, |) — cursor after the trailing comma. Tree-sitter parses the
        // directive's outer node to include the trailing comma + closing paren when at least one
        // well-formed arg is present. The user-facing scenario: developer typed the first arg +
        // comma, expects completion on the next arg name.
        String source = """
            type Foo {
                bar: Int @service(service: {className: "x"}, )
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        // Cursor on the space after the comma.
        int col = lines[line].indexOf(", ") + 2;

        // @service has two args: service (already present) + contextArguments.
        assertThat(labels(source, new Point(line, col))).contains("contextArguments");
    }

    @Test
    void cursorBetweenObjectBracesCompletesInputFieldNames() {
        // @reference(path: [{|}]) — cursor in the empty object_value; the input type at this nesting
        // level is ReferenceElement, so the completions are its three fields.
        String source = """
            type Foo {
                bar: Int @reference(path: [{}])
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf("{}") + 1;

        assertThat(labels(source, new Point(line, col)))
            .containsExactlyInAnyOrder("condition", "key", "table");
    }

    @Test
    void cursorInsideNestedObjectCompletesEcrFieldNames() {
        // @reference(path: [{condition: {|}}]) — cursor in the inner ExternalCodeReference's
        // object_value, two descents down from the directive's own argument.
        String source = """
            type Foo {
                bar: Int @reference(path: [{condition: {}}])
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf("condition: {") + "condition: {".length();

        assertThat(labels(source, new Point(line, col)))
            .containsExactlyInAnyOrder("className", "method", "argMapping");
    }

    @Test
    void cursorOnUnknownDirectiveReturnsEmpty() {
        // A fixture that parses cleanly (parens claimed because there is a well-formed arg) but names
        // a directive no capture read. Arg-name completion does not fire: the unknown-directive
        // diagnostic surfaces the typo.
        String source = """
            type Foo @notADirective(name: "x") { bar: Int }
            """;
        // Cursor on the closing paren, which is inside the outer node but outside the only arg.
        int col = source.indexOf(") ") + 1;

        assertThat(labels(source, new Point(0, col))).isEmpty();
    }

    @Test
    void cursorOnArgValueReturnsEmpty() {
        // Cursor on the value side of a known arg — value completers own this position.
        String source = """
            type Foo @table(name: "") { bar: Int }
            """;
        int col = source.indexOf("\"\"") + 1;

        assertThat(labels(source, new Point(0, col))).isEmpty();
    }

    /**
     * A directive the schema declares itself is one more row of the same relation, offered in
     * declaration order, where the incumbent read a projection of user directives that carried the
     * names and nothing else.
     */
    @Test
    void aUserDeclaredDirectivesArgumentsAreOfferedLikeAnyOthers() {
        String source = """
            type Query {
                films: [String!]! @paged(defaultFirstValue: 1, )
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf(", ") + 2;

        assertThat(labels(PAGED, source, new Point(line, col)))
            .containsExactly("defaultFirstValue", "pagedName");
    }

    /**
     * Nesting works for an author's own input type. The incumbent descended only under bundled
     * directives, because the user-directive projection held no input-object shapes; one relation for
     * both makes that asymmetry unrepresentable rather than fixed.
     */
    @Test
    void aUserDeclaredDirectiveNestsIntoItsInputType() {
        String source = """
            type Query {
                both: String @pickTwo(by: { })
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf("{ }") + 2;

        assertThat(labels("defects/one-of-literal-two-fields", source, new Point(line, col)))
            .containsExactly("title", "length");
    }

    /**
     * An object literal written on an argument whose type is a scalar has no fields to offer. The
     * kind check is what says so: {@code graphql_field} holds output fields under the same shape, so
     * only the join to the type's kind keeps the descent inside input objects.
     */
    @Test
    void anObjectLiteralOnAScalarArgumentReturnsEmpty() {
        String source = """
            type Query {
                films: [String!]! @paged(defaultFirstValue: { })
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf("{ }") + 2;

        assertThat(labels(PAGED, source, new Point(line, col))).isEmpty();
    }

    /**
     * The vocabulary is the graph's. A graph the store holds nothing for completes nothing, which is
     * the same answer the pre-build state gave when there was no snapshot to consult.
     */
    @Test
    void aGraphThatCapturedNothingCompletesNothing() {
        String source = """
            type Foo {
                bar: Int @service(service: {className: "x"}, )
            }
            """;
        var lines = source.split("\n");
        int line = 1;
        int col = lines[line].indexOf(", ") + 2;

        List<String> labels = FACTS.read(StoreFixture.CENSUS, graph -> labels(
            new StoreHandle(graph.handle().dsl(), "nothing-captured-here"), source, new Point(line, col)));
        assertThat(labels).isEmpty();
    }

    /** The labels offered over the census document's graph, which declares no directive of its own. */
    private static List<String> labels(String source, Point cursor) {
        return labels(StoreFixture.CENSUS, source, cursor);
    }

    private static List<String> labels(String path, String source, Point cursor) {
        return FACTS.read(path, graph -> labels(graph.handle(), source, cursor));
    }

    private static List<String> labels(StoreHandle handle, String source, Point cursor) {
        var parser = new Parser();
        parser.setLanguage(GraphqlLanguage.get());
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var tree = parser.parse(source).orElseThrow();
        var directive = Directives.findContaining(tree.getRootNode(), cursor)
            .orElseThrow(() -> new AssertionError("expected directive at cursor " + cursor));
        var lspPos = new Position(cursor.row(), cursor.column());
        return ArgNameCompletions.generate(LspVocabulary.load(handle), handle, directive, cursor, lspPos, bytes)
            .stream().map(CompletionItem::getLabel).toList();
    }
}

package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.definition.IntraSchemaDefinitions;
import no.sikt.graphitron.lsp.state.Workspace;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import io.github.treesitter.jtreesitter.Point;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Goto-definition for intra-schema type references: cursor on a {@code named_type}
 * reference jumps to the canonical {@code type Foo { ... }} declaration. When an open
 * buffer declares the type the jump lands on the live tree-sitter name span; when none
 * does it falls back to the declaration sites the graph's capture recorded. Drives
 * a real {@link Workspace} (open the files, issue the request) and asserts the returned
 * {@link Location}'s URI and range, not any walk internals.
 *
 * <p>The fallback arms read a fact document's graph and its rendered file, so a position
 * asserted below is where a parse found the declaration, never a coordinate a fixture asserted
 * into a map: {@code scenarios/field-key-row} declares Film, and
 * {@code scenarios/extension-before-declaration} extends it on a line above its base.
 */
class IntraSchemaDefinitionTest {

    private static final String KEY_ROW = StoreFixture.CENSUS;
    private static final String EXTENSION_FIRST = "scenarios/extension-before-declaration";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void fieldTypeReferenceResolvesWithinSameFile() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Query {
              films: [Film!]!
            }

            type Film {
              title: String
            }
            """);

        var loc = compute(ws, uri, "Film!").orElseThrow();
        assertThat(loc.getUri()).isEqualTo(uri);
        // Lands on the "Film" name token of "type Film", line 4 (zero-based).
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(4);
        assertThat(loc.getRange().getStart().getCharacter()).isEqualTo(5);
        assertThat(loc.getRange().getEnd().getCharacter()).isEqualTo(9);
    }

    @Test
    void fieldTypeReferenceResolvesAcrossFiles() {
        var ws = new Workspace();
        String queryUri = "file:///query.graphqls";
        String filmUri = "file:///film.graphqls";
        ws.didOpen(queryUri, 1, """
            type Query {
              films: [Film!]!
            }
            """);
        ws.didOpen(filmUri, 1, """
            type Film {
              title: String
            }
            """);

        var loc = compute(ws, queryUri, "Film!").orElseThrow();
        assertThat(loc.getUri()).isEqualTo(filmUri);
        assertThat(loc.getRange().getStart().getLine()).isZero();
    }

    @Test
    void implementsInterfaceResolves() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        // Reference before declaration so the token targets the `implements`
        // reference, not the `interface Node` declaration name.
        ws.didOpen(uri, 1, """
            type Film implements Node {
              id: ID!
            }

            interface Node {
              id: ID!
            }
            """);

        var loc = compute(ws, uri, "Node {").orElseThrow();
        assertThat(loc.getUri()).isEqualTo(uri);
        // Lands on the "Node" name of "interface Node", line 4 (zero-based).
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(4);
    }

    @Test
    void unionMemberResolves() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Film {
              title: String
            }

            union SearchResult = Film
            """);

        var loc = compute(ws, uri, "Film\n").orElseThrow();
        assertThat(loc.getUri()).isEqualTo(uri);
        assertThat(loc.getRange().getStart().getLine()).isZero();
    }

    @Test
    void inputFieldTypeResolves() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            input FilmFilter {
              category: CategoryInput
            }

            input CategoryInput {
              name: String
            }
            """);

        var loc = compute(ws, uri, "CategoryInput").orElseThrow();
        assertThat(loc.getUri()).isEqualTo(uri);
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(4);
    }

    @Test
    void builtinScalarReferenceReturnsEmpty() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Film {
              title: String
            }
            """);

        assertThat(compute(ws, uri, "String")).isEmpty();
    }

    @Test
    void unknownTypeReferenceReturnsEmpty() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Query {
              missing: Missing
            }
            """);

        assertThat(compute(ws, uri, "Missing")).isEmpty();
    }

    @Test
    void cursorOnDeclarationNameReturnsEmpty() {
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Film {
              title: String
            }
            """);

        // Cursor on the "Film" of "type Film" is a declaration name, not a
        // named_type reference, so the provider does not engage.
        assertThat(compute(ws, uri, "Film {")).isEmpty();
    }

    @Test
    void definitionWinsOverExtension() {
        var ws = new Workspace();
        String defUri = "file:///film.graphqls";
        String extUri = "file:///film-ext.graphqls";
        String refUri = "file:///query.graphqls";
        ws.didOpen(extUri, 1, """
            extend type Film {
              rentalRate: Float
            }
            """);
        ws.didOpen(defUri, 1, """
            type Film {
              title: String
            }
            """);
        ws.didOpen(refUri, 1, """
            type Query {
              films: [Film!]!
            }
            """);

        var loc = compute(ws, refUri, "Film!").orElseThrow();
        // The canonical "type Film" definition, never the "extend type Film".
        assertThat(loc.getUri()).isEqualTo(defUri);
    }

    /**
     * A session outside a build resolves every reference the workspace declares. The
     * asymmetry with the two providers that jump into the Java tree is the point: those
     * have nothing to say without a store and decline at the top, while this one's
     * authoritative arm is the buffer and only its on-disk fallback needs the store.
     */
    @Test
    void aSessionWithNoStoreAccessStillResolvesWithinOpenBuffers() {
        var ws = new Workspace();
        String queryUri = "file:///query.graphqls";
        String filmUri = "file:///film.graphqls";
        ws.didOpen(queryUri, 1, "type Query { films: [Film!]! }\n");
        ws.didOpen(filmUri, 1, "type Film { title: String }\n");

        var loc = IntraSchemaDefinitions
            .compute(ws, Optional.empty(), queryUri, cursorOn(ws, queryUri, "Film!"))
            .orElseThrow();
        assertThat(loc.getUri()).isEqualTo(filmUri);
    }

    @Test
    void resolvesViaCapturedSiteWhenDeclaringFileNotOpen() {
        // Only the referencing file is open; the document declaring Film is on disk and in no
        // buffer. Its captured declaration site carries the position, so the jump resolves
        // workspace-wide rather than silently no-opping.
        var ws = new Workspace();
        String refUri = "file:///ref.graphqls";
        ws.didOpen(refUri, 1, "type Ref { films: [Film!]! }\n");
        var doc = RenderedDocument.of(FACTS, KEY_ROW);

        var loc = compute(ws, refUri, "Film!", KEY_ROW).orElseThrow();
        assertThat(loc.getUri()).isEqualTo(doc.uri());
        // The store holds the line 1-based and this surface converts.
        assertThat(loc.getRange().getStart().getLine()).isEqualTo(doc.lineOf("type Film @table"));
        assertThat(loc.getRange().getStart().getCharacter()).isZero();
    }

    @Test
    void openBufferDeclarationWinsOverCapturedSite() {
        // Precedence: the declaring file is open, and the buffer holds an edit that moved
        // the declaration, so the live tree-sitter span answers rather than the position
        // the last capture recorded for the same file.
        var ws = new Workspace();
        String refUri = "file:///ref.graphqls";
        ws.didOpen(refUri, 1, "type Ref { films: [Film!]! }\n");
        var doc = RenderedDocument.of(FACTS, KEY_ROW);
        assertThat(doc.lineOf("type Film @table")).as("the captured site is not line 0").isPositive();
        ws.didOpen(doc.uri(), 1, "type Film { title: String }\n");

        var loc = compute(ws, refUri, "Film!", KEY_ROW).orElseThrow();
        assertThat(loc.getUri()).isEqualTo(doc.uri());
        // The edited buffer declares Film on line 0.
        assertThat(loc.getRange().getStart().getLine()).isZero();
    }

    @Test
    void capturedBaseDeclarationWinsOverItsExtension() {
        // The extension is written first, so document order and merge order disagree: the
        // jump lands on the base definition because merge order puts it first, not because
        // it came first in the file.
        var ws = new Workspace();
        String refUri = "file:///ref.graphqls";
        ws.didOpen(refUri, 1, "type Ref { films: [Film!]! }\n");
        var doc = RenderedDocument.of(FACTS, EXTENSION_FIRST);

        var loc = compute(ws, refUri, "Film!", EXTENSION_FIRST).orElseThrow();
        assertThat(loc.getRange().getStart().getLine())
            .isEqualTo(doc.lineOf("type Film @table"))
            .isGreaterThan(doc.lineOf("extend type Film"));
    }

    /**
     * A type graphitron's own bundled directive definitions declare. Capture reads that
     * file like any other schema file, but under a source name that is no file an editor
     * can open, and the jump declines rather than handing back a URI built from a classpath
     * resource name.
     */
    @Test
    void aTypeDeclaredOnlyInTheBundledDirectiveSourceDoesNotJump() {
        var ws = new Workspace();
        String refUri = "file:///ref.graphqls";
        ws.didOpen(refUri, 1, "type Ref { handler: ErrorHandler }\n");

        assertThat(compute(ws, refUri, "ErrorHandler", KEY_ROW)).isEmpty();
    }

    @Test
    void noOpenDeclarationAndNoCapturedSiteReturnsEmpty() {
        // Neither-source: the type is declared in no open buffer and the graph captured no
        // site for it, so the provider preserves its no-op.
        var ws = new Workspace();
        String uri = "file:///schema.graphqls";
        ws.didOpen(uri, 1, """
            type Query {
              missing: Missing
            }
            """);

        assertThat(compute(ws, uri, "Missing", KEY_ROW)).isEmpty();
    }

    /**
     * Resolve the cursor onto the first occurrence of {@code token}; the open-buffer arms
     * run with no store at all, so they exercise the tree-sitter path alone with no
     * fallback in play.
     */
    private static Optional<Location> compute(Workspace ws, String uri, String token) {
        return IntraSchemaDefinitions.compute(ws, Optional.empty(), uri, cursorOn(ws, uri, token));
    }

    private static Optional<Location> compute(Workspace ws, String uri, String token, String document) {
        return FACTS.read(document, graph ->
            IntraSchemaDefinitions.compute(ws, Optional.of(graph.handle()), uri, cursorOn(ws, uri, token)));
    }

    private static Point cursorOn(Workspace ws, String uri, String token) {
        String source = ws.withView(uri, null,
            v -> new String(v.source(), java.nio.charset.StandardCharsets.UTF_8));
        if (source == null) {
            throw new AssertionError("uri '" + uri + "' is not open");
        }
        int idx = source.indexOf(token);
        if (idx < 0) {
            throw new AssertionError("token '" + token + "' not in source of " + uri);
        }
        int line = 0;
        int lineStart = 0;
        for (int i = 0; i < idx; i++) {
            if (source.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        int col = (idx - lineStart) + 1; // land inside the token, not on its first edge
        return new Point(line, col);
    }
}

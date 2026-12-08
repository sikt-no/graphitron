package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.inlay.InlayHints;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.InlayHintConfig;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.InlayHint;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The inferred-directive arm's {@code @table} passes, over fact documents. Both of them, the one
 * that fills in an argument a present directive omitted and the one that renders the whole
 * directive at a site carrying none, read the binding relation the column-match classifier stands
 * on rather than a name-keyed classification the generator pass shipped.
 *
 * <p>Every case runs against the store alone, which is the point of the move as much as it is the
 * marker of where the answer comes from: these overlays appear in a session that has captured a
 * schema and has no successful generator pass behind it, where before they waited for one.
 *
 * <p>Two silences are deliberately not asserted, because neither is the arm's claim to make. A
 * directiveless object reached from a field of a scoped type resolves its fields against the parent's
 * own row, and a type produced by a class-returning field resolves them against that class's members;
 * both are bound as surely as {@code @table} binds anything, and neither names a directive. The
 * relation this arm reads is keyed on {@code @table} applications and carries no producer-derived
 * binding, so an unmarked type of either kind means "no relation answers yet" rather than "not
 * bound", and pinning either would take a derivation that does not exist. The prohibition lives in
 * the arm's own javadoc, where it outlives this test.
 *
 * <p>The {@code @field} pass has a sibling of its own, reading the store as these cases do:
 * {@code InferredFieldHintsTest}.
 */
class InferredTableHintsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * {@code Film} bound to film, and {@code FilmNode} bound to film too, which is what tells an
     * answer read from the capture apart from one derived from the buffer's own type name.
     */
    private static final String KEYS = StoreFixture.CENSUS;
    /** {@code Orphan}, a type nothing reaches. */
    private static final String UNREACHED = "defects/type-backing-closure";
    /** {@code Venue}, bound to a bare name two schemas declare. */
    private static final String SITE_TABLES = "undecided/field-column-table";

    @Test
    void theNameShownIsTheCapturedBindingRatherThanTheTypeName() {
        // FilmNode is bound to film. A renderer deriving the value from the buffer would say "filmnode".
        var file = file("""
            type FilmNode @table {
                id: ID!
            }
            """);
        assertThat(labels(KEYS, file)).contains("name: \"film\"");
    }

    @Test
    void anAuthoredNameSilencesBothPasses() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(labels(KEYS, file))
            .as("the argument is in the buffer, so there is nothing to fill in, and the directive"
                + " is in the buffer, so there is nothing to render whole")
            .isEmpty();
    }

    @Test
    void anExtensionSiteResolvesThroughTheBaseDeclarationsBinding() {
        // The absent pass's real subject. A binding is a property of the type rather than of the
        // declaration the cursor is in, so an extension whose base carries @table in another file
        // is table-bound at a site that carries no directive at all.
        var file = file("""
            extend type Film {
                rating: String
            }
            """);
        assertThat(labels(KEYS, file)).containsExactly("@table(name: \"film\")");
    }

    @Test
    void anExtensionCarryingTheDirectiveItselfGetsTheArgumentInstead() {
        var file = file("""
            extend type Film @table {
                rating: String
            }
            """);
        assertThat(labels(KEYS, file))
            .as("the whole-directive overlay is for a site with no directive; this one has one")
            .containsExactly("name: \"film\"");
    }

    @Test
    void aTypeNoFieldEverReachesGetsNeitherPass() {
        // Orphan is declared standing alone: no @table, and no field returns it, so nothing gives its
        // fields a row to resolve against. That is what makes this silence assertable, and it is
        // narrower than it looks; see the class javadoc.
        var file = file("""
            type Orphan {
                id: ID
            }
            """);
        assertThat(labels(UNREACHED, file)).isEmpty();
    }

    @Test
    void aRootTypeGetsNoOverlay() {
        // Roots classify before any table binding is read, and the relation masks the three names.
        // Without that, every schema's Query would wear an invented @table(name: "query").
        var file = file("""
            type Query {
                placeholder: Int
            }
            """);
        assertThat(labels(KEYS, file)).isEmpty();
    }

    @Test
    void anAmbiguousBindingRendersNothing() {
        // Two schemas declare a table named event, so there is no value inference would fill in.
        // Showing either would tell the author graphitron resolved something it declined to.
        var file = file("""
            type Venue @table {
                name: String
            }
            """);
        assertThat(labels(SITE_TABLES, file)).isEmpty();
    }

    @Test
    void noOverlaysWithoutAStore() {
        var file = file("""
            type Customer @table {
                firstName: String
            }
            """);
        assertThat(InlayHints.compute(config(), file, Optional.empty(), fullRange())).isEmpty();
    }

    // ===== Helpers =====

    private static List<String> labels(String document, FileSnapshot file) {
        return FACTS.read(document, graph -> InlayHints.compute(config(), file, Optional.of(graph.handle()), fullRange()))
            .stream().map(InferredTableHintsTest::labelOf).toList();
    }

    private static String labelOf(InlayHint hint) {
        var either = hint.getLabel();
        return either.isLeft() ? either.getLeft() : either.getRight().toString();
    }

    /** The inferred-directive toggle alone, so no other arm's label can be mistaken for an overlay. */
    private static InlayHintConfig config() {
        return new InlayHintConfig(true, false, false, false);
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }

    private static Range fullRange() {
        return new Range(new Position(0, 0), new Position(10_000, 0));
    }
}

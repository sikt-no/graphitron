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
 * The inferred-directive arm's {@code @field} pass, over fact documents. What it fills in is the
 * member the field's own name reaches, which the store answers in two relations: the column-match
 * classifier where the site resolves against a table, and the class member-slot rule where it
 * resolves against a class. Neither has a generator pass behind it, so every case here runs against
 * the store alone, as the {@code @table} pass's cases do in {@code InferredTableHintsTest}.
 *
 * <p>An overlay's text is usually the field's own name, because both arms resolve <em>by</em> that name,
 * so what most cases here turn on is whether an overlay appears at all. That is the signal an author
 * reads: a bare {@code @field} with an overlay beside it resolved, and one without did not. Two cases
 * carry more than presence. The path case renders a column the parent's own table does not have, so
 * the text is evidence of where the resolution ran. The masked case has a column under it and shows
 * nothing, which is what makes the arm a reader of the reduction rather than of the raw classifier.
 */
class InferredFieldHintsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A table-bound parent with a matching field, a field naming no column and one with a path. */
    private static final String COLUMNS = "defects/field-target-column";
    /** A field a {@code @service} claims over a column of its parent's table. */
    private static final String CLAIMED = "defects/column-match-claim-bound-table";
    /** Types a producer grounds on a bean and on a generated row class. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";

    @Test
    void aBareFieldDirectiveShowsTheColumnItsNameResolvedTo() {
        var file = file("""
            type Film @table(name: "film") {
                title: String @field
            }
            """);
        assertThat(labels(COLUMNS, file)).containsExactly("name: \"title\"");
    }

    @Test
    void aNameNoColumnAnswersRendersNothing() {
        // The whole value of the overlay's absence: `titel` names no column of `film`, so
        // graphitron reads nothing here and the arm says nothing rather than echoing the field name.
        var file = file("""
            type Film @table(name: "film") {
                titel: String @field
            }
            """);
        assertThat(labels(COLUMNS, file)).isEmpty();
    }

    @Test
    void anAuthoredNameLeavesNothingToFillIn() {
        var file = file("""
            type Film @table(name: "film") {
                title: String @field(name: "title")
            }
            """);
        assertThat(labels(COLUMNS, file)).isEmpty();
    }

    /**
     * The reduction is what the arm reads, and this is the case that shows it. {@code title} is a
     * column of {@code film}, so the structural classifier reaches the coordinate and its raw reading
     * survives; {@code @service} claims the field, so the generator reads no column at all, and an
     * overlay naming one would tell the author graphitron resolved something it does not use.
     */
    @Test
    void anAuthoredClaimSilencesTheOverlayOverItsOwnColumn() {
        var file = file("""
            type Served @table(name: "film") {
                title: String @field
            }
            """);
        assertThat(labels(CLAIMED, file)).isEmpty();
    }

    /**
     * The relation the column arm stands on resolves the site rather than the parent, so an authored
     * path moves the match with it. {@code film} has no {@code name} column and {@code language} does:
     * an overlay here is only possible against the path's terminal table.
     */
    @Test
    void anAuthoredPathResolvesTheNameAtItsTerminalTable() {
        var file = file("""
            type Film @table(name: "film") {
                plainKey: String @field @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        assertThat(labels(COLUMNS, file))
            .as("the parent's own table has no such column, so this overlay is the terminal's")
            .containsExactly("name: \"name\"");
    }

    @Test
    void aClassBackedParentResolvesAMemberRatherThanAColumn() {
        // Nothing binds FilmBeanView to a table; a producer grounds it on a bean, and `title` is a
        // slot that bean offers through its accessor.
        var file = file("""
            type FilmBeanView {
                title: String @field
            }
            """);
        assertThat(labels(BACKINGS, file)).containsExactly("name: \"title\"");
    }

    @Test
    void aNameTheBackingClassDoesNotOfferRendersNothing() {
        var file = file("""
            type FilmBeanView {
                unmatched: String @field
            }
            """);
        assertThat(labels(BACKINGS, file)).isEmpty();
    }

    /**
     * {@code FilmRow} is grounded on the row type jOOQ generated for {@code film}, so it reads its
     * fields off that table's record, and the target column states the column a name written in it
     * reads, as it does for a {@code @table} type.
     */
    @Test
    void aParentScopedThroughItsBackingRowTypeNamesItsColumn() {
        var file = file("""
            type FilmRow {
                title: String @field
            }
            """);
        assertThat(labels(BACKINGS, file)).containsExactly("name: \"title\"");
    }

    @Test
    void anExtensionSiteResolvesThroughTheBaseDeclarationsBinding() {
        // A binding is a property of the type rather than of the declaration the cursor is in, so a
        // field of an extension resolves against the base declaration's table. The @table overlay the
        // directiveless extension also earns is the sibling pass's subject, not this one's.
        var file = file("""
            extend type Film {
                title: String @field
            }
            """);
        assertThat(labels(COLUMNS, file)).contains("name: \"title\"");
    }

    @Test
    void noOverlaysWithoutAStore() {
        var file = file("""
            type Film @table(name: "film") {
                title: String @field
            }
            """);
        assertThat(InlayHints.compute(config(), file, Optional.empty(), fullRange())).isEmpty();
    }

    // ===== Helpers =====

    private static List<String> labels(String document, FileSnapshot file) {
        return FACTS.read(document, graph -> InlayHints.compute(config(), file, Optional.of(graph.handle()), fullRange()))
            .stream().map(InferredFieldHintsTest::labelOf).toList();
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

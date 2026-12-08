package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.inlay.InlayHints;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.InlayHintConfig;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The inlay-hint provider's label arm, over fact documents. A type is labelled with what it holds,
 * the table whose rows it holds or the class whose instances it does, and a field with what it
 * reads, its column, the method it calls or the table its statement lands on. Each label names a
 * fact a stored relation states, never a category.
 */
class LabelHintsTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A table type, its column, a split onto another table and a field calling a method. */
    private static final String KEYS = StoreFixture.CENSUS;
    /** A root field returning a union of table types. */
    private static final String UNION_ROOT = "scenarios/condition-participant";
    /** Types a producer grounds once and twice over, and a root of producers. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";
    /** {@code Orphan}, a type nothing reaches. */
    private static final String UNREACHED = "defects/type-backing-closure";

    @Test
    void aTableTypeIsLabelledWithItsTableAndAFieldWithItsColumn() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(labels(KEYS, file, fullRange())).containsExactly("film", "film.title");
    }

    @Test
    void anObjectFieldIsLabelledWithTheTableItsStatementLandsOn() {
        var file = file("""
            type Film @table(name: "film") {
                languageSplit: Language @splitQuery @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        assertThat(labels(KEYS, file, fullRange())).containsExactly("film", "→ language");
    }

    @Test
    void aRootFieldReturningAUnionIsLabelledWithItsMembersTables() {
        // The producer lifts records of several tables, so the members binding one answer.
        var file = file("""
            type Query {
                stockByLanguage(filter: LanguageStockFilter): [LanguageStock!]!
            }
            """);
        assertThat(labels(UNION_ROOT, file, fullRange())).containsExactly("→ film, inventory");
    }

    @Test
    void aServiceFieldIsLabelledWithTheMethodItCalls() {
        var file = file("""
            type Film @table(name: "film") {
                titleUppercase: String @service(service: {className: "no.sikt.graphitron.rewrite.test.services.FilmService", method: "titleUppercase"})
            }
            """);
        assertThat(labels(KEYS, file, fullRange())).containsExactly("film", "FilmService.titleUppercase");
    }

    @Test
    void aTypeAProducerReturnsIsLabelledWithTheClassItHolds() {
        // Its field reads an accessor on the instance, which is no column to name.
        var file = file("""
            type FilmCard {
                title: String
            }
            """);
        assertThat(labels(BACKINGS, file, fullRange())).containsExactly("TitleRecord");
    }

    @Test
    void aTypeHoldingTwoClassesGetsNoLabel() {
        // A label has room for one answer; the hover lists both.
        var file = file("""
            type Contested {
                title: String
            }
            """);
        assertThat(labels(BACKINGS, file, fullRange())).isEmpty();
    }

    @Test
    void aTypeNothingReachesGetsNoLabel() {
        var file = file("""
            type Orphan {
                id: ID
            }
            """);
        assertThat(labels(UNREACHED, file, fullRange())).isEmpty();
    }

    @Test
    void aRootTypeHoldsNothingToLabel() {
        var file = file("""
            type Query { placeholder: Int }
            """);
        assertThat(labels(BACKINGS, file, fullRange())).isEmpty();
    }

    @Test
    void onlyDeclarationsInTheVisibleRangeAreQueried() {
        var file = file("""
            type FilmCard {
                title: String
            }
            type Film @table(name: "film") {
                title: String
            }
            """);
        // A range holding the second declaration only: the arm collects its sites before asking
        // the store anything, so the first type, which has a label of its own, is not merely
        // unrendered but never asked about.
        var visible = new Range(new Position(3, 0), new Position(5, 1));
        assertThat(labels(BACKINGS, file, visible)).containsExactly("film", "film.title");
    }

    @Test
    void noLabelsWithoutAStore() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        var hints = InlayHints.compute(config(), file, Optional.empty(), fullRange());
        assertThat(hints).isEmpty();
    }

    // ===== Test helpers =====

    /** The label arm alone: the inferred-directive arm has a test class of its own. */
    private static InlayHintConfig config() {
        return new InlayHintConfig(false, true, false, false);
    }

    private static List<String> labels(String document, FileSnapshot file, Range visible) {
        return FACTS.read(document, graph -> InlayHints.compute(config(), file, Optional.of(graph.handle()), visible))
            .stream()
            .map(hint -> {
                var either = hint.getLabel();
                return either.isLeft() ? either.getLeft() : either.getRight().toString();
            })
            .toList();
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }

    private static Range fullRange() {
        return new Range(new Position(0, 0), new Position(10_000, 0));
    }
}

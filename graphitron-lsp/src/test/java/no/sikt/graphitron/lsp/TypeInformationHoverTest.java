package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.hover.DeclarationHovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A type declaration's hover, over fact documents: what the store states about the type, a line per
 * fact, with no classification in it. The cases are the results a type can hold, a row of a table,
 * an instance of the class a producer returns, two classes at once, and nothing at all, and the
 * lines a node type and an error type add.
 */
class TypeInformationHoverTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** A table type that is no node. */
    private static final String KEYS = StoreFixture.CENSUS;
    /** A described node type over film. */
    private static final String DESCRIBED_NODE = "scenarios/generated-scalar-call";
    /** An error type with a handler of each kind, written out of kind order. */
    private static final String HANDLERS = "undecided/error-handlers";
    /** Types a producer grounds once and twice over. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";
    /** {@code Orphan}, a type nothing reaches. */
    private static final String UNREACHED = "defects/type-backing-closure";
    /** A table type a file extension adds a field to. */
    private static final String EXTENDED = "scenarios/configured-tag";

    @Test
    void aTableTypeHoldsARowOfItsTable() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(hoverAt(KEYS, file, 0, "type Fi".length()))
            .contains("`type Film`")
            .contains("**Is read from** a row of `public.film`")
            .doesNotContain("TABLE**")
            .doesNotContain("**Node**");
    }

    @Test
    void aNodeTypeNamesItsIdAndKeys() {
        var file = file("""
            type Film implements Node @table(name: "film") @node {
                id: ID!
            }
            """);
        assertThat(hoverAt(DESCRIBED_NODE, file, 0, "type Fi".length()))
            .contains("A film, read from the film table.")
            .contains("**Is read from** a row of `public.film`")
            .contains("**Node** id `Film` · keys `film_id`");
    }

    @Test
    void anErrorTypeListsItsHandlersInWrittenOrderAndAClassOnlyWhereOneIsWritten() {
        var file = file("""
            type Mixed @error(handlers: [{handler: DATABASE, sqlState: "23503"}]) {
                message: String
            }
            """);
        var hover = hoverAt(HANDLERS, file, 0, "type Mix".length());
        assertThat(hover)
            .contains("**Handles** `DATABASE`")
            .contains("**Handles** `VALIDATION`")
            .contains("**Handles** `GENERIC java.lang.IllegalArgumentException`");
        assertThat(hover.indexOf("`DATABASE`"))
            .as("the handlers in the order the author wrote them")
            .isLessThan(hover.indexOf("`VALIDATION`"));
        assertThat(hover.indexOf("`VALIDATION`"))
            .isLessThan(hover.indexOf("`GENERIC java.lang.IllegalArgumentException`"));
    }

    @Test
    void aTypeAProducerReturnsHoldsTheClassItReturns() {
        var file = file("""
            type FilmCard {
                title: String
            }
            """);
        assertThat(hoverAt(BACKINGS, file, 0, "type FilmCa".length()))
            .contains("`type FilmCard`")
            .contains("**Is read from** an instance of `no.sikt.graphitron.rewrite.test.backing.TitleRecord`");
    }

    @Test
    void aTypeTwoProducersReturnDifferentlyHoldsBothRatherThanOne() {
        var file = file("""
            type Contested {
                title: String
            }
            """);
        assertThat(hoverAt(BACKINGS, file, 0, "type Conte".length()))
            .contains("**Is read from** an instance of `no.sikt.graphitron.rewrite.test.backing.TitleBean`")
            .contains("**Is read from** an instance of `no.sikt.graphitron.rewrite.test.backing.TitleRecord`");
    }

    @Test
    void aTypeNothingReachesHoldsNothing() {
        var file = file("""
            type Orphan {
                id: ID
            }
            """);
        assertThat(hoverAt(UNREACHED, file, 0, "type Orp".length()))
            .contains("`type Orphan`")
            .doesNotContain("**Is read from**");
    }

    @Test
    void aCursorInsideADirectiveDoesNotFire() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(hover(KEYS, file, 0, "type Film @table(na".length())).isEmpty();
    }

    @Test
    void noBlockWithoutAStore() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(DeclarationHovers.compute(
            file, Optional.empty(), new Point(0, "type Fi".length())))
            .isEmpty();
    }

    // ===== extend type X { ... } parity =====

    @Test
    void anExtensionSiteReadsTheTypeItExtends() {
        // Both grains are name-keyed on the type, so an extension whose base declaration lives in
        // another file reads what the base does.
        var file = file("""
            extend type Film {
                length: Int
            }
            """);
        assertThat(hoverAt(EXTENDED, file, 0, "extend type Fi".length()))
            .contains("**Is read from** a row of `public.film`");
        assertThat(hoverAt(EXTENDED, file, 1, "    leng".length())).contains("**Column** `film.length`");
    }

    // ===== Helpers =====

    private static String hoverAt(String document, FileSnapshot file, int line, int column) {
        return hover(document, file, line, column).orElseThrow();
    }

    private static Optional<String> hover(String document, FileSnapshot file, int line, int column) {
        return FACTS.read(document, graph -> DeclarationHovers.compute(
                file, Optional.of(graph.handle()), new Point(line, column))
            .map(h -> h.getContents().getRight().getValue()));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}

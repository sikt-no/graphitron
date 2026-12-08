package no.sikt.graphitron.lsp;

import io.github.treesitter.jtreesitter.Point;
import no.sikt.graphitron.lsp.hover.DeclarationHovers;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What one declaration hover costs the store, counted rather than reasoned about. Either grain's
 * information is one statement, whatever stands at the coordinate.
 *
 * <p>This is an enforcer, not a benchmark: no timing, no fixture scale, nothing that could fail for
 * being slow. It exists because the shape it pins is invisible from any behavioural assertion: a
 * fan-out into separate round trips returns exactly the same text as one statement does. A future
 * reader adding a line to the hover will reach for another query, which is the natural move and the
 * one this test refuses.
 *
 * <p>Every hover runs under an unavailable snapshot, and the count is still one, so a session that
 * has captured but never generated pays for a hover exactly what one that has generated pays.
 */
class DeclarationHoverStatementCountTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** Plain column matches, split paths, a routine-backed field, table types and producer-backed types. */
    private static final String KEYS = StoreFixture.CENSUS;

    /** A field two directives claim. */
    private static final String CONFLICT = "defects/claims-conflict";

    /** A type two producers back with different classes. */
    private static final String BACKINGS = "scenarios/producer-backing-shapes";

    @Test
    void aColumnMatchedFieldCostsOneStatement() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        assertThat(statementsForHoverAt(KEYS, file, 1, "    titl".length())).isEqualTo(1);
    }

    @Test
    void aCoordinateTwoDirectivesClaimStillCostsOneStatement() {
        // The count used to grow with the claims, which made a conflicted coordinate the most
        // expensive thing an author could hover, for facts every relation keys on the one coordinate.
        // A field's hover reads no claim now, and the coordinate two directives meet at is still one.
        var file = file("""
            type Film @table(name: "film") {
                serviceAndNodeId: ID @service(service: {className: "no.sikt.graphitron.rewrite.test.services.FilmService", method: "titleUppercase"}) @nodeId
            }
            """);
        var hover = hover(CONFLICT, file, 1, "    serviceAndN".length());
        assertThat(hover).isPresent();
        assertThat(hover.get()).contains("`Film.serviceAndNodeId: ID`");
        assertThat(statementsForHoverAt(CONFLICT, file, 1, "    serviceAndN".length())).isEqualTo(1);
    }

    @Test
    void aFieldNoClaimReachesCostsOneStatement() {
        // A split child reaching another table through a path pays the same one statement.
        var file = file("""
            type Film @table(name: "film") {
                languageSplit: Language @splitQuery @reference(path: [{key: "film_language_id_fkey"}])
            }
            """);
        assertThat(statementsForHoverAt(KEYS, file, 1, "    langua".length())).isEqualTo(1);
    }

    @Test
    void aRoutineBackedFieldCostsOneStatement() {
        // The coordinate whose resolution used to arrive from outside the statement: it is a subquery
        // in the same select now, so the overlay describing a generated call still costs one.
        var file = file("""
            type Mutation {
                rentFilmPayload(inventoryId: Int!, customerId: Int!): RentFilmPayload
            }
            """);
        assertThat(statementsForHoverAt(KEYS, file, 1, "    rentFi".length())).isEqualTo(1);
    }

    @Test
    void aDeclarationTheStoreKnowsNothingAboutCostsOneStatement() {
        // Absence is an answer, and it is the same statement: nothing here may fall back to probing
        // relation by relation to find out that none of them holds a row.
        var file = file("""
            type Unknown {
                mystery: String
            }
            """);
        var counted = new AtomicInteger();
        assertThat(countedHover(KEYS, counted, file, 1, "    myster".length())).isEmpty();
        assertThat(counted.get()).isEqualTo(1);
    }

    @Test
    void aClaimedTypeCostsOneStatement() {
        var file = file("""
            type Film @table(name: "film") {
                title: String
            }
            """);
        // Asserted to carry the overlay as well as the claim, so the count below cannot quietly stop
        // covering the second block: a hover that rendered only the classification would also cost one.
        var hover = hover(KEYS, file, 0, "type Fi".length());
        assertThat(hover).isPresent();
        assertThat(hover.get()).contains("**Is read from** a row of").contains("rental catalogue");
        assertThat(statementsForHoverAt(KEYS, file, 0, "type Fi".length())).isEqualTo(1);
    }

    @Test
    void anUnclaimedTypeAProducerBacksCostsOneStatement() {
        // The backing is an arm beside the claims rather than a fallback read after them, so the
        // block that answers with a class alone costs what the block that answers with a claim does.
        var file = file("""
            type NestedFilmsPayload {
                films: [Film!]!
            }
            """);
        var hover = hover(KEYS, file, 0, "type NestedFi".length());
        assertThat(hover).isPresent();
        assertThat(hover.get()).contains("**Is read from** an instance of");
        assertThat(statementsForHoverAt(KEYS, file, 0, "type NestedFi".length())).isEqualTo(1);
    }

    @Test
    void aTypeTwoProducersBackDifferentlyCostsOneStatement() {
        // The most expensive type an author could hover: the backing was resolved, found to be
        // contested, then resolved a second time to confirm it before the conflict was read.
        var file = file("""
            type Contested {
                title: String
            }
            """);
        var hover = hover(BACKINGS, file, 0, "type Conte".length());
        assertThat(hover).isPresent();
        assertThat(hover.get()).contains("TitleRecord").contains("TitleBean");
        assertThat(statementsForHoverAt(BACKINGS, file, 0, "type Conte".length())).isEqualTo(1);
    }

    @Test
    void aTypeTheStoreKnowsNothingAboutCostsOneStatement() {
        var file = file("""
            type Unknown {
                mystery: String
            }
            """);
        var counted = new AtomicInteger();
        assertThat(countedHover(KEYS, counted, file, 0, "type Unkn".length())).isEmpty();
        assertThat(counted.get()).isEqualTo(1);
    }

    // ===== Helpers =====

    private static int statementsForHoverAt(String path, FileSnapshot file, int line, int column) {
        var counted = new AtomicInteger();
        assertThat(countedHover(path, counted, file, line, column)).isPresent();
        return counted.get();
    }

    private static Optional<String> hover(String path, FileSnapshot file, int line, int column) {
        return FACTS.read(path, graph -> hover(graph.handle(), file, line, column));
    }

    /** The hover, read through a handle that counts its statements into {@code counted}. */
    private static Optional<String> countedHover(String path, AtomicInteger counted, FileSnapshot file,
                                                 int line, int column) {
        return FACTS.read(path, graph ->
            hover(StoreFixture.counting(graph.handle(), counted), file, line, column));
    }

    private static Optional<String> hover(StoreHandle handle, FileSnapshot file, int line, int column) {
        return DeclarationHovers.compute(
                file, Optional.of(handle), new Point(line, column))
            .map(h -> h.getContents().getRight().getValue());
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}

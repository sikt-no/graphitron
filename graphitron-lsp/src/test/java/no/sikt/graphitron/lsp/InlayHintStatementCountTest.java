package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.inlay.InlayHints;
import no.sikt.graphitron.lsp.state.FileSnapshot;
import no.sikt.graphitron.lsp.state.InlayHintConfig;
import no.sikt.graphitron.lsp.state.WorkspaceFileTestSupport;
import no.sikt.graphitron.model.read.StoreHandle;
import org.eclipse.lsp4j.InlayHint;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import no.sikt.graphitron.model.test.FactGraphs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What one inlay-hint request costs the store, counted rather than reasoned about: one statement for
 * the whole visible region, whatever it contains and however many overlays it renders.
 *
 * <p>This is an enforcer, not a benchmark: no timing, no fixture scale, nothing that could fail for
 * being slow. It exists because the shape it pins is invisible from any behavioural assertion. Every
 * inlay test passed while the region's overlays cost a statement per site, since resolving forty
 * omitted arguments in forty round trips renders exactly what resolving them in one does. The grain
 * matters here more than at most surfaces: an inlay request arrives per visible region and an editor
 * reissues it on every scroll, so a count that tracks the region is paid at the cadence of the
 * cursor rather than of a build.
 *
 * <p>The region is the unit of work, and it is the only grain this surface has: unlike a
 * recalculation, which spans the files a capture touched, an inlay request is one file's window. So
 * the whole assertion is "one", and {@link #theCountDoesNotTrackTheRegionsSize} is what says the one
 * is not an accident of a small fixture.
 */
class InlayHintStatementCountTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * Every arm with something to render in one region, over the types the census document declares:
     * a table-bound type whose {@code @field} sites omit the name, a type a producer's return backs
     * whose sites resolve against class members instead, a type bound to a table but carrying no
     * {@code @table} argument in the buffer at all, and claims and round-trip rules over all of them.
     */
    private static final String SDL = """
        type Query {
            films: [Film!]!
            nestedRecentlyCreatedFilms: [NestedFilmsPayload!]!
                @service(service: {className: "no.sikt.graphitron.rewrite.test.services.NestedFilmsPayloadService", method: "nestedRecentlyCreatedFilms"})
        }

        type NestedFilmsPayload {
            films: [Film!]! @field
        }

        type Film @table {
            title: String @field
            languageSplit: Language @splitQuery @reference
            actors: [Actor!]! @splitQuery @reference
        }

        type Actor @table(name: "actor") {
            firstName: String @field(name: "first_name")
        }

        type Language @table(name: "language") {
            name: String @field
        }
        """;

    @Test
    void aRegionSpanningEveryArmCostsOneStatement() {
        assertThat(statementsFor(SDL)).isEqualTo(1);
    }

    @Test
    void anOmittedFieldNameCostsOneStatement() {
        assertThat(statementsFor("""
            type Film @table(name: "film") {
                title: String @field
            }
            """)).isEqualTo(1);
    }

    @Test
    void anOmittedFieldNameOnAClassBackedTypeCostsOneStatement() {
        assertThat(statementsFor("""
            type NestedFilmsPayload {
                films: [Film!]! @field
            }
            """)).isEqualTo(1);
    }

    @Test
    void theCountDoesNotTrackTheRegionsSize() {
        int ten = statementsFor(fields(10));
        int forty = statementsFor(fields(40));
        assertThat(ten).isEqualTo(1);
        assertThat(forty).isEqualTo(ten);
    }

    @Test
    void aRegionWithNoDeclarationInItCostsNoStatement() {
        // Nothing to ask is not one statement returning nothing. A window holding no declaration and no
        // directive an overlay reads asks the store nothing at all, which is what an author scrolled to
        // the top of a file sees. A scalar declaration is not this case: no claim can name one and no
        // class can back one, but the arm may annotate it, so the question is honestly asked.
        assertThat(statementsFor("""
            schema {
                query: Query
            }
            """)).isZero();
    }

    @Test
    void everyToggleOffCostsNoStatement() {
        var counted = new AtomicInteger();
        var file = file(SDL);
        List<InlayHint> hints = FACTS.read(StoreFixture.CENSUS, graph -> InlayHints.compute(
            InlayHintConfig.defaults(), file,
            Optional.of(StoreFixture.counting(graph.handle(), counted)), fullRange(file)));
        assertThat(hints).isEmpty();
        assertThat(counted.get()).isZero();
    }

    // ===== Helpers =====

    /** A type with {@code count} fields whose {@code @field} omits the name the store can fill in. */
    private static String fields(int count) {
        var sb = new StringBuilder("type Film @table(name: \"film\") {\n");
        for (int i = 0; i < count; i++) {
            sb.append("    title").append(i).append(": String @field\n");
        }
        return sb.append("}\n").toString();
    }

    private static int statementsFor(String source) {
        var counted = new AtomicInteger();
        List<InlayHint> hints = FACTS.read(StoreFixture.CENSUS,
            graph -> hints(StoreFixture.counting(graph.handle(), counted), source));
        assertThat(hints).isNotNull();
        return counted.get();
    }

    private static List<InlayHint> hints(StoreHandle handle, String source) {
        var file = file(source);
        return InlayHints.compute(all(), file, Optional.of(handle), fullRange(file));
    }

    private static InlayHintConfig all() {
        return new InlayHintConfig(true, true, true, true);
    }

    private static Range fullRange(FileSnapshot file) {
        var end = file.tree().getRootNode().getEndPoint();
        return new Range(new Position(0, 0), new Position(end.row(), end.column()));
    }

    private static FileSnapshot file(String source) {
        return WorkspaceFileTestSupport.snapshot(source);
    }
}

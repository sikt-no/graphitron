package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link FanOutLeases}'s readers and minters over {@code scenarios/tenant-fan-out-scatter}: the
 * producers below a film that read on the key it hands down, a nesting type's among them, against
 * the scatters and the producers whose rows carry a key of their own; a field riding inside its
 * parent's statement is neither.
 */
@PipelineTier
class FanOutLeasesTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static FanOutLeases leases;

    @BeforeAll
    static void read() {
        leases = FACTS.read("scenarios/tenant-fan-out-scatter", graph -> FanOutLeases.read(graph.handle()));
    }

    @Test
    void theReadersAreTheProducersThatRunOnTheKeyHandedDown() {
        assertThat(leases.readers()).containsExactlyInAnyOrder(
            "Film.inventories", "Film.servedBy", "FilmStock.inventories");
    }

    @Test
    void theMintersAreTheScattersAndTheProducersWithAKeyOfTheirOwn() {
        assertThat(leases.minters()).containsExactlyInAnyOrder(
            "Query.films", "Query.filmsEverywhere", "Query.languages", "Language.films",
            "Language.filmsNarrowable", "Language.servedBy");
    }

    @Test
    void aFieldInsideItsParentsStatementIsNeither() {
        assertThat(leases.readers()).doesNotContain("Film.actors");
        assertThat(leases.minters()).doesNotContain("Film.actors");
    }
}

package no.sikt.graphitron.plan;

import no.sikt.graphitron.emit.ChildLoadQuery;
import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A batched read calls its condition method as the store's signature says the method is defined:
 * where a {@code @condition} takes the batch's parent keys, the store's load passes them, and a field
 * whose condition takes none passes none, a child under a nesting type included. Read over the
 * {@code scenarios/condition-parent-keys} fact document.
 */
@PipelineTier
class BatchedGlueKeysTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static ChildLoadQuery.Loads loads;

    @BeforeAll
    static void read() {
        loads = FACTS.read("scenarios/condition-parent-keys", graph -> ChildLoadQuery.read(graph.handle()));
    }

    @Test
    void aSplitList_passesTheKeys_andSoDoesItsConnectionTwin() {
        // Both are loaded by the store, which hands their condition the batch's keys.
        for (var field : List.of("categoryFilmCounts", "categoryFilmCountsConnection")) {
            assertThat(loads.loadFor("Actor", field).orElseThrow().page().condition()).as(field)
                .isEqualTo(new RootQuery.Signature(false, false, true));
        }
    }

    @Test
    void aFieldWhoseConditionTakesNoKeys_passesNone() {
        assertThat(loads.loadFor("Actor", "categoryFilmCountsIn").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, false));
    }

    @Test
    void aSplitFieldUnderANestingType_passesTheKeysToo() {
        assertThat(loads.loadFor("ActorCategoryCounts", "counts").orElseThrow().page().condition())
            .isEqualTo(new RootQuery.Signature(false, false, true));
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HandedChildQuery} reads an id field's node from the id occurrence's own node id decisions,
 * over the {@code defects/handed-id-node} fact document. An id naming a discriminated interface whose
 * members share the records' table decides two nodes there; the store refuses it as
 * {@code NODE_ID_CONTAINER_NOT_AT_A_SLOT}, so a reader that meets it states a generator bug rather than
 * dropping the field, which would leave it with neither a fetcher nor a defect.
 */
@PipelineTier
class HandedChildQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void anIdOfTwoNodesOnTheRecordsTableIsNotDropped() {
        assertThatThrownBy(() -> FACTS.read("defects/handed-id-node", graph -> HandedChildQuery.read(graph.handle())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Mutation.createContent.contentId")
            .hasMessageContaining("[FilmContent, ShortContent]");
    }
}

package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code @nodeId} beside an {@code @externalField} producer is the store's {@code CLAIMS_CONFLICT},
 * pinned by its fact document. What the walk must leave alone is pinned here: a producer-backed
 * field carrying no {@code @nodeId}, and a sibling coordinate that encodes today.
 */
@PipelineTier
class NodeIdProducerBackedFieldPipelineTest {

    private static final String EXTERNAL_STUB = "no.sikt.graphitron.rewrite.TestExternalFieldStub";

    @Test
    void aProducerBackedFieldCarryingNoNodeIdIsUntouched() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node {
                id: ID! @nodeId
                computed: String @externalField(reference: {className: "%s", method: "rating"})
            }
            type Query { film: Film }
            """.formatted(EXTERNAL_STUB));

        assertThat(schema.field("Film", "computed"))
            .as("the gate reads @nodeId, not the producer directive; a producer alone still classifies")
            .isInstanceOf(ChildField.ComputedField.class);
    }

    @Test
    void aNodeIdTheParentsOwnColumnsBackStillEncodes() {
        var schema = TestSchemaHelper.buildSchema("""
            type Film implements Node @table(name: "film") @node {
                id: ID! @nodeId
                computed: String @externalField(reference: {className: "%s", method: "rating"})
            }
            type Query { film: Film }
            """.formatted(EXTERNAL_STUB));

        var id = schema.field("Film", "id");
        assertThat(id)
            .as("an id the parent's own columns back still encodes")
            .isInstanceOf(ChildField.ColumnBackedField.class);
        assertThat(((ChildField.ColumnBackedField) id).compaction())
            .isInstanceOf(CallSiteCompaction.NodeIdEncodeKeys.class);
    }
}

package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.model.config.RunContext;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;

/**
 * A {@code @nodeId} whose decoded key a direct foreign key carries back to the table's own columns is
 * written as any column is.
 *
 * <p>The carriers no column of the table holds, over a foreign key naming another unique key than the
 * node's or through a junction, are the store's to refuse: {@code NODE_ID_LANDS_ON_TABLE} on a write,
 * in {@code defects/insert-node-reference-unbuilt}, {@code defects/update-input-shape} and
 * {@code defects/delete-node-reference-unmatched}, and {@code LOOKUP_KEY_OFF_TABLE} as a key, in
 * {@code defects/lookup-key-input-field-off-table}. The read side takes them, its key bound inside a
 * correlated {@code EXISTS} ({@code NodeIdPipelineTest}).
 */
@PipelineTier
class TranslatedFkTargetRailGatesPipelineTest {

    private static final RunContext NODEID_CTX = new RunContext(
        List.of(),
        Path.of(""), "TranslatedFkTargetRailGatesPipelineTest",
        Path.of(""),
        "fake.code.generated",
        DEFAULT_JOOQ_PACKAGE
    );

    @Test
    void directFkCarrierOnTheSameRails_isStillAdmitted() {
        // The gates are per-instance, not per-carrier-type: the same reference carrier over a
        // *direct* FK (reordered_fk_child's FK targets reordered_pk_parent's PK, same multiset as
        // the NodeType key) keeps writing on INSERT. Without this, a gate that rejected the carrier
        // type outright would look equally green.
        var schema = TestSchemaHelper.buildSchema("""
            type ReorderedPkParent implements Node @table(name: "reordered_pk_parent") @node { id: ID! }
            type ReorderedChild @table(name: "reordered_fk_child") { childId: String! @field(name: "child_id") }
            input CreateReorderedChildInput {
                childId: String! @field(name: "child_id")
                parentRef: ID! @nodeId(typeName: "ReorderedPkParent")
            }
            type Query { x: String }
            type Mutation {
                createReorderedChild(in: CreateReorderedChildInput!): ReorderedChild @mutation(typeName: INSERT)
            }
            """, NODEID_CTX);

        assertThat(schema.field("Mutation", "createReorderedChild"))
            .as("a Local-bound FK-target reference carrier is still writable")
            .isNotInstanceOf(UnclassifiedField.class);
    }
}

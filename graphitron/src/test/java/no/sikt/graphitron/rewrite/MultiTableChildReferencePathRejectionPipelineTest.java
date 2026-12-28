package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ParticipantCorrelation;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SDL → classified schema pipeline tests for multi-table interface/union child fields whose
 * participants' routes are auto-discovered: the single-hop foreign key from each participant's
 * table back to the parent/hub table. A participant with no route to infer (no key, several, or
 * the parent's own table with no key to itself) is the store's to refuse, pinned by
 * {@code defects/participant-route-unresolved.graphqls}; a field-level {@code @reference} on such a
 * field is the store's REFERENCE_WITHOUT_TARGET_TABLE, pinned by
 * {@code defects/reference-without-target-table.graphqls}.
 *
 * <p>Asserted on the classified field record, not on generated method bodies (per the
 * development principles).
 */
@PipelineTier
class MultiTableChildReferencePathRejectionPipelineTest {

    /** Two participants that both FK to {@code film}: the supported auto-discovered shape. */
    private static final String INTERFACE_PARTICIPANTS = """
        interface FilmReferrer { rowId: Int }
        type Inventory implements FilmReferrer @table(name: "inventory") {
          rowId: Int @field(name: "inventory_id")
        }
        type Content implements FilmReferrer @table(name: "content") {
          rowId: Int @field(name: "content_id")
        }
        """;

    // ===== Control: the auto-discovered fixture still classifies, carrying KeyTupleWhere =====

    @Test
    void interfaceChild_autoDiscovered_classifiesWithNonEmptyFkPathCarrier() {
        var schema = TestSchemaHelper.buildSchema(INTERFACE_PARTICIPANTS + """
            type Film @table(name: "film") { referrers: [FilmReferrer!]! }
            type Query { film: Film }
            """);
        var field = (ChildField.BatchedInterfaceField) schema.field("Film", "referrers");
        assertThat(field.participantJoinPaths().keySet())
            .containsExactlyInAnyOrder("Inventory", "Content");
        for (ParticipantCorrelation correlation : field.participantJoinPaths().values()) {
            assertThat(correlation).isInstanceOf(ParticipantCorrelation.KeyTupleWhere.class);
            assertThat(((ParticipantCorrelation.KeyTupleWhere) correlation).slots()).isNotEmpty();
        }
    }
}

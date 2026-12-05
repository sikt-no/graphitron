package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ROOT_ROUTINE_HEAD;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_root_routine_head}: the {@code @routine} heading each query- or
 * mutation-root field's chain, staged from {@code graphitron_root_routine_head_rule} for one graph.
 *
 * <p>A step of the graphitron anchor, ahead of the root field refusals the same stage raises and the
 * macro-expansion stage's paginated-write refusal, both of which read these rows. It reads the
 * transcription and the routine entries alone. Staged: a head the reading no longer finds is pruned,
 * one it finds again unchanged is not written, and one that moved to a later {@code @routine} is
 * updated in place.
 */
final class GraphitronRootRoutineHeads {

    private GraphitronRootRoutineHeads() {}

    static void write(DSLContext dsl, String graph) {
        var h = GRAPHITRON_ROOT_ROUTINE_HEAD;
        RuleText.stage(dsl, h, h.getPrimaryKey().getFields(),
            List.of(h.GRAPH_NAME, h.TYPE_NAME, h.FIELD_NAME, h.DIRECTIVE_NAME, h.ORDINAL),
            noCondition(), "graphitron", "anchor", "graphitron_root_routine_head_rule", graph);
    }
}

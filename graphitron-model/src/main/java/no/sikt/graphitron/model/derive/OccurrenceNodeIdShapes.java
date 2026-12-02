package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_node_id_shape}: how each node id lands in the class it is
 * handed to, where a shape fits, from the stage's rule file, staged, this stage its one writer.
 *
 * <p>A step of {@link OccurrenceBuilds}' stage, after {@link OccurrenceNodeIdSlots}, whose landings it
 * judges.
 */
public final class OccurrenceNodeIdShapes {

    private OccurrenceNodeIdShapes() {}

    /** States the shape of every node id at every slot it fits. */
    public static void write(DSLContext dsl, String graph) {
        var d = GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
        RuleText.stage(dsl, d, List.of(d.GRAPH_NAME, d.COORDINATE, d.SLOT, d.BOUND),
            List.of(d.GRAPH_NAME, d.COORDINATE, d.SLOT, d.BOUND, d.DECODE_SHAPE), noCondition(),
            "graphitron", "occurrence-builds", "graphitron_occurrence_node_id_shape_rule", graph);
    }
}

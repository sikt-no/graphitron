package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;

/**
 * Writes {@code graphitron_occurrence_node_id_shape}: how each node id lands in the class it is
 * handed to, where a shape fits, from the stage's rule file, marked and swept.
 *
 * <p>A step of {@link OccurrenceBuilds}' stage, after {@link OccurrenceNodeIdSlots}, whose landings it
 * judges.
 */
public final class OccurrenceNodeIdShapes {

    private OccurrenceNodeIdShapes() {}

    /** States the shape of every node id at every slot it fits. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var d = GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
        RuleText.write(dsl, d, List.of(d.GRAPH_NAME, d.COORDINATE, d.SLOT, d.BOUND),
            List.of(d.GRAPH_NAME, d.COORDINATE, d.SLOT, d.BOUND, d.DECODE_SHAPE, d.TOUCHED_AT),
            "graphitron", "occurrence-builds", "graphitron_occurrence_node_id_shape_rule", graph, touchedAt);
    }

    /** Deletes the shapes this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var d = GRAPHITRON_OCCURRENCE_NODE_ID_SHAPE;
        dsl.deleteFrom(d)
            .where(d.GRAPH_NAME.eq(graph))
            .and(d.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

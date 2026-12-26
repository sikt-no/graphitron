package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_node_id_carried}: the column on the table a node id's path
 * departs that each key position is carried back to by the path's one foreign key, from the stage's
 * rule file, staged, this stage its one writer.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceNodeIds}, whose key columns it
 * pairs with the join path steps {@link OccurrenceDepths} wrote.
 */
public final class OccurrenceNodeIdCarriedColumns {

    private OccurrenceNodeIdCarriedColumns() {}

    /** States the graph's carried key columns. */
    public static void write(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.NODE_TYPE_NAME, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.NODE_TYPE_NAME, c.BOUND, c.POSITION, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_node_id_carried_rule", graph);
    }
}

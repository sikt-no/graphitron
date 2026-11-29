package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;

/**
 * Writes {@code graphitron_occurrence_node_id_carried}: the column on the table a node id's path
 * departs that each key position is carried back to by the path's one foreign key, from the stage's
 * rule file, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceNodeIds}, whose key columns it
 * pairs with the join path steps {@link OccurrenceDepths} wrote.
 */
public final class OccurrenceNodeIdCarriedColumns {

    private OccurrenceNodeIdCarriedColumns() {}

    /** States the graph's carried key columns. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_node_id_carried_rule", graph, touchedAt);
    }

    /** Deletes the carried key columns this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
        dsl.deleteFrom(c).where(c.GRAPH_NAME.eq(graph), c.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

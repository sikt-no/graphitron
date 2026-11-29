package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;

/**
 * Writes {@code graphitron_occurrence_node_id}: the key columns each node id at an occurrence packs
 * or unpacks, from the stage's rule files, under a {@code NODE_ID} row of
 * {@code graphitron_occurrence_binding}, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths} has written the needs and
 * join paths whose landings the inferences read, and before the columns, which skip the occurrences
 * it binds; the binding claims, whose written node types it reads, are written before both. The sweep
 * deletes the stale {@code NODE_ID} bindings, the subtype rows under them going by the cascade, and
 * then the stale positions under a binding that still stands, which a node whose key lost a column
 * leaves behind.
 */
public final class OccurrenceNodeIds {

    private OccurrenceNodeIds() {}

    /**
     * States the node id bindings of the occurrences: the {@code NODE_ID} bindings from
     * {@code graphitron_occurrence_node_id_binding_rule}, then the key columns under them from
     * {@code graphitron_occurrence_node_id_rule}, both the stage's rule files and one query.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_node_id_binding_rule", graph, touchedAt);
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        RuleText.write(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE, n.BOUND, n.POSITION),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.BOUND, n.POSITION, n.KIND, n.BASIS, n.NODE_TYPE_NAME,
                n.TABLE_SOURCE_NAME, n.TABLE_SCHEMA, n.TABLE_NAME, n.COLUMN_NAME, n.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_node_id_rule", graph, touchedAt);
    }

    /** Deletes the NODE_ID bindings this reading did not mark, the subtype rows under them by the cascade. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("NODE_ID"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
        dsl.deleteFrom(n)
            .where(n.GRAPH_NAME.eq(graph))
            .and(n.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

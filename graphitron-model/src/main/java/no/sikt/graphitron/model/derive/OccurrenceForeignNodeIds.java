package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;

/**
 * Writes the ids of nodes another subgraph owns that a field encodes from its own row:
 * {@code graphitron_occurrence_foreign_node_id} and its key columns, under a {@code FOREIGN_NODE_ID}
 * row of {@code graphitron_occurrence_binding}, from the stage's rule files, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, beside {@link OccurrenceNodeIds} and before the columns,
 * which skip an occurrence that claims a foreign node id. The sweep deletes the stale bindings of its
 * kind, the subtype rows going by the cascade, then the stale positions under a binding that still
 * stands.
 */
public final class OccurrenceForeignNodeIds {

    private OccurrenceForeignNodeIds() {}

    /** States the bindings, then the typeId under each, then its key columns. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_foreign_node_id_binding_rule", graph, touchedAt);
        var f = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
        RuleText.write(dsl, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.BOUND),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.BOUND, f.KIND, f.TYPE_ID, f.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_foreign_node_id_rule", graph, touchedAt);
        var c = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_foreign_node_id_column_rule", graph, touchedAt);
    }

    /** Deletes the FOREIGN_NODE_ID bindings this reading did not mark, then stale key positions. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var c = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("FOREIGN_NODE_ID"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

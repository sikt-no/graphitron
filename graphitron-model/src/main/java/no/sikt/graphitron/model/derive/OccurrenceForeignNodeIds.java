package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes the ids of nodes another subgraph owns that a field encodes from its own row:
 * {@code graphitron_occurrence_foreign_node_id}, staged with the {@code FOREIGN_NODE_ID} rows of
 * {@code graphitron_occurrence_binding} derived from it, then its key columns, staged, all from the
 * stage's rule files.
 *
 * <p>A step of {@link OccurrenceBindings}, beside {@link OccurrenceNodeIds} and before the columns,
 * which skip an occurrence that claims a foreign node id. The first prune deletes the stale ids and
 * bindings of its kind, the key columns under them going by the cascade; the second the stale
 * positions under an id that still stands.
 */
public final class OccurrenceForeignNodeIds {

    private OccurrenceForeignNodeIds() {}

    /** States the ids and their bindings, then the key columns under each. */
    public static void write(DSLContext dsl, String graph) {
        var f = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
        OccurrenceBindings.stageSubtype(dsl, graph, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.BOUND),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.BOUND, f.KIND, f.TYPE_ID),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq("FOREIGN_NODE_ID"),
            "occurrence-bindings", "graphitron_occurrence_foreign_node_id_rule", graph);
        var c = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.POSITION, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_foreign_node_id_column_rule",
            graph);
    }
}

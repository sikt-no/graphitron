package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;

/**
 * Writes {@code graphitron_occurrence_node_id_type}: which node each node id at an occurrence belongs
 * to at each table, by the rule that decided it; then {@code graphitron_occurrence_node_id}: the key
 * columns each such id packs or unpacks, under a {@code NODE_ID} row of
 * {@code graphitron_occurrence_binding}. All from the stage's rule files, marked and swept.
 *
 * <p>The decisions come one rule file per rule that decides, written in turn, each merged on the
 * decision's key. A written typeName: decides at every site. An argument's or input
 * field's bare {@code @nodeId} that a {@code @service} takes as a table's generated record takes the
 * one node over that table. Otherwise it, and an {@code id: ID} named for its target, take the node
 * each of its needs reaches, as {@code graphitron_path_need_table} states it: the need's target where
 * that is a node, else the one node over the table the need reaches. A slot whose needs reach several
 * nodes decides only for a bare {@code @nodeId} on an argument, one node per table; anywhere else
 * which node the id names is the defect's. No two files decide the same occurrence and table, so
 * their order decides nothing: a write's {@code ID} return on a node's own id field is the write's.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths} has written the needs and
 * join paths whose landings the inferences read, and before the columns, which skip the occurrences
 * it binds; the binding claims, whose written node types it reads, are written before both. The sweep
 * deletes the stale {@code NODE_ID} bindings, the subtype rows under them going by the cascade, then
 * the stale positions under a binding that still stands, which a node whose key lost a column leaves
 * behind, and the stale decisions.
 */
public final class OccurrenceNodeIds {

    private OccurrenceNodeIds() {}

    /** The decision rule files, one per rule that decides, in the order they are written. */
    private static final List<String> DECISIONS = List.of(
        "explicit_node", "explicit_container", "containing_node", "reference_table", "own_id_field",
        "target_table", "record_parameter", "record_member", "target_id_name", "written_table");

    /**
     * States the node id bindings of the occurrences: the decisions from each decision rule file in
     * turn, then the {@code NODE_ID} bindings over them from
     * {@code graphitron_occurrence_node_id_binding_rule}, then the key columns under those from
     * {@code graphitron_occurrence_node_id_rule}, each a rule file of the stage and one query, the last
     * two reading this reading's decisions alone.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
        for (var decision : DECISIONS) {
            RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND),
                List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND, t.BASIS, t.NODE_TYPE_NAME, t.TABLE_SOURCE_NAME,
                    t.TABLE_SCHEMA, t.TABLE_NAME, t.TOUCHED_AT),
                "graphitron", "occurrence-bindings", "graphitron_occurrence_node_id_type_" + decision + "_rule",
                graph, touchedAt);
        }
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

    /**
     * Deletes the NODE_ID bindings this reading did not mark, the subtype rows under them by the
     * cascade, then the key columns and the decisions it did not mark.
     */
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
        var t = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

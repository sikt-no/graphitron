package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SEVERAL_TYPES;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_node_id_type}: which nodes each node id at an occurrence may be,
 * one row per node type, with what backs it: a node over a table at its table, by the rule that decided
 * it, or a node a {@code @construct} builds, where an argument or input field names it; then
 * {@code graphitron_occurrence_node_id}: the key columns each such id packs or unpacks, under a
 * {@code NODE_ID} row of
 * {@code graphitron_occurrence_binding}; then {@code graphitron_occurrence_node_id_several_types}: the
 * ids whose key columns name more than one node type. All from the stage's rule files, the decisions
 * staged, the key columns staged and the bindings derived from them, the several-types ids staged
 * off the key columns.
 *
 * <p>The decisions come one rule file per rule that decides, each staged by a statement of its own.
 * A written typeName: decides at every site. An argument's or input field's bare {@code @nodeId}
 * that a {@code @service} takes as a table's generated record takes the one node over that table.
 * Otherwise it, and an {@code id: ID} named for its target, take the node each of its needs
 * reaches, as {@code graphitron_path_need_table} states it: the need's target where that is a node,
 * else the one node over the table the need reaches. A slot whose needs reach several nodes decides
 * only for a bare {@code @nodeId} on an argument, one node per table; anywhere else which node the
 * id names is the defect's. No two files decide the same occurrence and node type, which the
 * stage's key holds them to, so their order decides nothing: a write's {@code ID} return on a node's own id
 * field is the write's.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths} has written the needs and
 * join paths whose landings the inferences read, and before the columns, which skip the occurrences
 * it binds; the binding claims, whose written node types it reads, are written before both. The prunes
 * delete the stale decisions, then the stale positions, which a node whose key lost a column leaves
 * behind, then the stale {@code NODE_ID} bindings.
 */
public final class OccurrenceNodeIds {

    private OccurrenceNodeIds() {}

    /** {@code column} of the stage table aliased {@code alias}, by the supertype's column name. */
    private static <T> org.jooq.Field<T> staged(String alias, org.jooq.Field<T> column) {
        return org.jooq.impl.DSL.field(org.jooq.impl.DSL.name(alias, column.getName()), column.getDataType());
    }

    /** The decision rule files, one per rule that decides. */
    private static final List<String> DECISIONS = Stream.of(
            "explicit_node", "explicit_container", "containing_node", "reference_table", "own_id_field",
            "target_table", "service_record", "target_id_name", "written_table")
        .map(d -> "graphitron_occurrence_node_id_type_" + d + "_rule")
        .toList();

    /**
     * States the node id bindings of the occurrences: the decisions from each decision rule file, then
     * the key columns over them from {@code graphitron_occurrence_node_id_rule}, staged with the
     * {@code NODE_ID} bindings derived from them, then the ids of several node types read off the
     * key columns just merged.
     */
    public static void write(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
        var key = List.of(t.GRAPH_NAME, t.COORDINATE, t.NODE_TYPE_NAME);
        var superColumns = List.of(t.GRAPH_NAME, t.COORDINATE, t.NODE_TYPE_NAME, t.BACKING);
        var o = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var oKey = List.of(o.GRAPH_NAME, o.COORDINATE, o.NODE_TYPE_NAME);
        var oColumns = List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND, o.BASIS, o.NODE_TYPE_NAME, o.TABLE_SOURCE_NAME,
            o.TABLE_SCHEMA, o.TABLE_NAME, o.DISCRIMINATING_CONTAINER, o.BACKING);
        var c = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_CONSTRUCTED;
        var cKey = List.of(c.GRAPH_NAME, c.COORDINATE, c.NODE_TYPE_NAME);
        var cColumns = List.of(c.GRAPH_NAME, c.COORDINATE, c.NODE_TYPE_NAME, c.BACKING);
        RuleText.fill(dsl, o, oKey, oColumns, "graphitron", "occurrence-bindings", DECISIONS,
            Collections.nCopies(DECISIONS.size(), new Object[] {graph}));
        RuleText.fill(dsl, c, cKey, cColumns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_node_id_type_constructed_rule", graph);
        RuleText.fill(dsl, t, key, superColumns, dsl
            .select(staged("o", t.GRAPH_NAME), staged("o", t.COORDINATE), staged("o", t.NODE_TYPE_NAME),
                staged("o", t.BACKING))
            .from(RuleText.staged(o).as("o"))
            .unionAll(dsl.select(staged("c", t.GRAPH_NAME), staged("c", t.COORDINATE),
                    staged("c", t.NODE_TYPE_NAME), staged("c", t.BACKING))
                .from(RuleText.staged(c).as("c"))));
        RuleText.prune(dsl, o, oKey, noCondition(), graph);
        RuleText.prune(dsl, c, cKey, noCondition(), graph);
        RuleText.prune(dsl, t, key, noCondition(), graph);
        RuleText.merge(dsl, t, key, key, superColumns, graph);
        RuleText.merge(dsl, o, oKey, oKey, oColumns, graph);
        RuleText.merge(dsl, c, cKey, cKey, cColumns, graph);
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        OccurrenceBindings.stageSubtype(dsl, graph, n, List.of(n.GRAPH_NAME, n.COORDINATE, n.NODE_TYPE_NAME, n.POSITION),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.BOUND, n.POSITION, n.KIND, n.BASIS, n.NODE_TYPE_NAME,
                n.TABLE_SOURCE_NAME, n.TABLE_SCHEMA, n.TABLE_NAME, n.COLUMN_NAME),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq("NODE_ID"),
            "occurrence-bindings", "graphitron_occurrence_node_id_rule", graph);
        var several = GRAPHITRON_OCCURRENCE_NODE_ID_SEVERAL_TYPES;
        var severalKey = List.of(several.GRAPH_NAME, several.COORDINATE);
        RuleText.stage(dsl, several, severalKey, severalKey, noCondition(), "graphitron", "occurrence-bindings",
            "graphitron_occurrence_node_id_several_types_rule", graph);
    }
}

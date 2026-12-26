package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_SERVICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_STEP_PARAMETER;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_node_id_slot} and its four subtypes, where each node id lands
 * in Java, from the stage's rule files, two per subtype: its supertype rows and its own. Every level is
 * staged, then pruned leaf to root and merged root to leaf, a slot pruned on its key and its kind,
 * which its subtype's key holds it to; then the projections and record columns under the parameters
 * and records just merged, and the {@code @service} parameter each slot is reached through, each
 * staged. This stage is the family's one writer, so no prune is sliced.
 *
 * <p>A step of {@link OccurrenceBuilds}' stage, after its own built classes and member bindings, which
 * the member and record rules read, and before {@link OccurrenceNodeIdShapes}, which reads the slots.
 */
public final class OccurrenceNodeIdSlots {

    private OccurrenceNodeIdSlots() {}

    /** This stage, whose folder holds the rule files. */
    private static final String STAGE = "occurrence-builds";

    /** The rule files stating the slots, one per subtype. */
    private static final List<String> SLOT_RULES = List.of(
        "graphitron_occurrence_node_id_slot_parameter_slot_rule",
        "graphitron_occurrence_node_id_slot_step_parameter_slot_rule",
        "graphitron_occurrence_node_id_slot_member_slot_rule",
        "graphitron_occurrence_node_id_slot_record_slot_rule");

    /** A level of the family: its table, key and columns, in its rule's select list's order. */
    private record Level(Table<?> table, List<? extends Field<?>> key, List<? extends Field<?>> columns,
                         String rule) {}

    /** States every place the graph's node ids land. */
    public static void write(DSLContext dsl, String graph) {
        var s = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
        var slotKey = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT);
        var slotIdentity = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND);
        var slotColumns = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.LIST_DEPTH, s.ERASED_CLASS,
            s.ELEMENT_CLASS, s.DELIVERY, s.TYPE_SOURCE_NAME, s.DECLARED_TYPE);
        var sp = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
        var st = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_STEP_PARAMETER;
        var sm = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_MEMBER;
        var sr = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD;
        var subtypes = List.of(
            new Level(sp, List.of(sp.GRAPH_NAME, sp.CALL_COORDINATE, sp.CALL, sp.POSITION),
                List.of(sp.GRAPH_NAME, sp.CALL_COORDINATE, sp.CALL, sp.POSITION, sp.COORDINATE, sp.KIND),
                "graphitron_occurrence_node_id_slot_parameter_rule"),
            new Level(st, List.of(st.GRAPH_NAME, st.STEP_COORDINATE, st.TARGET_TYPE, st.POSITION,
                    st.PARAMETER_POSITION),
                List.of(st.GRAPH_NAME, st.STEP_COORDINATE, st.TARGET_TYPE, st.POSITION, st.PARAMETER_POSITION,
                    st.COORDINATE, st.KIND),
                "graphitron_occurrence_node_id_slot_step_parameter_rule"),
            new Level(sm, List.of(sm.GRAPH_NAME, sm.COORDINATE, sm.BOUND),
                List.of(sm.GRAPH_NAME, sm.COORDINATE, sm.BOUND, sm.KIND),
                "graphitron_occurrence_node_id_slot_member_rule"),
            new Level(sr, List.of(sr.GRAPH_NAME, sr.COORDINATE, sr.CLASS_NAME),
                List.of(sr.GRAPH_NAME, sr.COORDINATE, sr.CLASS_NAME, sr.PARENT_COORDINATE, sr.KIND),
                "graphitron_occurrence_node_id_slot_record_rule"));

        RuleText.fill(dsl, s, slotKey, slotColumns, "graphitron", STAGE, SLOT_RULES,
            Collections.nCopies(SLOT_RULES.size(), new Object[] {graph}));
        for (var level : subtypes) {
            RuleText.fill(dsl, level.table(), level.key(), level.columns(), "graphitron", STAGE, level.rule(), graph);
        }
        for (var level : subtypes) {
            RuleText.prune(dsl, level.table(), level.key(), noCondition(), graph);
        }
        RuleText.prune(dsl, s, slotIdentity, noCondition(), graph);
        RuleText.merge(dsl, s, slotKey, slotIdentity, slotColumns, graph);
        for (var level : subtypes) {
            RuleText.merge(dsl, level.table(), level.key(), level.key(), level.columns(), graph);
        }

        // Read off the parameters and records just merged.
        var pj = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
        RuleText.stage(dsl, pj, List.of(pj.GRAPH_NAME, pj.CALL_COORDINATE, pj.CALL, pj.POSITION, pj.NODE_TYPE_NAME),
            List.of(pj.GRAPH_NAME, pj.CALL_COORDINATE, pj.CALL, pj.POSITION, pj.COORDINATE, pj.NODE_TYPE_NAME, pj.BOUND,
                pj.KEY_POSITION),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_node_id_slot_projection_rule", graph);
        var rc = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD_COLUMN;
        RuleText.stage(dsl, rc, List.of(rc.GRAPH_NAME, rc.COORDINATE, rc.CLASS_NAME, rc.NODE_TYPE_NAME, rc.KEY_POSITION),
            List.of(rc.GRAPH_NAME, rc.COORDINATE, rc.CLASS_NAME, rc.NODE_TYPE_NAME, rc.BOUND, rc.KEY_POSITION,
                rc.COLUMN_SOURCE_NAME, rc.COLUMN_SCHEMA, rc.COLUMN_TABLE, rc.COLUMN_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_node_id_slot_record_column_rule", graph);
        // Read off the slots and parameters just merged, for the build defects judging them.
        var ss = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_SERVICE;
        var serviceKey = List.of(ss.GRAPH_NAME, ss.COORDINATE, ss.SLOT, ss.CALL_COORDINATE, ss.CALL, ss.POSITION);
        RuleText.stage(dsl, ss, serviceKey, serviceKey, noCondition(), "graphitron", STAGE,
            "graphitron_occurrence_node_id_slot_service_rule", graph);
    }
}

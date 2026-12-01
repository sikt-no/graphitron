package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_STEP_PARAMETER;

/**
 * Writes {@code graphitron_occurrence_node_id_slot} and its four subtypes, where each node id lands
 * in Java, from the stage's rule files, two per subtype: its supertype rows, then its own, marked and
 * swept.
 *
 * <p>A step of {@link OccurrenceBuilds}' stage, after its own built classes and member bindings, which
 * the member and record rules read, and before {@link OccurrenceNodeIdShapes}, which reads the slots.
 */
public final class OccurrenceNodeIdSlots {

    private OccurrenceNodeIdSlots() {}

    /** States every place the graph's node ids land, each supertype row before its subtype's. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        writeSlots(dsl, graph, touchedAt, "graphitron_occurrence_node_id_slot_parameter_slot_rule");
        var sp = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PARAMETER;
        write(dsl, sp, List.of(sp.GRAPH_NAME, sp.CALL_COORDINATE, sp.CALL, sp.POSITION),
            List.of(sp.GRAPH_NAME, sp.CALL_COORDINATE, sp.CALL, sp.POSITION, sp.COORDINATE, sp.KIND, sp.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_parameter_rule", graph, touchedAt);
        var pj = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
        write(dsl, pj, List.of(pj.GRAPH_NAME, pj.CALL_COORDINATE, pj.CALL, pj.POSITION, pj.BOUND),
            List.of(pj.GRAPH_NAME, pj.CALL_COORDINATE, pj.CALL, pj.POSITION, pj.COORDINATE, pj.BOUND,
                pj.KEY_POSITION, pj.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_projection_rule", graph, touchedAt);

        writeSlots(dsl, graph, touchedAt, "graphitron_occurrence_node_id_slot_step_parameter_slot_rule");
        var st = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_STEP_PARAMETER;
        write(dsl, st, List.of(st.GRAPH_NAME, st.STEP_COORDINATE, st.TARGET_TYPE, st.POSITION, st.PARAMETER_POSITION),
            List.of(st.GRAPH_NAME, st.STEP_COORDINATE, st.TARGET_TYPE, st.POSITION, st.PARAMETER_POSITION,
                st.COORDINATE, st.KIND, st.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_step_parameter_rule", graph, touchedAt);

        writeSlots(dsl, graph, touchedAt, "graphitron_occurrence_node_id_slot_member_slot_rule");
        var sm = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_MEMBER;
        write(dsl, sm, List.of(sm.GRAPH_NAME, sm.COORDINATE, sm.BOUND),
            List.of(sm.GRAPH_NAME, sm.COORDINATE, sm.BOUND, sm.KIND, sm.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_member_rule", graph, touchedAt);

        writeSlots(dsl, graph, touchedAt, "graphitron_occurrence_node_id_slot_record_slot_rule");
        var sr = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD;
        write(dsl, sr, List.of(sr.GRAPH_NAME, sr.COORDINATE, sr.CLASS_NAME),
            List.of(sr.GRAPH_NAME, sr.COORDINATE, sr.CLASS_NAME, sr.PARENT_COORDINATE, sr.KIND, sr.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_record_rule", graph, touchedAt);
        var rc = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD_COLUMN;
        write(dsl, rc, List.of(rc.GRAPH_NAME, rc.COORDINATE, rc.CLASS_NAME, rc.BOUND, rc.KEY_POSITION),
            List.of(rc.GRAPH_NAME, rc.COORDINATE, rc.CLASS_NAME, rc.BOUND, rc.KEY_POSITION,
                rc.COLUMN_SOURCE_NAME, rc.COLUMN_SCHEMA, rc.COLUMN_TABLE, rc.COLUMN_NAME, rc.TOUCHED_AT),
            "graphitron_occurrence_node_id_slot_record_column_rule", graph, touchedAt);
    }

    /**
     * The supertype rows one subtype's rule states, from the stage's rule file {@code rule}: graph,
     * coordinate, slot, kind, list depth, erased class, element class, delivery, the declared type's
     * key and the mark, in that order.
     */
    private static void writeSlots(DSLContext dsl, String graph, LocalDateTime touchedAt, String rule) {
        var s = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
        write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.LIST_DEPTH, s.ERASED_CLASS, s.ELEMENT_CLASS,
                s.DELIVERY, s.TYPE_SOURCE_NAME, s.DECLARED_TYPE, s.TOUCHED_AT),
            rule, graph, touchedAt);
    }

    /** Writes {@code target} from the stage's rule file {@code rule}, keyed by {@code key}. */
    private static void write(DSLContext dsl, Table<?> target, List<? extends Field<?>> key,
                              List<? extends Field<?>> columns, String rule, String graph, LocalDateTime touchedAt) {
        RuleText.write(dsl, target, key, columns, "graphitron", "occurrence-builds", rule, graph, touchedAt);
    }

    /**
     * Deletes the slots this reading did not mark, their subtype rows by the cascade, and the
     * projections and record columns it did not mark under a slot it did.
     */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var pj = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_PROJECTION;
        dsl.deleteFrom(pj)
            .where(pj.GRAPH_NAME.eq(graph))
            .and(pj.TOUCHED_AT.ne(touchedAt))
            .execute();
        var rc = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT_RECORD_COLUMN;
        dsl.deleteFrom(rc)
            .where(rc.GRAPH_NAME.eq(graph))
            .and(rc.TOUCHED_AT.ne(touchedAt))
            .execute();
        var s = GRAPHITRON_OCCURRENCE_NODE_ID_SLOT;
        dsl.deleteFrom(s)
            .where(s.GRAPH_NAME.eq(graph))
            .and(s.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

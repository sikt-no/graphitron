package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_SUBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.noCondition;

/**
 * What each child producer takes off its source's value, its source key, and the query an occurrence
 * starts from a derived table of keys, its lift, from its source key or from the records its own call
 * or write returned: the members of the source's class that could hand a
 * producer its source key, a depth at a time inside {@link OccurrenceDepths} after the depth's sources,
 * whose object names the class, since the accessor paths read them; then, in
 * {@link OccurrenceBindings}, each producer's source key, a selection's batch key and a service's key
 * parameter alike, from the stage's rule file for each way of taking the keys, and the rest each from
 * the rule files of its name: the member an {@code ACCESSOR} source key reads through, the lifts its
 * query starts from the source key, one per need, the columns a source key is read off and each lift
 * binds, and whether a lift's query answers each key in a slot of its own.
 *
 * <p>Each is staged, so a member, key, lift or accessor this reading no longer states is gone before
 * anything reads it.
 */
public final class OccurrenceLifts {

    private OccurrenceLifts() {}

    /**
     * The members that could hand each producer at {@code depth} its source key, staged: the depth's
     * rows hold exactly this reading's once it returns.
     */
    public static void writeCandidates(DSLContext dsl, String graph, int depth) {
        var c = GRAPHITRON_OCCURRENCE_SOURCE_KEY_CANDIDATE;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME,
                c.SLOT_METHOD_NAME, c.SLOT_DESCRIPTOR),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME, c.SLOT_METHOD_NAME,
                c.SLOT_DESCRIPTOR, c.FOUND_BY, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.KEY_OF),
            atDepth(c.GRAPH_NAME, c.COORDINATE, depth),
            "graphitron", "occurrence-depths", "graphitron_occurrence_source_key_candidate_rule", graph, depth);
    }

    /**
     * The source keys the producers take and the lifts their queries start from them, then the source
     * keys' members and columns, each statement at its own grain. A rule file per way of taking
     * the keys states each producer's one source key, staged on the producer, so two rule files
     * stating one collide; merged before anything reads it. The lifts are stated over the stored
     * source keys, one per need a producer walks, a call's none, beside the re-reads of what an
     * occurrence's own call or write returned, staged on the landing, so a source lift and a re-read
     * landing alike collide. The source key's columns are stated per position, over the stored lifts
     * for where a key is read, and the lifts' columns per lift and position, over the stored source
     * key columns. Each relation is pruned before it is merged, a referenced row's identity covering
     * what its referencing rows hold, so a source key or a column no longer read the way its details
     * say takes them with it.
     */
    public static void write(DSLContext dsl, String graph) {
        var k = GRAPHITRON_OCCURRENCE_SOURCE_KEY;
        var keyKey = List.of(k.GRAPH_NAME, k.COORDINATE);
        var keyColumns = List.of(k.GRAPH_NAME, k.COORDINATE, k.READ, k.ARITY, k.KEY_SOURCE_NAME, k.KEY_SCHEMA,
            k.KEY_TABLE, k.KEY_CONSTRAINT, k.KEY_OF);
        var keyIdentity = List.of(k.GRAPH_NAME, k.COORDINATE, k.READ);
        // A rule file per way of taking the keys: through a member, off rows handed over, by a
        // service, or off a row graphitron selected. Each states its subjects into one wide stage, with
        // the key constraint where the key table has it, so the subject and its keyed subtype are both
        // derived from the one choice of key.
        var sub = GRAPHITRON_OCCURRENCE_SOURCE_KEY_SUBJECT;
        var subKey = List.of(sub.GRAPH_NAME, sub.COORDINATE);
        var subColumns = List.of(sub.GRAPH_NAME, sub.COORDINATE, sub.KEY_SOURCE_NAME, sub.KEY_SCHEMA, sub.KEY_TABLE);
        var wide = List.of(sub.GRAPH_NAME, sub.COORDINATE, k.READ, k.ARITY, sub.KEY_SOURCE_NAME, sub.KEY_SCHEMA,
            sub.KEY_TABLE, k.KEY_CONSTRAINT, k.KEY_OF);
        var rules = List.of("graphitron_occurrence_source_key_member_rule",
            "graphitron_occurrence_source_key_handed_rule", "graphitron_occurrence_source_key_service_rule",
            "graphitron_occurrence_source_key_selected_rule");
        RuleText.fill(dsl, sub, subKey, wide, "graphitron", "occurrence-bindings", rules,
            Collections.nCopies(rules.size(), new Object[] {graph}));
        // The keyed subtype: each subject whose key table has the key. Both levels are staged before
        // either is written, pruned leaf to root and merged root to leaf; the subject's identity holds
        // the key table, which the keyed row references, so a subject whose table changed is deleted,
        // its keyed row with it, and inserted anew rather than changed under that reference.
        var staged = RuleText.staged(sub);
        RuleText.fill(dsl, k, keyKey, keyColumns, dsl.select(keyColumns.stream()
                .map(c -> org.jooq.impl.DSL.field(org.jooq.impl.DSL.name(c.getName()), c.getDataType())).toList())
            .from(staged)
            .where(org.jooq.impl.DSL.field(org.jooq.impl.DSL.name(k.KEY_CONSTRAINT.getName())).isNotNull()));
        RuleText.prune(dsl, k, keyIdentity, noCondition(), graph);
        RuleText.prune(dsl, sub, subColumns, noCondition(), graph);
        RuleText.merge(dsl, sub, subKey, subColumns, subColumns, graph);
        RuleText.merge(dsl, k, keyKey, keyIdentity, keyColumns, graph);
        var a = GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.READ, a.SLOT_SOURCE_NAME, a.SLOT_CLASS_NAME, a.SLOT_METHOD_NAME,
                a.SLOT_DESCRIPTOR),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_source_key_accessor_rule",
            graph);
        // The lifts: each from a source key, a lift per need, and each re-read of the records an
        // occurrence's own call or write returned.
        var l = GRAPHITRON_OCCURRENCE_LIFT;
        var liftKey = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE);
        var liftColumns = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE, l.ORIGIN, l.WALKS_PATH, l.START);
        var liftIdentity = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE, l.ORIGIN);
        var liftRules = List.of("graphitron_occurrence_lift_source_rule", "graphitron_occurrence_lift_result_rule");
        RuleText.fill(dsl, l, liftKey, liftColumns, "graphitron", "occurrence-bindings", liftRules,
            Collections.nCopies(liftRules.size(), new Object[] {graph}));
        RuleText.prune(dsl, l, liftIdentity, noCondition(), graph);
        RuleText.merge(dsl, l, liftKey, liftIdentity, liftColumns, graph);
        // Each source key's columns, a row per position. The read column is identity too, since a lift's
        // column references it: a column read another way is pruned, the lift columns reading it with
        // it, and merged anew.
        var c = GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
        var columnKey = List.of(c.GRAPH_NAME, c.COORDINATE, c.KEY_POSITION);
        var columnColumns = List.of(c.GRAPH_NAME, c.COORDINATE, c.READ, c.KEY_POSITION, c.READ_SOURCE_NAME,
            c.READ_SCHEMA, c.READ_TABLE, c.READ_COLUMN);
        var columnIdentity = List.of(c.GRAPH_NAME, c.COORDINATE, c.KEY_POSITION, c.READ_SOURCE_NAME,
            c.READ_SCHEMA, c.READ_TABLE, c.READ_COLUMN);
        RuleText.fill(dsl, c, columnKey, columnColumns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_source_key_column_rule", graph);
        RuleText.prune(dsl, c, columnIdentity, noCondition(), graph);
        RuleText.merge(dsl, c, columnKey, columnIdentity, columnColumns, graph);
        // Where each lift binds each value, a row per lift and position: a source lift's off the source
        // key's column at that position, a re-read's off the records returned.
        var b = GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
        var boundKey = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.KEY_POSITION);
        var boundColumns = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.ORIGIN, b.KEY_POSITION,
            b.BOUND_SOURCE_NAME, b.BOUND_SCHEMA, b.BOUND_TABLE, b.BOUND_COLUMN, b.READ_SOURCE_NAME, b.READ_SCHEMA,
            b.READ_TABLE, b.READ_COLUMN);
        var boundIdentity = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.KEY_POSITION, b.ORIGIN,
            b.READ_SOURCE_NAME, b.READ_SCHEMA, b.READ_TABLE, b.READ_COLUMN);
        var boundRules = List.of("graphitron_occurrence_lift_source_column_rule",
            "graphitron_occurrence_lift_result_column_rule");
        RuleText.fill(dsl, b, boundKey, boundColumns, "graphitron", "occurrence-bindings", boundRules,
            Collections.nCopies(boundRules.size(), new Object[] {graph}));
        RuleText.prune(dsl, b, boundIdentity, noCondition(), graph);
        RuleText.merge(dsl, b, boundKey, boundIdentity, boundColumns, graph);
    }

    /**
     * The table each lift's rows are read off: its landing type's, the routine result its rows are, or
     * the table a {@code @pivot} aggregates. Written once the lifts and the pivots hold this reading's rows.
     */
    static void writeTables(DSLContext dsl, String graph) {
        var lt = GRAPHITRON_OCCURRENCE_LIFT_TABLE;
        RuleText.stage(dsl, lt, List.of(lt.GRAPH_NAME, lt.COORDINATE, lt.LANDING_TYPE), List.of(lt.fields()),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_lift_table_rule", graph);
    }

    /**
     * States which lifts answer each key in a slot of its own, once the condition signatures hold this
     * reading's rows alone: a lift under its field's filter holds rows back, so it answers none.
     */
    static void writeSlots(DSLContext dsl, String graph) {
        var sl = GRAPHITRON_OCCURRENCE_LIFT_SLOT;
        RuleText.stage(dsl, sl, List.of(sl.GRAPH_NAME, sl.COORDINATE, sl.LANDING_TYPE),
            List.of(sl.GRAPH_NAME, sl.COORDINATE, sl.LANDING_TYPE), noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_lift_slot_rule",
            graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_SLOT;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.noCondition;

/**
 * How each child producer's keys are filled from its source: the members of the source's class that
 * could hand a producer its keys, a depth at a time inside {@link OccurrenceDepths} after the depth's
 * sources, whose object names the class, since the accessor paths read them; then, in
 * {@link OccurrenceBindings}, the key each producer is filled with and the member an
 * {@code ACCESSOR} fill reads through, a selection's batch key and a service's key parameter alike,
 * the keys from the stage's rule file for each way of taking them, the rest each from the rule file
 * of its name: the member an accessor reads through, the columns a key is read off and bound at, and
 * whether the lift's query answers each key in a slot of its own.
 *
 * <p>Each is staged, so a member, key or accessor this reading no longer states is gone before
 * anything reads it.
 */
public final class OccurrenceLifts {

    private OccurrenceLifts() {}

    /**
     * The members that could hand each producer at {@code depth} its keys, staged: the depth's rows
     * hold exactly this reading's once it returns.
     */
    public static void writeCandidates(DSLContext dsl, String graph, int depth) {
        var c = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME,
                c.SLOT_METHOD_NAME, c.SLOT_DESCRIPTOR),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME, c.SLOT_METHOD_NAME,
                c.SLOT_DESCRIPTOR, c.FOUND_BY, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.ORIGIN),
            atDepth(c.GRAPH_NAME, c.COORDINATE, depth),
            "graphitron", "occurrence-depths", "graphitron_occurrence_producer_lift_candidate_rule", graph, depth);
    }

    /**
     * The keys the producers are filled with, then their members, the accessor rule reading the lifts:
     * the lifts staged first, pruned on their key and {@code read}, which an accessor's foreign key
     * holds a lift to, so a lift no longer read through a member takes its accessor with it.
     */
    public static void write(DSLContext dsl, String graph) {
        var l = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var liftKey = List.of(l.GRAPH_NAME, l.COORDINATE);
        var liftColumns = List.of(l.GRAPH_NAME, l.COORDINATE, l.READ, l.ARITY, l.KEY_SOURCE_NAME, l.KEY_SCHEMA,
            l.KEY_TABLE, l.KEY_CONSTRAINT, l.ORIGIN, l.PATH_TARGET_TYPE, l.START);
        var liftIdentity = List.of(l.GRAPH_NAME, l.COORDINATE, l.READ);
        // A rule file per way of taking the keys: through a member, off rows handed over, by a
        // service, or off a row graphitron selected.
        var rules = List.of("graphitron_occurrence_producer_lift_member_rule",
            "graphitron_occurrence_producer_lift_handed_rule", "graphitron_occurrence_producer_lift_service_rule",
            "graphitron_occurrence_producer_lift_selected_rule");
        RuleText.fill(dsl, l, liftKey, liftColumns, "graphitron", "occurrence-bindings", rules,
            Collections.nCopies(rules.size(), new Object[] {graph}));
        RuleText.prune(dsl, l, liftIdentity, noCondition(), graph);
        RuleText.merge(dsl, l, liftKey, liftIdentity, liftColumns, graph);
        var a = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.READ, a.SLOT_SOURCE_NAME, a.SLOT_CLASS_NAME, a.SLOT_METHOD_NAME,
                a.SLOT_DESCRIPTOR),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_producer_lift_accessor_rule",
            graph);
        var k = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
        RuleText.stage(dsl, k, List.of(k.GRAPH_NAME, k.COORDINATE, k.KEY_POSITION),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.READ, k.KEY_POSITION, k.READ_SOURCE_NAME, k.READ_SCHEMA,
                k.READ_TABLE, k.READ_COLUMN, k.BOUND_SOURCE_NAME, k.BOUND_SCHEMA, k.BOUND_TABLE, k.BOUND_COLUMN),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_producer_lift_column_rule",
            graph);
        var sl = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_SLOT;
        RuleText.stage(dsl, sl, List.of(sl.GRAPH_NAME, sl.COORDINATE), List.of(sl.GRAPH_NAME, sl.COORDINATE),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_producer_lift_slot_rule",
            graph);
    }
}

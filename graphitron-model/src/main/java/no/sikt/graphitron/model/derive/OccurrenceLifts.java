package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;

/**
 * How each child producer's keys are filled from its source: the members of the source's class that
 * could hand a producer its keys, a depth at a time inside {@link OccurrenceDepths} after the depth's
 * sources, whose object names the class, since the accessor paths read them; then, in
 * {@link OccurrenceBindings}, the key each producer is filled with and the member an
 * {@code ACCESSOR} fill reads through, a selection's batch key and a service's key parameter alike,
 * each from the stage's rule file of its name.
 *
 * <p>Rows an earlier reading wrote go before they are written, so a member or a one-key path this
 * reading no longer states cannot feed a lift before the sweep reaches it.
 */
public final class OccurrenceLifts {

    private OccurrenceLifts() {}

    /** The members that could hand each producer at {@code depth} its keys. */
    public static void writeCandidates(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
        clear(dsl, c, graph, depth, touchedAt);
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME,
                c.SLOT_METHOD_NAME, c.SLOT_DESCRIPTOR),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME, c.SLOT_METHOD_NAME,
                c.SLOT_DESCRIPTOR, c.FOUND_BY, c.TOUCHED_AT),
            "graphitron", "occurrence-depths", "graphitron_occurrence_producer_lift_candidate_rule", graph, touchedAt,
            depth);
    }

    /** The keys the producers are filled with, and their members. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // The lift before the member that hangs on it; clearing the lift takes the member with it.
        var l = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        clear(dsl, l, graph, null, touchedAt);
        RuleText.write(dsl, l, List.of(l.GRAPH_NAME, l.COORDINATE),
            List.of(l.GRAPH_NAME, l.COORDINATE, l.READ, l.ARITY, l.KEY_SOURCE_NAME, l.KEY_SCHEMA, l.KEY_TABLE,
                l.KEY_CONSTRAINT, l.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_producer_lift_rule", graph, touchedAt);
        var a = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
        clear(dsl, a, graph, null, touchedAt);
        RuleText.write(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.READ, a.SLOT_SOURCE_NAME, a.SLOT_CLASS_NAME, a.SLOT_METHOD_NAME,
                a.SLOT_DESCRIPTOR, a.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_producer_lift_accessor_rule", graph,
            touchedAt);
    }

    /** Deletes the candidates of the occurrences at {@code depth}, or of all where null, this reading did not mark. */
    public static void sweepCandidates(DSLContext dsl, String graph, Integer depth, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_CANDIDATE;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .and(atDepth(t.GRAPH_NAME, t.COORDINATE, depth))
            .execute();
    }

    /** Deletes the rows at {@code depth}, or the graph's where it is null, an older reading wrote. */
    private static void clear(DSLContext dsl, Table<?> target, String graph, Integer depth, LocalDateTime touchedAt) {
        var targetGraph = target.field("GRAPH_NAME", String.class);
        dsl.deleteFrom(target)
            .where(targetGraph.eq(graph))
            .and(atDepth(targetGraph, target.field("COORDINATE", String.class), depth))
            .and(target.field("TOUCHED_AT", LocalDateTime.class).ne(touchedAt))
            .execute();
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;

/**
 * Writes the {@code @condition} calls the occurrences make, one per table each binds: the candidate
 * overloads into {@code graphitron_occurrence_call_candidate}, the call and the method it pins,
 * {@code graphitron_occurrence_condition} and the call's fills, each from the stage's rule file of
 * its name, marked with this reading. The call and its method are written from the files the
 * expressions share, {@code graphitron_occurrence_binding_call_rule} and
 * {@code graphitron_occurrence_binding_call_method_rule}, the call kind bound as {@code ?3}.
 *
 * <p>The last step of {@link OccurrenceBindings}, after {@link OccurrenceTables}: which tables a
 * condition is applied to is the bindings, so its call waits on them. Of the call relations it owns
 * the condition calls' rows and sweeps them; the service calls' are {@link OccurrenceProducers}'.
 */
public final class OccurrenceConditions {

    private OccurrenceConditions() {}

    /** States the {@code @condition} calls and what fills them. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        RuleText.write(dsl, k,
            List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME, k.METHOD_NAME,
                k.METHOD_DESCRIPTOR),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.CALL_KIND, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME,
                k.METHOD_NAME, k.METHOD_DESCRIPTOR, k.APPLICATION_COORDINATE, k.APPLICATION_DIRECTIVE,
                k.APPLICATION_ORDINAL, k.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_candidate_rule", graph, touchedAt);
        // A candidate this reading no longer states goes before the pin reads them.
        OccurrenceProducers.sweepCandidates(dsl, graph, touchedAt, "CONDITION");
        var c = GRAPHITRON_OCCURRENCE_CALL;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.APPLICATION_COORDINATE,
                c.APPLICATION_DIRECTIVE, c.APPLICATION_ORDINAL, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_call_rule", graph, touchedAt,
            "CONDITION");
        var m = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        RuleText.write(dsl, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL, m.CALL_KIND, m.METHOD_SOURCE_NAME, m.METHOD_CLASS_NAME,
                m.METHOD_NAME, m.METHOD_DESCRIPTOR, m.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_call_method_rule", graph, touchedAt,
            "CONDITION");
        // Every condition call is stated by now, so one this reading did not mark is stale; it goes
        // before the conditions and the fills read the method it pinned last time.
        OccurrenceProducers.sweepCalls(dsl, graph, touchedAt, "CONDITION");
        var o = GRAPHITRON_OCCURRENCE_CONDITION;
        RuleText.write(dsl, o, List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND),
            List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND, o.CALL_KIND, o.OVERRIDE_WRITTEN, o.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_rule", graph, touchedAt);
        OccurrenceCallParameters.writeConditions(dsl, graph, touchedAt);
    }

    /** Deletes the conditions and the condition calls' fills this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "CONDITION");
        var c = GRAPHITRON_OCCURRENCE_CONDITION;
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

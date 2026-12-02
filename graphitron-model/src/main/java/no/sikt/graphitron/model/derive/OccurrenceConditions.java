package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;

/**
 * Writes the {@code @condition} calls the occurrences make, one per table each binds: the candidate
 * overloads into {@code graphitron_occurrence_call_candidate}, the call and the method it pins,
 * {@code graphitron_occurrence_condition} and the call's fills, each from the stage's rule file of
 * its name; the call relations staged, the condition marked with this reading. The call and its
 * method are written from the files the expressions share,
 * {@code graphitron_occurrence_binding_call_rule} and
 * {@code graphitron_occurrence_binding_call_method_rule}, the call kind bound as {@code ?2}.
 *
 * <p>The last step of {@link OccurrenceBindings}, after {@link OccurrenceTables}: which tables a
 * condition is applied to is the bindings, so its call waits on them. Of the call relations it owns
 * the condition calls' rows, the call kind being each prune's slice; the service calls' are
 * {@link OccurrenceProducers}'.
 */
public final class OccurrenceConditions {

    private OccurrenceConditions() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** The call kind of a condition's call, its candidates and its method, the slice it owns of each. */
    private static final String CONDITION = "CONDITION";

    /** States the {@code @condition} calls and what fills them. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // A candidate this reading no longer states goes before the pin reads them.
        OccurrenceProducers.candidates(dsl, graph, CONDITION, STAGE,
            "graphitron_occurrence_condition_candidate_rule");
        // A condition call this reading no longer states goes before the conditions and the fills read
        // the method it pinned last time.
        OccurrenceProducers.calls(dsl, graph, CONDITION, STAGE, "graphitron_occurrence_binding_call_rule", CONDITION);
        OccurrenceProducers.methods(dsl, graph, CONDITION, STAGE, "graphitron_occurrence_binding_call_method_rule",
            CONDITION);
        var o = GRAPHITRON_OCCURRENCE_CONDITION;
        RuleText.write(dsl, o, List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND),
            List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND, o.CALL_KIND, o.OVERRIDE_WRITTEN, o.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_condition_rule", graph, touchedAt);
        OccurrenceCallParameters.writeConditions(dsl, graph, touchedAt);
    }

    /** Deletes the conditions and the condition calls' parameter bindings this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "CONDITION");
        var c = GRAPHITRON_OCCURRENCE_CONDITION;
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

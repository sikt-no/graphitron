package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_EXPRESSION;

/**
 * Writes the expressions the {@code @externalField} occurrences compute: an {@code EXPRESSION} row of
 * {@code graphitron_occurrence_binding} at each table the occurrence's values are rows of, the call on
 * it, its candidate, the method it pins and the table fill, then
 * {@code graphitron_occurrence_expression}, which ties the binding to its call. Each from the
 * stage's rule file of its name, marked with this reading; the call and its method from the files the
 * conditions share, {@code graphitron_occurrence_binding_call_rule} and
 * {@code graphitron_occurrence_binding_call_method_rule}, the call kind bound as {@code ?3}.
 *
 * <p>A step of {@link OccurrenceBindings}, after the source tables {@link OccurrenceDepths} reads are
 * written. The binding is written whether or not a method could be pinned, so a table the method does
 * not take is the stage's defect, judged against a binding with no call. Of the call relations it owns
 * the expression calls' rows and sweeps them; the service calls' are {@link OccurrenceProducers}', the
 * condition calls' {@link OccurrenceConditions}'.
 */
public final class OccurrenceExpressions {

    private OccurrenceExpressions() {}

    /** States the expression bindings, their calls and what fills them. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_expression_binding_rule", graph, touchedAt);

        var k = GRAPHITRON_OCCURRENCE_CALL_CANDIDATE;
        RuleText.write(dsl, k,
            List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME, k.METHOD_NAME,
                k.METHOD_DESCRIPTOR),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.CALL, k.CALL_KIND, k.METHOD_SOURCE_NAME, k.METHOD_CLASS_NAME,
                k.METHOD_NAME, k.METHOD_DESCRIPTOR, k.APPLICATION_COORDINATE, k.APPLICATION_DIRECTIVE,
                k.APPLICATION_ORDINAL, k.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_expression_candidate_rule", graph, touchedAt);
        // A candidate this reading no longer states goes before the pin reads them.
        OccurrenceProducers.sweepCandidates(dsl, graph, touchedAt, "EXPRESSION");
        var c = GRAPHITRON_OCCURRENCE_CALL;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.CALL, c.CALL_KIND, c.APPLICATION_COORDINATE,
                c.APPLICATION_DIRECTIVE, c.APPLICATION_ORDINAL, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_call_rule", graph, touchedAt,
            "EXPRESSION");
        var m = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        RuleText.write(dsl, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL),
            List.of(m.GRAPH_NAME, m.COORDINATE, m.CALL, m.CALL_KIND, m.METHOD_SOURCE_NAME, m.METHOD_CLASS_NAME,
                m.METHOD_NAME, m.METHOD_DESCRIPTOR, m.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_call_method_rule", graph, touchedAt,
            "EXPRESSION");
        // Every expression call is stated by now, so one this reading did not mark is stale; it goes
        // before the expressions and the fills read the method it pinned last time.
        OccurrenceProducers.sweepCalls(dsl, graph, touchedAt, "EXPRESSION");
        var e = GRAPHITRON_OCCURRENCE_EXPRESSION;
        RuleText.write(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND, e.KIND, e.CALL_KIND, e.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_expression_rule", graph, touchedAt);
        OccurrenceCallParameters.writeExpressions(dsl, graph, touchedAt);
    }

    /**
     * Deletes the expression calls' fills, the expressions and the {@code EXPRESSION} bindings this
     * reading did not mark.
     */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        OccurrenceCallParameters.sweep(dsl, graph, touchedAt, "EXPRESSION");
        var e = GRAPHITRON_OCCURRENCE_EXPRESSION;
        dsl.deleteFrom(e)
            .where(e.GRAPH_NAME.eq(graph))
            .and(e.TOUCHED_AT.ne(touchedAt))
            .execute();
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("EXPRESSION"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

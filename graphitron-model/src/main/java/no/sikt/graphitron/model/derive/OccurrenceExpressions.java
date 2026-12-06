package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_EXPRESSION;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes the expressions the {@code @externalField} occurrences compute: an {@code EXPRESSION} row of
 * {@code graphitron_occurrence_binding} at each table the occurrence's values are rows of, the call on
 * it, its candidate, the method it pins and the table fill, then
 * {@code graphitron_occurrence_expression}, which ties the binding to its call. Each from the
 * stage's rule file of its name and staged, the binding first and alone, since the call rules read it
 * and an expression whose call pinned no method has none; the call and its method from the files the
 * conditions share,
 * {@code graphitron_occurrence_binding_call_rule} and
 * {@code graphitron_occurrence_binding_call_method_rule}, the call kind bound as {@code ?2}.
 *
 * <p>A step of {@link OccurrenceBindings}, after the source tables {@link OccurrenceDepths} reads are
 * written. The binding is written whether or not a method could be pinned, so a table the method does
 * not take is the stage's defect, judged against a binding with no call. Of the call relations it owns
 * the expression calls' rows, the call kind being each prune's slice, and of the bindings the
 * {@code EXPRESSION} kind's; the service calls' are
 * {@link OccurrenceProducers}', the condition calls' {@link OccurrenceConditions}'.
 */
public final class OccurrenceExpressions {

    private OccurrenceExpressions() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** The call kind of an expression's call, its candidates and its method, the slice it owns of each. */
    private static final String EXPRESSION = "EXPRESSION";

    /** States the expression bindings, their calls and what fills them. */
    public static void write(DSLContext dsl, String graph) {
        OccurrenceBindings.stageKind(dsl, graph, EXPRESSION, STAGE, "graphitron_occurrence_expression_binding_rule");

        // A candidate this reading no longer states goes before the pin reads them.
        OccurrenceProducers.candidates(dsl, graph, EXPRESSION, STAGE,
            "graphitron_occurrence_expression_candidate_rule");
        // An expression call this reading no longer states goes before the expressions and the fills
        // read the method it pinned last time.
        OccurrenceProducers.calls(dsl, graph, EXPRESSION, STAGE, "graphitron_occurrence_binding_call_rule",
            EXPRESSION);
        OccurrenceProducers.methods(dsl, graph, EXPRESSION, STAGE, "graphitron_occurrence_binding_call_method_rule",
            EXPRESSION);
        OccurrenceProducers.declaredParameters(dsl, graph, EXPRESSION, STAGE,
            "graphitron_occurrence_binding_call_declared_parameter_rule", EXPRESSION);
        var e = GRAPHITRON_OCCURRENCE_EXPRESSION;
        RuleText.stage(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND, e.KIND, e.CALL_KIND), noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_expression_rule", graph);
        OccurrenceCallParameters.writeExpressions(dsl, graph);
    }
}

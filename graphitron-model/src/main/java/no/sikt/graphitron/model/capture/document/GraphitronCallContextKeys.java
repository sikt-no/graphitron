package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_CONTEXT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_CONTEXT_KEY_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_WRITTEN_PARAMETER;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_call_context_key}: every context key written for a parameter of
 * a call, each marked whether it is the parameter's only one, staged from
 * {@code graphitron_call_context_key_rule} for one graph; then of
 * {@code graphitron_call_context_key_type}, the declared type of the parameter each filling key
 * fills, which the stage's type-disagreement refusals read; and of
 * {@code graphitron_call_written_parameter}, each parameter name a pair or a key written once binds
 * under a call's code reference, which every call kind's parameter rules read.
 *
 * <p>A step of the graphitron anchor, after the argMapping sites, which the rule reads to find the
 * call a {@code $context} pair belongs to, and the pairs, which the written parameters read. Staged: a key the reading no longer finds is pruned, and
 * one it finds again unchanged is not written.
 */
final class GraphitronCallContextKeys {

    private GraphitronCallContextKeys() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_CALL_CONTEXT_KEY;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.PARAMETER_NAME,
                t.CONTEXT_KEY, t.ORIGIN, t.SOURCE_NAME, t.ORIGIN_LINE, t.ORIGIN_COLUMN,
                t.ORIGIN_POSITION, t.WRITTEN_ONCE),
            noCondition(), "graphitron", "call-context-keys", "graphitron_call_context_key_rule", graph);
        var k = GRAPHITRON_CALL_CONTEXT_KEY_TYPE;
        RuleText.stage(dsl, k, k.getPrimaryKey().getFields(),
            List.of(k.GRAPH_NAME, k.COORDINATE, k.DIRECTIVE_NAME, k.ORDINAL, k.OWNER, k.PARAMETER_NAME,
                k.ORIGIN_LINE, k.ORIGIN_COLUMN, k.ORIGIN_POSITION, k.PARAMETER_TYPE),
            noCondition(), "graphitron", "call-context-keys", "graphitron_call_context_key_type_rule", graph);
        var w = GRAPHITRON_CALL_WRITTEN_PARAMETER;
        RuleText.stage(dsl, w, w.getPrimaryKey().getFields(),
            List.of(w.GRAPH_NAME, w.COORDINATE, w.DIRECTIVE_NAME, w.ORDINAL, w.OWNER, w.PARAMETER_NAME,
                w.BOUND_TO, w.CONTEXT_KEY),
            noCondition(), "graphitron", "call-context-keys", "graphitron_call_written_parameter_rule", graph);
    }
}

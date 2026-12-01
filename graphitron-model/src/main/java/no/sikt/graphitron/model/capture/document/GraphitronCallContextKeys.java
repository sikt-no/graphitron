package no.sikt.graphitron.model.capture.document;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_CONTEXT_KEY;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * The writer of {@code graphitron_call_context_key}: every context key written for a parameter of
 * a call, each marked whether it is the parameter's only one, inserted from
 * {@code graphitron_call_context_key_rule} for one graph.
 *
 * <p>A step of the graphitron anchor, after the argMapping sites, which the rule reads to find the
 * call a {@code $context} pair belongs to. Marked and swept: the statement upserts on the
 * reading's instant and the delete after it takes the keys this reading no longer finds.
 */
final class GraphitronCallContextKeys {

    private GraphitronCallContextKeys() {}

    static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_CALL_CONTEXT_KEY;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.PARAMETER_NAME,
                t.CONTEXT_KEY, t.ORIGIN, t.SOURCE_NAME, t.ORIGIN_LINE, t.ORIGIN_COLUMN,
                t.ORIGIN_POSITION, t.WRITTEN_ONCE, t.TOUCHED_AT),
            "graphitron", "call-context-keys", "graphitron_call_context_key_rule", graph, touchedAt);

        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

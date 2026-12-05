package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INLINE_CALL;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_inline_call}, each field occurrence of a table-bound type's
 * projection that reads a row nested in it from a table-bound object type, its own nesting excepted,
 * staged from the stage's rule file {@code graphitron_occurrence_inline_call_rule}.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceProjections} is staged, so it
 * reads this reading's projection rows alone, and before {@link ProjectionSessions}, whose seeds and
 * steps close over these calls.
 */
public final class OccurrenceInlineCalls {

    private OccurrenceInlineCalls() {}

    /** States the graph's inline calls, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_INLINE_CALL;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CALLEE_TYPE_NAME),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_inline_call_rule", graph);
    }
}

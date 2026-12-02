package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_condition_signature}, what each field occurrence's condition
 * method takes beside the table and the arguments, from the stage's rule file
 * {@code graphitron_occurrence_condition_signature_rule}, staged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceConditions}' conditions and fills
 * are staged, so it reads this reading's rows alone.
 */
public final class OccurrenceConditionSignatures {

    private OccurrenceConditionSignatures() {}

    /** States the graph's condition signatures, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var s = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        RuleText.stage(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.BOUND),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.BOUND, s.TAKES_CONTEXT, s.TAKES_SESSION, s.TAKES_PARENT_KEYS),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_signature_rule", graph);
    }
}

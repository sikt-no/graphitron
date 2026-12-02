package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;

/**
 * Writes {@code graphitron_occurrence_condition_signature}, what each field occurrence's condition
 * method takes beside the table and the arguments, from the stage's rule file
 * {@code graphitron_occurrence_condition_signature_rule}, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceConditions}' conditions and fills
 * have written and swept, so it reads this reading's rows alone.
 */
public final class OccurrenceConditionSignatures {

    private OccurrenceConditionSignatures() {}

    /** States the graph's condition signatures, then deletes those this reading did not mark. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var s = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.BOUND),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.BOUND, s.TAKES_CONTEXT, s.TAKES_SESSION, s.TAKES_PARENT_KEYS, s.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_condition_signature_rule", graph, touchedAt);
        dsl.deleteFrom(s).where(s.GRAPH_NAME.eq(graph)).and(s.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_CONDITION;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_filter_condition}, each row input's path need that lands where
 * its own {@code @condition} is applied, from the stage's rule file
 * {@code graphitron_occurrence_filter_condition_rule}, staged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceConditions}' conditions and
 * {@link OccurrenceFilterTerms}' row inputs are staged, so it reads this reading's rows alone, and
 * before {@link OccurrenceConditionSignatures}, which reads it.
 */
public final class OccurrenceFilterConditions {

    private OccurrenceFilterConditions() {}

    /** States the graph's filter conditions, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var f = GRAPHITRON_OCCURRENCE_FILTER_CONDITION;
        RuleText.stage(dsl, f, List.of(f.GRAPH_NAME, f.COORDINATE, f.TARGET_TYPE),
            List.of(f.GRAPH_NAME, f.COORDINATE, f.TARGET_TYPE, f.TABLE_SOURCE_NAME, f.TABLE_SCHEMA, f.TABLE_NAME,
                f.BOUND),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_filter_condition_rule", graph);
    }
}

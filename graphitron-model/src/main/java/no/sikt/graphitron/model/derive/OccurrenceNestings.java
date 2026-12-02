package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_nesting}: each occurrence that is a nesting field, its fields
 * read off its parent's row, from {@code graphitron_occurrence_nesting_rule}, staged.
 */
public final class OccurrenceNestings {

    private OccurrenceNestings() {}

    /** States the graph's nesting occurrences, and prunes what the reading no longer finds. */
    public static void write(DSLContext dsl, String graph) {
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        RuleText.stage(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE), noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_nesting_rule", graph);
    }
}

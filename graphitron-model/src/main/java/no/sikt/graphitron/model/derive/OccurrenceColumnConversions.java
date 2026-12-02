package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_column_conversion}: how the value a caller passes becomes the
 * value of the column its argument or input field binds, from the stage's rule file
 * {@code graphitron_occurrence_column_conversion_rule}, staged.
 *
 * <p>A step of {@link OccurrenceBindings} after {@link OccurrenceColumns}, whose bindings it reads; a
 * binding the columns' prune deletes takes its conversion with it by the cascade.
 */
public final class OccurrenceColumnConversions {

    private OccurrenceColumnConversions() {}

    /** States the conversion of each column an argument or input field binds, and prunes the rest. */
    public static void write(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.CONVERSION), noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_column_conversion_rule", graph);
    }
}

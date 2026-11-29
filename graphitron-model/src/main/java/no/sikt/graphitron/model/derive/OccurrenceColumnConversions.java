package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;

/**
 * Writes {@code graphitron_occurrence_column_conversion}: how the value a caller passes becomes the
 * value of the column its argument or input field binds, from the stage's rule file
 * {@code graphitron_occurrence_column_conversion_rule}, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings} after {@link OccurrenceColumns}, whose bindings it reads; a
 * binding the columns' sweep deletes takes its conversion with it by the cascade.
 */
public final class OccurrenceColumnConversions {

    private OccurrenceColumnConversions() {}

    /** States the conversion of each column an argument or input field binds. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.CONVERSION, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_column_conversion_rule", graph, touchedAt);
    }

    /** Deletes the conversions this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

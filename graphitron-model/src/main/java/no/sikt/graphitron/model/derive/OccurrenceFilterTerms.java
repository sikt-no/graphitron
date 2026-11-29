package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_TERM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ROW_INPUT;

/**
 * Writes {@code graphitron_occurrence_row_input}, the arguments and input fields read under a field's
 * rows that its own call does not take, and its subtype {@code graphitron_occurrence_filter_term}, the
 * ones the field's filter compares, each from the stage's rule file of its name, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceTables}, whose table bindings say
 * which tables a field's rows are on, and after the column and node id bindings the terms are read
 * off; the producer's bindings, built classes and node fetchers it reads are the occurrence-producers
 * stage's.
 */
public final class OccurrenceFilterTerms {

    private OccurrenceFilterTerms() {}

    /** States the row inputs of the graph's fields, then the filter terms among them. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var i = GRAPHITRON_OCCURRENCE_ROW_INPUT;
        RuleText.write(dsl, i, List.of(i.GRAPH_NAME, i.COORDINATE, i.TABLE_SOURCE_NAME, i.TABLE_SCHEMA, i.TABLE_NAME),
            List.of(i.GRAPH_NAME, i.COORDINATE, i.FIELD_COORDINATE, i.TABLE_SOURCE_NAME, i.TABLE_SCHEMA, i.TABLE_NAME,
                i.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_row_input_rule", graph, touchedAt);
        var t = GRAPHITRON_OCCURRENCE_FILTER_TERM;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_filter_term_rule", graph, touchedAt);
    }

    /** Deletes the filter terms, then the row inputs, this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OCCURRENCE_FILTER_TERM;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
        var i = GRAPHITRON_OCCURRENCE_ROW_INPUT;
        dsl.deleteFrom(i)
            .where(i.GRAPH_NAME.eq(graph))
            .and(i.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

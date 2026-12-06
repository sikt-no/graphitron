package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FILTER_TERM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ROW_ELEMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ROW_INPUT;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_row_input}, the arguments and input fields read under a field's
 * rows that its own call does not take, and its subtype {@code graphitron_occurrence_filter_term}, the
 * ones the field's filter compares, each from the stage's rule file of its name, staged parent before
 * child, since the term rule reads the row inputs: a row input the reading no longer states takes its
 * term with it by the cascade. Then {@code graphitron_occurrence_row_element}, the row inputs read per
 * element of a list, off the row inputs just staged.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceTables}, whose table bindings say
 * which tables a field's rows are on, and after the column and node id bindings the terms are read
 * off; the producer's bindings, built classes and node fetchers it reads are the occurrence-producers
 * stage's.
 */
public final class OccurrenceFilterTerms {

    private OccurrenceFilterTerms() {}

    /** States the row inputs of the graph's fields, then the filter terms among them, then the row elements. */
    public static void write(DSLContext dsl, String graph) {
        var i = GRAPHITRON_OCCURRENCE_ROW_INPUT;
        RuleText.stage(dsl, i, List.of(i.GRAPH_NAME, i.COORDINATE, i.TABLE_SOURCE_NAME, i.TABLE_SCHEMA, i.TABLE_NAME),
            List.of(i.GRAPH_NAME, i.COORDINATE, i.FIELD_COORDINATE, i.TABLE_SOURCE_NAME, i.TABLE_SCHEMA, i.TABLE_NAME),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_row_input_rule", graph);
        var t = GRAPHITRON_OCCURRENCE_FILTER_TERM;
        var key = List.of(t.GRAPH_NAME, t.COORDINATE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME);
        RuleText.stage(dsl, t, key, key, noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_filter_term_rule", graph);
        var e = GRAPHITRON_OCCURRENCE_ROW_ELEMENT;
        var elementKey = List.of(e.GRAPH_NAME, e.COORDINATE);
        RuleText.stage(dsl, e, elementKey, elementKey, noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_row_element_rule", graph);
    }
}

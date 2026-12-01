package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;

/**
 * Writes {@code graphitron_occurrence_binding_extraction}: how the value each argument or input field
 * supplies reaches the call parameter it binds, from the stage's rule file, marked and swept.
 *
 * <p>A step of {@link OccurrenceBuilds} after the node ids' slots and shapes, the last of its inputs;
 * the parameter bindings and built classes it reads are written by the stages before.
 */
public final class OccurrenceBindingExtractions {

    private OccurrenceBindingExtractions() {}

    /** States how each binding's value reaches its parameter. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var e = GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
        RuleText.write(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND, e.EXTRACTION, e.COMPONENT, e.TOUCHED_AT),
            "graphitron", "occurrence-builds", "graphitron_occurrence_binding_extraction_rule", graph, touchedAt);
    }

    /** Deletes the extractions this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var e = GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
        dsl.deleteFrom(e)
            .where(e.GRAPH_NAME.eq(graph))
            .and(e.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;

/**
 * Writes {@code graphitron_occurrence_nesting}: each occurrence that is a nesting field, its fields
 * read off its parent's row, from {@code graphitron_occurrence_nesting_rule}, marked and swept.
 */
public final class OccurrenceNestings {

    private OccurrenceNestings() {}

    /** Upserts the graph's nesting occurrences, marked with this reading's instant. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        RuleText.write(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, n.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_nesting_rule", graph, touchedAt);
    }

    /** Deletes the nesting occurrences this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        dsl.deleteFrom(n).where(n.GRAPH_NAME.eq(graph)).and(n.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

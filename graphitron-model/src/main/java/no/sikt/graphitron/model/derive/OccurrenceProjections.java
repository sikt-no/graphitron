package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PROJECTION;

/**
 * Writes {@code graphitron_occurrence_projection}, each field occurrence read in a table-bound type's
 * projection, from the stage's rule file {@code graphitron_occurrence_projection_rule}, a depth at a
 * time, the depth bound as {@code ?3}, each depth marked and swept before the next reads it.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceNestings} has written and swept,
 * since a field below depth 0 is in a projection through the nesting field above it.
 */
public final class OccurrenceProjections {

    private OccurrenceProjections() {}

    /** States the graph's projected occurrences, depth by depth, then sweeps what no depth marked. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var p = GRAPHITRON_OCCURRENCE_PROJECTION;
        // A depth with nothing in a projection has nothing below it in one either.
        for (int depth = 0; ; depth++) {
            int written = RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.COORDINATE),
                List.of(p.GRAPH_NAME, p.COORDINATE, p.TYPE_NAME, p.TOUCHED_AT),
                "graphitron", "occurrence-bindings", "graphitron_occurrence_projection_rule", graph, touchedAt, depth);
            // The depth is complete, so its rows this reading did not mark go now: the next depth
            // reads only what this one stated.
            dsl.deleteFrom(p)
                .where(p.GRAPH_NAME.eq(graph))
                .and(p.TOUCHED_AT.ne(touchedAt))
                .and(OccurrenceProducers.atDepth(p.GRAPH_NAME, p.COORDINATE, depth))
                .execute();
            if (written == 0) {
                break;
            }
        }
        // Rows of a depth below the last one reached.
        dsl.deleteFrom(p).where(p.GRAPH_NAME.eq(graph)).and(p.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

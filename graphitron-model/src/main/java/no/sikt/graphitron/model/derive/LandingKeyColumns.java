package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_KEY_COLUMN;

/**
 * Writes {@code graphitron_argmapping_landing_key_column}: the key column each written argMapping path
 * projects out of the node id it lands on, from the stage's rule file, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, right after {@link OccurrenceNodeIds} states the node ids,
 * which the rule reads; the landings themselves are the argMapping stage's, written earlier.
 */
public final class LandingKeyColumns {

    private LandingKeyColumns() {}

    /**
     * States the key columns projected by the landings, from the stage's rule file
     * {@code graphitron_argmapping_landing_key_column_rule}, marked with this reading's instant.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_ARGMAPPING_LANDING_KEY_COLUMN;
        RuleText.write(dsl, t,
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND, t.TARGET_NAME,
                t.CALL_COORDINATE, t.BOUND),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND, t.TARGET_NAME,
                t.CALL_COORDINATE, t.LANDING_COORDINATE, t.BOUND, t.POSITION, t.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_argmapping_landing_key_column_rule", graph, touchedAt);
    }

    /** Deletes the key columns this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_ARGMAPPING_LANDING_KEY_COLUMN;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

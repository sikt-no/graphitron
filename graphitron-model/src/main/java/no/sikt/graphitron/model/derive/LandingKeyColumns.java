package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_KEY_COLUMN;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_argmapping_landing_key_column}: the key column each written argMapping path
 * projects out of the node id it lands on, from the stage's rule file, staged.
 *
 * <p>A step of {@link OccurrenceBindings}, right after {@link OccurrenceNodeIds} states the node ids,
 * which the rule reads; the landings themselves are the argMapping stage's, written earlier.
 */
public final class LandingKeyColumns {

    private LandingKeyColumns() {}

    /**
     * States the key columns projected by the landings, from the stage's rule file
     * {@code graphitron_argmapping_landing_key_column_rule}, and prunes what the reading no longer finds.
     */
    public static void write(DSLContext dsl, String graph) {
        var t = GRAPHITRON_ARGMAPPING_LANDING_KEY_COLUMN;
        RuleText.stage(dsl, t,
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND, t.TARGET_NAME,
                t.CALL_COORDINATE, t.NODE_TYPE_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND, t.TARGET_NAME,
                t.CALL_COORDINATE, t.LANDING_COORDINATE, t.NODE_TYPE_NAME, t.BOUND, t.POSITION),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_argmapping_landing_key_column_rule", graph);
    }
}

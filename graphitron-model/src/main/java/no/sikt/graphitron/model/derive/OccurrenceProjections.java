package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PROJECTION;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_projection}, each field occurrence read in a table-bound type's
 * projection, from the stage's rule file {@code graphitron_occurrence_projection_rule}, a depth at a
 * time, the depth bound as {@code ?2}, each depth staged, the depth being the prune's slice, before
 * the next reads it.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceNestings} is staged, since a field
 * below depth 0 is in a projection through the nesting field above it.
 */
public final class OccurrenceProjections {

    private OccurrenceProjections() {}

    /** States the graph's projected occurrences, depth by depth, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var p = GRAPHITRON_OCCURRENCE_PROJECTION;
        var key = List.of(p.GRAPH_NAME, p.COORDINATE);
        var columns = List.of(p.GRAPH_NAME, p.COORDINATE, p.TYPE_NAME);
        // A depth with nothing in a projection has nothing below it in one either, so the first empty
        // depth's prune takes every deeper row too.
        for (int depth = 0; ; depth++) {
            int staged = RuleText.fill(dsl, p, key, columns,
                "graphitron", "occurrence-bindings", "graphitron_occurrence_projection_rule", graph, depth);
            var o = GRAPHITRON_OCCURRENCE;
            RuleText.prune(dsl, p, key, exists(selectOne().from(o)
                .where(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE),
                    staged == 0 ? o.DEPTH.ge(depth) : o.DEPTH.eq(depth))), graph);
            if (staged == 0) {
                return;
            }
            RuleText.merge(dsl, p, key, key, columns, graph);
        }
    }
}

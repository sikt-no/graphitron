package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_OVERRIDDEN;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.max;

/**
 * The {@code occurrence-overrides} stage: which occurrences sit at or under a {@code @condition}
 * written with {@code override: true}, into {@code graphitron_occurrence_overridden}, a depth at a
 * time, an argument or input field taking its parent's row. Off the occurrences and the directive
 * applications alone, so it runs before {@link OccurrenceDepths}. Staged from the rule file of the
 * stage's folder, the depth binding {@code ?2} and being the prune's slice.
 */
public final class OccurrenceOverrides {

    private OccurrenceOverrides() {}

    /** This stage, whose folder holds its rule file. */
    static final String STAGE = "occurrence-overrides";

    /**
     * Stages every depth's rows of {@code graph}; a depth below the deepest has no occurrence, its rows
     * gone with them by the cascade.
     */
    public static void derive(DSLContext dsl, String graph) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph))
            .fetchOne(0, Integer.class);
        if (deepest == null) {
            return;
        }
        var ov = GRAPHITRON_OCCURRENCE_OVERRIDDEN;
        var key = List.of(ov.GRAPH_NAME, ov.COORDINATE);
        // A field may carry the override itself, at depth 0.
        for (int depth = 0; depth <= deepest; depth++) {
            RuleText.stage(dsl, ov, key, key, atDepth(ov.GRAPH_NAME, ov.COORDINATE, depth),
                "graphitron", STAGE, "graphitron_occurrence_overridden_rule", graph, depth);
        }
    }
}

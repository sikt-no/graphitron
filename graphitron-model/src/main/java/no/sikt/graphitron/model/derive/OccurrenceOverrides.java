package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_OVERRIDDEN;
import static org.jooq.impl.DSL.max;

/**
 * The {@code occurrence-overrides} stage: which occurrences sit at or under a {@code @condition}
 * written with {@code override: true}, into {@code graphitron_occurrence_overridden}, a depth at a
 * time, an argument or input field taking its parent's row. Off the occurrences and the directive
 * applications alone, so it runs before {@link OccurrenceDepths}. Written from the rule file of the
 * stage's folder, the depth binding {@code ?3}.
 */
public final class OccurrenceOverrides {

    private OccurrenceOverrides() {}

    /** This stage, whose folder holds its rule file. */
    static final String STAGE = "occurrence-overrides";

    /** Writes every depth's rows of {@code graph}, then sweeps what no depth marked. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var o = GRAPHITRON_OCCURRENCE;
        Integer deepest = dsl.select(max(o.DEPTH)).from(o)
            .where(o.GRAPH_NAME.eq(graph)).and(o.TOUCHED_AT.eq(touchedAt))
            .fetchOne(0, Integer.class);
        // A field may carry the override itself, at depth 0.
        if (deepest != null) {
            for (int depth = 0; depth <= deepest; depth++) {
                var ov = GRAPHITRON_OCCURRENCE_OVERRIDDEN;
                RuleText.write(dsl, ov, List.of(ov.GRAPH_NAME, ov.COORDINATE),
                    List.of(ov.GRAPH_NAME, ov.COORDINATE, ov.TOUCHED_AT),
                    "graphitron", STAGE, "graphitron_occurrence_overridden_rule", graph, touchedAt, depth);
            }
        }
        var l = GRAPHITRON_OCCURRENCE_OVERRIDDEN;
        dsl.deleteFrom(l)
            .where(l.GRAPH_NAME.eq(graph))
            .and(l.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

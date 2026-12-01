package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_STEP;

/**
 * The writer of {@code graphitron_argmapping_step} and {@code graphitron_argmapping_landing}: each
 * step a written argMapping entry's argument path takes, and where it lands, under each occurrence of
 * its call, for one graph.
 *
 * <p>A step of the graphitron assembly, right after the occurrences it walks. The steps are taken a
 * name at a time, the heads from {@code graphitron_argmapping_step_head_rule} and each later count
 * from {@code graphitron_argmapping_step_next_rule} over this reading's steps one count down, so
 * every statement is over one graph's rows; a path ends because each step consumes a name. The
 * landing is then the deepest step, inserted from {@code graphitron_argmapping_landing_rule}. Both
 * are marked and swept, the steps before the landing reads them, so a step an older reading took
 * cannot pass for the deepest.
 */
public final class ArgMappingLandings {

    private ArgMappingLandings() {}

    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        steps(dsl, graph, touchedAt);
        var t = GRAPHITRON_ARGMAPPING_LANDING;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND, t.TARGET_NAME,
                t.CALL_COORDINATE),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND,
                t.TARGET_NAME, t.CALL_COORDINATE, t.LANDING_COORDINATE, t.TRAILING_NAME,
                t.REPEATS_OWN_NAME, t.DESCENDS, t.RECEIVES, t.COMPONENT_KIND, t.TOUCHED_AT),
            "graphitron", "argmapping-landings", "graphitron_argmapping_landing_rule", graph, touchedAt);

        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /** The heads, then each count from the one before, then the sweep of what no count reached. */
    private static void steps(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var s = GRAPHITRON_ARGMAPPING_STEP;
        var key = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED);
        var columns = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED, s.BOUND_TO, s.SEGMENTS, s.REST, s.STEP_COORDINATE,
            s.REPEATS_OWN_NAME, s.TOUCHED_AT);
        RuleText.write(dsl, s, key, columns, "graphitron", "argmapping-landings",
            "graphitron_argmapping_step_head_rule", graph, touchedAt);
        // Each count takes this reading's paths one name further, until none has a name left: the
        // rule steps from the steps this reading marked at the count before, ?3.
        for (int count = 1; ; count++) {
            int taken = RuleText.write(dsl, s, key, columns, "graphitron", "argmapping-landings",
                "graphitron_argmapping_step_next_rule", graph, touchedAt, count);
            if (taken == 0) {
                break;
            }
        }
        dsl.deleteFrom(s)
            .where(s.GRAPH_NAME.eq(graph))
            .and(s.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

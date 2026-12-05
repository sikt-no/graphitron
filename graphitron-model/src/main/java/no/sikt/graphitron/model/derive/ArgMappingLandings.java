package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_ENTRY_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_STEP;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_argmapping_entry_call}, {@code graphitron_argmapping_step} and
 * {@code graphitron_argmapping_landing}: each written argMapping entry under each occurrence of its
 * call, each step its argument path takes there, and where it lands, for one graph.
 *
 * <p>A step of the graphitron assembly, right after the occurrences it walks. The entries under their
 * calls are staged first, from {@code graphitron_argmapping_entry_call_rule}: the step heads start
 * from them, and so does the stage's refusal of a path that lands nowhere. The steps are staged a
 * count at a time, the heads from {@code graphitron_argmapping_step_head_rule} and each later count
 * from {@code graphitron_argmapping_step_next_rule} over the steps one count down, each count pruned
 * and merged before the next reads it, so every statement is over one graph's rows; a path ends
 * because each step consumes a name. The landing is then the deepest step, staged from
 * {@code graphitron_argmapping_landing_rule} once the steps are whole, so a step an older reading took
 * cannot pass for the deepest.
 */
public final class ArgMappingLandings {

    private ArgMappingLandings() {}

    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var e = GRAPHITRON_ARGMAPPING_ENTRY_CALL;
        RuleText.stage(dsl, e, e.getPrimaryKey().getFields(),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.DIRECTIVE_NAME, e.ORDINAL, e.OWNER, e.TARGET_KIND,
                e.TARGET_NAME, e.CALL_COORDINATE),
            noCondition(), "graphitron", "argmapping-landings", "graphitron_argmapping_entry_call_rule", graph);
        steps(dsl, graph);
        var t = GRAPHITRON_ARGMAPPING_LANDING;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND,
                t.TARGET_NAME, t.CALL_COORDINATE),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OWNER, t.TARGET_KIND,
                t.TARGET_NAME, t.CALL_COORDINATE, t.LANDING_COORDINATE, t.TRAILING_NAME,
                t.REPEATS_OWN_NAME, t.DESCENDS, t.RECEIVES, t.COMPONENT_KIND),
            noCondition(), "graphitron", "argmapping-landings", "graphitron_argmapping_landing_rule", graph);
    }

    /**
     * The heads, then each count from the one before, each count its prune's slice; the count no
     * path reaches is pruned with every count past it, a step not hanging off the one before it.
     */
    private static void steps(DSLContext dsl, String graph) {
        var s = GRAPHITRON_ARGMAPPING_STEP;
        var key = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED);
        var columns = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED, s.BOUND_TO, s.SEGMENTS, s.REST, s.STEP_COORDINATE,
            s.REPEATS_OWN_NAME);
        int taken = RuleText.fill(dsl, s, key, columns, "graphitron", "argmapping-landings",
            "graphitron_argmapping_step_head_rule", graph);
        // Each count takes the paths one name further, until none has a name left: the rule steps
        // from the merged steps at the count before, ?2.
        for (int count = 1; ; count++) {
            RuleText.prune(dsl, s, key, taken == 0 ? s.CONSUMED.ge(count) : s.CONSUMED.eq(count), graph);
            if (taken == 0) {
                return;
            }
            RuleText.merge(dsl, s, key, key, columns, graph);
            taken = RuleText.fill(dsl, s, key, columns, "graphitron", "argmapping-landings",
                "graphitron_argmapping_step_next_rule", graph, count);
        }
    }
}

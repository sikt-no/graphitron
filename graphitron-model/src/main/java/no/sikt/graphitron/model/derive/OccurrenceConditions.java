package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_APPLIED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SLOT;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes the {@code @condition} calls the occurrences make, one per table each binds: first
 * {@code graphitron_occurrence_applied_table}, the table a call made at each table binding is applied
 * to, which the candidates and {@link OccurrenceFilterConditions} both read; then the candidate
 * overloads into {@code graphitron_occurrence_call_candidate}, the call and the method it pins,
 * the elements each condition call sees into {@code graphitron_occurrence_condition_slot} and the
 * input objects they reach into {@code graphitron_occurrence_condition_reach},
 * {@code graphitron_occurrence_condition} and the call's fills, each from the stage's rule file of
 * its name, each staged. The call and its method are written from the files the expressions share,
 * {@code graphitron_occurrence_binding_call_rule} and
 * {@code graphitron_occurrence_binding_call_method_rule}, the call kind bound as {@code ?2}.
 *
 * <p>The last step of {@link OccurrenceBindings}, after {@link OccurrenceTables}: which tables a
 * condition is applied to is the bindings, so its call waits on them. Of the call relations it owns
 * the condition calls' rows, the call kind being each prune's slice; the service calls' are
 * {@link OccurrenceProducers}'.
 */
public final class OccurrenceConditions {

    private OccurrenceConditions() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** The call kind of a condition's call, its candidates and its method, the slice it owns of each. */
    private static final String CONDITION = "CONDITION";

    /** States the {@code @condition} calls and what fills them. */
    public static void write(DSLContext dsl, String graph) {
        // The table each call is applied to, once the bindings and the row inputs hold this reading's
        // rows alone.
        var a = GRAPHITRON_OCCURRENCE_APPLIED_TABLE;
        RuleText.stage(dsl, a,
            List.of(a.GRAPH_NAME, a.COORDINATE, a.BOUND, a.APPLIED_SOURCE_NAME, a.APPLIED_SCHEMA, a.APPLIED_TABLE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.BOUND, a.APPLIED_SOURCE_NAME, a.APPLIED_SCHEMA, a.APPLIED_TABLE),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_applied_table_rule", graph);
        // A candidate this reading no longer states goes before the pin reads them.
        OccurrenceProducers.candidates(dsl, graph, CONDITION, STAGE,
            "graphitron_occurrence_condition_candidate_rule");
        // A condition call this reading no longer states goes before the conditions and the fills read
        // the method it pinned last time.
        OccurrenceProducers.calls(dsl, graph, CONDITION, STAGE, "graphitron_occurrence_binding_call_rule", CONDITION);
        OccurrenceProducers.methods(dsl, graph, CONDITION, STAGE, "graphitron_occurrence_binding_call_method_rule",
            CONDITION);
        // The elements each condition call sees, once the candidates say which occurrences make one,
        // and the input objects they reach; the fills read both.
        var s = GRAPHITRON_OCCURRENCE_CONDITION_SLOT;
        RuleText.stage(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT_COORDINATE),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT_COORDINATE), noCondition(), "graphitron", STAGE,
            "graphitron_occurrence_condition_slot_rule", graph);
        reach(dsl, graph);
        var o = GRAPHITRON_OCCURRENCE_CONDITION;
        RuleText.stage(dsl, o, List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND),
            List.of(o.GRAPH_NAME, o.COORDINATE, o.BOUND, o.CALL_KIND, o.OVERRIDE_WRITTEN), noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_condition_rule", graph);
        OccurrenceCallParameters.writeConditions(dsl, graph);
    }

    /** Far more depths than any input object nests; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /**
     * Fills {@code graphitron_occurrence_condition_reach}, the input objects each element a condition
     * call sees reaches without passing a list, a depth at a time: the start rule states the elements
     * at depth 0, and the step rule the fields one level below the depth above, until a step states
     * nothing. Each depth is staged, pruned and merged before the next step reads it, the depth being
     * each prune's slice, so a step reads this reading's rows alone; the depth no step reaches is
     * pruned with every depth past it.
     */
    private static void reach(DSLContext dsl, String graph) {
        reachDepth(dsl, "graphitron_occurrence_condition_reach_start_rule", graph, 0);
        for (int depth = 1;
             reachDepth(dsl, "graphitron_occurrence_condition_reach_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_occurrence_condition_reach did not converge for "
                    + graph + " in " + DEPTH_LIMIT + " depths");
            }
        }
    }

    /**
     * Stages {@code rule}'s occurrences at {@code depth}, prunes that depth's rows the stage lacks, or
     * every row from that depth on where the stage is empty, and merges the stage in; {@code depths}
     * bind {@code ?2} and on. Answers the rows staged.
     */
    private static int reachDepth(DSLContext dsl, String rule, String graph, int depth, Object... depths) {
        var r = GRAPHITRON_OCCURRENCE_CONDITION_REACH;
        List<Field<?>> key = List.of(r.GRAPH_NAME, r.SLOT_COORDINATE, r.COORDINATE);
        List<Field<?>> columns = List.of(r.GRAPH_NAME, r.SLOT_COORDINATE, r.COORDINATE, r.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, r, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, r, key, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
        return staged;
    }
}

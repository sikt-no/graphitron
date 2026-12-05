package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes when a nesting occurrence is absent: {@code graphitron_occurrence_absence_column}, the
 * parent-row columns whose null makes each field under a nesting field absent, then
 * {@code graphitron_occurrence_absence_reach}, the nesting occurrences holding such a field at any
 * depth through nesting fields, which closes over the first a depth at a time, then
 * {@code graphitron_occurrence_nesting_absence}, each of those and whether any or all of its
 * column-mapped fields being absent makes it so. Each from its rule files in the
 * {@code occurrence-bindings} folder, staged, pruned of what the reading no longer finds and merged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceColumns} and
 * {@link OccurrenceNestings} are staged, the join paths it reads being {@link OccurrenceDepths}'.
 */
public final class OccurrenceAbsences {

    private OccurrenceAbsences() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** Far more depths than any nesting chain is long; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /** States the graph's nesting absences, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        RuleText.stage(dsl, c,
            List.of(c.GRAPH_NAME, c.COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.NESTING_COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_absence_column_rule", graph);
        reach(dsl, graph);
        var a = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE), List.of(a.GRAPH_NAME, a.COORDINATE, a.MODE),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_nesting_absence_rule", graph);
    }

    /**
     * Fills {@code graphitron_occurrence_absence_reach} a depth at a time: the start rule states the
     * nesting occurrences holding a field with absence columns at depth 0, and the step rule the
     * nesting parents of the depth above, until a step states nothing. Each depth is staged, pruned
     * and merged before the next step reads it, the depth being each prune's slice, so a step reads
     * this reading's rows alone; the depth no step reaches is pruned with every depth past it.
     */
    private static void reach(DSLContext dsl, String graph) {
        reachDepth(dsl, "graphitron_occurrence_absence_reach_start_rule", graph, 0);
        for (int depth = 1;
             reachDepth(dsl, "graphitron_occurrence_absence_reach_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_occurrence_absence_reach did not converge for "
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
        var r = GRAPHITRON_OCCURRENCE_ABSENCE_REACH;
        List<Field<?>> key = List.of(r.GRAPH_NAME, r.COORDINATE);
        List<Field<?>> columns = List.of(r.GRAPH_NAME, r.COORDINATE, r.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, r, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, r, key, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
        return staged;
    }
}

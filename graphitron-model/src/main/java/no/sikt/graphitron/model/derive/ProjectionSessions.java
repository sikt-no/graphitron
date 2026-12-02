package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;

/**
 * Writes {@code graphitron_tabletype_session}, the table-bound types whose projection reads the
 * executing connection's session, staged a depth at a time: the stage's start rule
 * {@code graphitron_tabletype_session_start_rule} states the seeds at depth 0, and its step rule
 * {@code graphitron_tabletype_session_step_rule} the types whose inline calls reach one at the depth
 * above, leaving out a type already held at that depth or nearer.
 *
 * <p>Each depth is staged, pruned and merged before the next step reads it, the depth being each
 * prune's slice, so a step reads this reading's rows alone: a cycle of calls an older reading held
 * cannot hold itself up once its seed is gone. The depth no step reaches is pruned with every depth
 * past it.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceConditions}, whose conditions and
 * fills seed it, and {@link OccurrenceProjections}, whose occurrences carry each type's inline calls,
 * are staged, so it reads this reading's rows alone; the readers it reads are the
 * occurrence-depths stage's.
 */
public final class ProjectionSessions {

    private ProjectionSessions() {}

    /** This stage's folder, which holds its rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** Far more depths than any projection nests; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /** States the graph's table-bound types whose projection reads the session. */
    public static void derive(DSLContext dsl, String graph) {
        write(dsl, "graphitron_tabletype_session_start_rule", graph, 0);
        for (int depth = 1; write(dsl, "graphitron_tabletype_session_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_tabletype_session did not converge for " + graph
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
    }

    /**
     * Stages {@code rule}'s types at {@code depth}, prunes that depth's rows the stage lacks, or every
     * row from that depth on where the stage is empty, and merges the stage in; {@code depths} bind
     * {@code ?2} and on. Answers the rows staged.
     */
    private static int write(DSLContext dsl, String rule, String graph, int depth, Object... depths) {
        var t = GRAPHITRON_TABLETYPE_SESSION;
        List<Field<?>> key = List.of(t.GRAPH_NAME, t.TYPE_NAME);
        List<Field<?>> columns = List.of(t.GRAPH_NAME, t.TYPE_NAME, t.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, t, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, t, key, staged == 0 ? t.DEPTH.ge(depth) : t.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, t, key, key, columns, graph);
        return staged;
    }
}

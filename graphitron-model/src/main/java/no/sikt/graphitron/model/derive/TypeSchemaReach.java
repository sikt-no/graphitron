package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_SCHEMA_REACH;

/**
 * Fills {@code graphitron_type_schema_reach}: the closure of the types the schema leads to from an
 * entrance, staged a depth at a time.
 *
 * <p>A field nothing reaches is one nothing in the schema leads to (Alf, 2026-11-19): its type is no
 * root and no field of a reached type returns it, itself or as a member of a union or interface it
 * returns. That is a fact of the types, stated here before the results flow, so the producers
 * {@link Fetchers} stages and the result rule read it rather than the results' progress.
 *
 * <p>The start rule states the entrances at depth 0, and the step rule one step from the types at
 * the depth above, leaving out a type already reached at that depth or nearer. A view cannot state
 * the closure, and H2 evaluates a recursive view again for every row joined to it and does not
 * deduplicate. Each depth is staged, pruned and merged before the next step reads it, the depth being
 * each prune's slice, so a step reads this reading's rows alone and a type only an earlier reading
 * reached, a cycle that lost its entrance among them, hands nothing on. The depth no step reaches is
 * pruned with every depth past it.
 */
public final class TypeSchemaReach {

    private TypeSchemaReach() {}

    /** This stage's folder, which holds its rule files. */
    private static final String STAGE = "fetchers";

    /** Far more depths than any schema is deep; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    public static void derive(DSLContext dsl, String graph) {
        write(dsl, "graphitron_type_schema_reach_start_rule", graph, 0);
        for (int depth = 1; write(dsl, "graphitron_type_schema_reach_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_type_schema_reach did not converge for " + graph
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
        var r = GRAPHITRON_TYPE_SCHEMA_REACH;
        List<Field<?>> key = List.of(r.GRAPH_NAME, r.TYPE_NAME);
        List<Field<?>> columns = List.of(r.GRAPH_NAME, r.TYPE_NAME, r.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, r, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, r, key, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
        return staged;
    }
}

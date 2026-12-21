package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.schema.SchemaLoader;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_PUBLISHED;

/**
 * Fills {@code graphitron_type_published}: the types the graph's emitted schema publishes, staged a
 * depth at a time.
 *
 * <p>Every type graphitron works with publishes, save the support types the bundled directive
 * vocabulary declares for its directives' arguments: one of those publishes only where a published
 * type's field, input field or argument names it, directly or through another support type it keeps.
 * The emitted schema's printer withholds the rest, and the schema-shape planner plans no class for
 * them, both reading this one fact.
 *
 * <p>The start rule states the types the vocabulary does not declare at depth 0, and the step rule
 * one reference from the types at the depth above, leaving out a type already published at that depth
 * or nearer. Each depth is staged, pruned and merged before the next step reads it, as
 * {@link TypeSchemaReach} does and for the same reasons; the depth no step reaches is pruned with
 * every depth past it.
 */
public final class PublishedTypes {

    private PublishedTypes() {}

    /** This stage's folder, which holds its rule files. */
    private static final String STAGE = "published-types";

    /** Far more depths than any chain of support types is long; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    public static void derive(DSLContext dsl, String graph) {
        write(dsl, "graphitron_type_published_start_rule", graph, 0, SchemaLoader.DIRECTIVES_SOURCE_NAME);
        for (int depth = 1; write(dsl, "graphitron_type_published_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_type_published did not converge for " + graph
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
    }

    /**
     * Stages {@code rule}'s types at {@code depth}, prunes that depth's rows the stage lacks, or every
     * row from that depth on where the stage is empty, and merges the stage in; {@code parameters}
     * bind {@code ?2} and on. Answers the rows staged.
     */
    private static int write(DSLContext dsl, String rule, String graph, int depth, Object... parameters) {
        var r = GRAPHITRON_TYPE_PUBLISHED;
        List<Field<?>> key = List.of(r.GRAPH_NAME, r.TYPE_NAME);
        List<Field<?>> columns = List.of(r.GRAPH_NAME, r.TYPE_NAME, r.DEPTH);
        var bound = new Object[1 + parameters.length];
        bound[0] = graph;
        System.arraycopy(parameters, 0, bound, 1, parameters.length);
        int staged = RuleText.fill(dsl, r, key, columns, "graphitron", STAGE, rule, bound);
        RuleText.prune(dsl, r, key, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, r, key, key, columns, graph);
        return staged;
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE_NODE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_assert_type}, {@code graphitron_assert_type_condition} and
 * {@code graphitron_assert_type_node}: each {@code @assertType} written on an argument or input field,
 * each condition literal written under one, and the condition tree beneath each requirement, decoded
 * from the transcription's value tree by the stage's rule files, staged; then the defects of what a
 * requirement names.
 *
 * <p>Runs first among the stages that resolve the graph, right after the federation vocabulary has
 * completed {@code graphitron_type}: the defects judge an atom against every type the composed schema
 * holds, and a generated scalar's kind and class are the macro expansion's, earlier still.
 */
public final class AssertTypes {

    private AssertTypes() {}

    /** The stage's folder, which holds its rule files. */
    private static final String STAGE = "assert-types";

    /** Far more depths than any condition nests; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /** States the graph's requirements and their trees, prunes what the reading no longer finds, and raises their defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        // The conditions first, which both node rules read; a literal that is no longer one takes its
        // node by the cascade.
        var c = GRAPHITRON_ASSERT_TYPE_CONDITION;
        var cKey = List.of(c.GRAPH_NAME, c.SOURCE_NAME, c.SOURCE_LINE, c.SOURCE_COLUMN);
        RuleText.stage(dsl, c, cKey,
            List.of(c.GRAPH_NAME, c.SOURCE_NAME, c.SOURCE_LINE, c.SOURCE_COLUMN, c.FIELD_NAME, c.FIELD_LINE,
                c.FIELD_COLUMN, c.FIELD_KIND, c.FIELD_TEXT),
            noCondition(), "graphitron", STAGE, "graphitron_assert_type_condition_rule", graph);
        // The requirements merged before the nodes keyed into them; a requirement pruned takes its
        // nodes by the cascade.
        var a = GRAPHITRON_ASSERT_TYPE;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE, a.ORDINAL),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.ORDINAL, a.COMPONENT),
            noCondition(), "graphitron", STAGE, "graphitron_assert_type_rule", graph);
        nodes(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.ASSERT_TYPES);
    }

    /**
     * Fills {@code graphitron_assert_type_node} a depth at a time: the start rule states each
     * requirement's root at depth 0, and the step rule the conditions beneath the combinators at the
     * depth above, until a step states nothing. Each depth is staged, pruned and merged before the next
     * step reads it, the depth being each prune's slice, so a step reads this reading's rows alone; the
     * depth no step reaches is pruned with every depth past it.
     */
    private static void nodes(DSLContext dsl, String graph) {
        nodeDepth(dsl, "graphitron_assert_type_node_start_rule", graph, 0);
        for (int depth = 1;
             nodeDepth(dsl, "graphitron_assert_type_node_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_assert_type_node did not converge for " + graph
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
    }

    /**
     * Stages {@code rule}'s nodes at {@code depth}, prunes that depth's rows the stage lacks, or every
     * row from that depth on where the stage is empty, and merges the stage in; {@code depths} bind
     * {@code ?2} and on. Answers the rows staged.
     */
    private static int nodeDepth(DSLContext dsl, String rule, String graph, int depth, Object... depths) {
        var n = GRAPHITRON_ASSERT_TYPE_NODE;
        List<Field<?>> key = List.of(n.GRAPH_NAME, n.COORDINATE, n.ORDINAL, n.NODE_PATH);
        List<Field<?>> columns = List.of(n.GRAPH_NAME, n.COORDINATE, n.ORDINAL, n.NODE_PATH, n.PARENT_PATH,
            n.OPERATOR, n.TYPE_NAME, n.SOURCE_NAME, n.SOURCE_LINE, n.SOURCE_COLUMN, n.DEPTH);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        int staged = RuleText.fill(dsl, n, key, columns, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, n, key, staged == 0 ? n.DEPTH.ge(depth) : n.DEPTH.eq(depth), graph);
        RuleText.merge(dsl, n, key, key, columns, graph);
        return staged;
    }
}

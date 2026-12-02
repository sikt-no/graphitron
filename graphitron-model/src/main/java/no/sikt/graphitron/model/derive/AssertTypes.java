package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ASSERT_TYPE_NODE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_assert_type} and {@code graphitron_assert_type_node}: each {@code @assertType}
 * written on an argument or input field, and the condition tree beneath it, decoded from the
 * transcription's value tree, the requirement and the tree each by the stage's rule file, staged;
 * then the defects of what a requirement names.
 *
 * <p>Runs first among the stages that resolve the graph, right after the federation vocabulary has
 * completed {@code graphitron_type}: the defects judge an atom against every type the composed schema
 * holds, and a generated scalar's kind and class are the macro expansion's, earlier still.
 */
public final class AssertTypes {

    private AssertTypes() {}

    /** States the graph's requirements and their trees, prunes what the reading no longer finds, and raises their defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var a = GRAPHITRON_ASSERT_TYPE;
        var aKey = List.of(a.GRAPH_NAME, a.COORDINATE, a.ORDINAL);
        var aColumns = List.of(a.GRAPH_NAME, a.COORDINATE, a.ORDINAL, a.COMPONENT);
        RuleText.fill(dsl, a, aKey, aColumns,
            "graphitron", "assert-types", "graphitron_assert_type_rule", graph);
        var n = GRAPHITRON_ASSERT_TYPE_NODE;
        var nKey = List.of(n.GRAPH_NAME, n.COORDINATE, n.ORDINAL, n.NODE_PATH);
        var nColumns = List.of(n.GRAPH_NAME, n.COORDINATE, n.ORDINAL, n.NODE_PATH, n.PARENT_PATH, n.OPERATOR,
            n.TYPE_NAME, n.SOURCE_NAME, n.SOURCE_LINE, n.SOURCE_COLUMN);
        RuleText.fill(dsl, n, nKey, nColumns,
            "graphitron", "assert-types", "graphitron_assert_type_node_rule", graph);
        // The nodes pruned first, then the requirements, whose nodes would go by the cascade either
        // way; the requirements merged before the nodes keyed into them.
        RuleText.prune(dsl, n, nKey, noCondition(), graph);
        RuleText.prune(dsl, a, aKey, noCondition(), graph);
        RuleText.merge(dsl, a, aKey, aKey, aColumns, graph);
        RuleText.merge(dsl, n, nKey, nKey, nColumns, graph);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.ASSERT_TYPES);
    }
}

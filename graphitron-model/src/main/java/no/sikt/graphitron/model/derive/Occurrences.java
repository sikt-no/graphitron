package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CHAIN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * Fills {@code graphitron_occurrence}: every place a field or an argument is reached, at its nested
 * coordinate, staged a depth at a time; then {@code graphitron_occurrence_input_type}, the type each
 * argument and input field occurrence takes.
 *
 * <p>The stage's start rule names where chains start, and its step rule one step down from an
 * occurrence at the depth above, each a file of the stage's folder. This
 * applies the step a depth at a time, as the first-visit guard needs: a step does not enter a type
 * already on its chain, the occurrence that would close a cycle keeping its row and growing none.
 * Each depth's chain, {@code graphitron_occurrence_chain}, is written from its rule before the next
 * step reads it, so the guard is the step rule's own and no recursive query is asked of H2, which
 * states one badly over a graph that can cycle. Each depth is one statement per relation, the
 * depth bound as a parameter, so its plans are the same across passes and captures.
 *
 * <p>Each depth is staged, pruned and merged before the next step reads it, the depth being the
 * slice each prune deletes from, so the relation holds exactly this reading's rows down to the depth
 * just written. The depth no step reaches is pruned empty, and the deeper rows an older reading left
 * go with it by the cascade from their parents.
 */
public final class Occurrences {

    private Occurrences() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrences";

    /** The occurrence's columns its rules state, in their select lists' order. */
    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_OCCURRENCE.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE.COORDINATE, GRAPHITRON_OCCURRENCE.ELEMENT_COORDINATE, GRAPHITRON_OCCURRENCE.NAME,
        GRAPHITRON_OCCURRENCE.KIND, GRAPHITRON_OCCURRENCE.DEPTH, GRAPHITRON_OCCURRENCE.ELEMENT_GRAPH_REF,
        GRAPHITRON_OCCURRENCE.ELEMENT_COORDINATE_REF);

    public static void derive(DSLContext dsl, String graph) {
        starts(dsl, graph);
        chain(dsl, graph, 0);
        int bound = 1 + dsl.fetchCount(GRAPHITRON_TYPE, GRAPHITRON_TYPE.GRAPH_NAME.eq(graph));
        for (int depth = 0; step(dsl, graph, depth) > 0; depth++) {
            if (depth > bound) {
                throw new IllegalStateException("graphitron_occurrence did not converge for " + graph
                    + " in " + bound + " depths; the first-visit guard has stopped being effective");
            }
            chain(dsl, graph, depth + 1);
        }
        inputTypes(dsl, graph);
    }

    /**
     * The chains of the occurrences at {@code depth}, from the rule over the depth above's; a type an
     * older reading put on one of them goes before the next step reads it.
     */
    private static void chain(DSLContext dsl, String graph, int depth) {
        var o = GRAPHITRON_OCCURRENCE;
        var ch = GRAPHITRON_OCCURRENCE_CHAIN;
        RuleText.stage(dsl, ch, List.of(ch.GRAPH_NAME, ch.COORDINATE, ch.TYPE_NAME),
            List.of(ch.GRAPH_NAME, ch.COORDINATE, ch.TYPE_NAME),
            exists(selectOne().from(o)
                .where(o.GRAPH_NAME.eq(ch.GRAPH_NAME), o.COORDINATE.eq(ch.COORDINATE), o.DEPTH.eq(val(depth)))),
            "graphitron", STAGE, "graphitron_occurrence_chain_rule", graph, depth);
    }

    /** The type each argument and input field occurrence takes. */
    private static void inputTypes(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_INPUT_TYPE;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TYPE_NAME, t.TYPE_KIND, t.IS_LIST, t.JAVA_CLASS),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_input_type_rule", graph);
    }

    /** The chains' starts, at depth 0. */
    private static void starts(DSLContext dsl, String graph) {
        write(dsl, "graphitron_occurrence_start_rule", graph, 0);
    }

    /**
     * One depth: the step rule's children of the occurrences at {@code depth}, answering how many the
     * reading states there, written or not.
     */
    private static int step(DSLContext dsl, String graph, int depth) {
        return write(dsl, "graphitron_occurrence_step_rule", graph, depth, depth + 1);
    }

    /**
     * Stages {@code rule}'s occurrences at the depth bound last, the element reference carrying the
     * element, prunes that depth's rows the stage lacks and merges the stage in; {@code depths} bind
     * {@code ?2} and on. Answers the rows staged, which an unchanged reading still states though the
     * merge writes none of them.
     */
    private static int write(DSLContext dsl, String rule, String graph, int... depths) {
        var o = GRAPHITRON_OCCURRENCE;
        var key = List.of(o.GRAPH_NAME, o.COORDINATE);
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        for (int i = 0; i < depths.length; i++) {
            parameters[1 + i] = depths[i];
        }
        int staged = RuleText.fill(dsl, o, key, COLUMNS, "graphitron", STAGE, rule, parameters);
        RuleText.prune(dsl, o, key, o.DEPTH.eq(depths[depths.length - 1]), graph);
        RuleText.merge(dsl, o, key, key, COLUMNS, graph);
        return staged;
    }
}

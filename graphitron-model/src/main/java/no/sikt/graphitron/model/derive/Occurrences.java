package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CHAIN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * Fills {@code graphitron_occurrence}: every place a field or an argument is reached, at its nested
 * coordinate, marked and swept; then {@code graphitron_occurrence_input_type}, the type each
 * argument and input field occurrence takes.
 *
 * <p>The stage's start rule names where chains start, and its step rule one step down from an
 * occurrence this reading wrote, each a file of the stage's folder. This
 * applies the step a depth at a time, as the first-visit guard needs: a step does not enter a type
 * already on its chain, the occurrence that would close a cycle keeping its row and growing none.
 * Each depth's chain, {@code graphitron_occurrence_chain}, is written from its rule before the next
 * step reads it, so the guard is the step rule's own and no recursive query is asked of H2, which
 * states one badly over a graph that can cycle. Each depth is one statement per relation, the
 * instant and the depth bound as parameters, so its plans are the same across passes and captures.
 */
public final class Occurrences {

    private Occurrences() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrences";

    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        starts(dsl, graph, touchedAt);
        chain(dsl, graph, touchedAt, 0);
        int bound = 1 + dsl.fetchCount(GRAPHITRON_TYPE, GRAPHITRON_TYPE.GRAPH_NAME.eq(graph));
        for (int depth = 0; step(dsl, graph, touchedAt, depth) > 0; depth++) {
            if (depth > bound) {
                throw new IllegalStateException("graphitron_occurrence did not converge for " + graph
                    + " in " + bound + " depths; the first-visit guard has stopped being effective");
            }
            chain(dsl, graph, touchedAt, depth + 1);
        }
        dsl.deleteFrom(GRAPHITRON_OCCURRENCE)
            .where(GRAPHITRON_OCCURRENCE.GRAPH_NAME.eq(graph))
            .and(GRAPHITRON_OCCURRENCE.TOUCHED_AT.ne(touchedAt))
            .execute();
        dsl.deleteFrom(GRAPHITRON_OCCURRENCE_CHAIN)
            .where(GRAPHITRON_OCCURRENCE_CHAIN.GRAPH_NAME.eq(graph))
            .and(GRAPHITRON_OCCURRENCE_CHAIN.TOUCHED_AT.ne(touchedAt))
            .execute();
        inputTypes(dsl, graph, touchedAt);
    }

    /**
     * The chains of this reading's occurrences at {@code depth}, from the rule over the depth above's;
     * a type an older reading put on one of them goes before the next step reads it.
     */
    private static void chain(DSLContext dsl, String graph, LocalDateTime touchedAt, int depth) {
        var o = GRAPHITRON_OCCURRENCE;
        var ch = GRAPHITRON_OCCURRENCE_CHAIN;
        RuleText.write(dsl, ch, List.of(ch.GRAPH_NAME, ch.COORDINATE, ch.TYPE_NAME),
            List.of(ch.GRAPH_NAME, ch.COORDINATE, ch.TYPE_NAME, ch.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_chain_rule", graph, touchedAt, depth);
        dsl.deleteFrom(ch)
            .where(ch.GRAPH_NAME.eq(graph))
            .and(ch.TOUCHED_AT.ne(touchedAt))
            .andExists(selectOne().from(o)
                .where(o.GRAPH_NAME.eq(ch.GRAPH_NAME), o.COORDINATE.eq(ch.COORDINATE), o.DEPTH.eq(val(depth)),
                    o.TOUCHED_AT.eq(val(touchedAt, o.TOUCHED_AT))))
            .execute();
    }

    /** The type each argument and input field occurrence this reading kept takes, marked and swept. */
    private static void inputTypes(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OCCURRENCE_INPUT_TYPE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TYPE_NAME, t.TYPE_KIND, t.IS_LIST, t.JAVA_CLASS, t.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_input_type_rule", graph, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /** The chains' starts, at depth 0. */
    private static void starts(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        write(dsl, "graphitron_occurrence_start_rule", graph, touchedAt, 0);
    }

    /**
     * One depth: the step rule's children of this reading's occurrences at {@code depth}, answering how
     * many it wrote.
     */
    private static int step(DSLContext dsl, String graph, LocalDateTime touchedAt, int depth) {
        return write(dsl, "graphitron_occurrence_step_rule", graph, touchedAt, depth, depth + 1);
    }

    /**
     * Writes {@code rule}'s occurrences, merged on the key and marked, the element reference carrying the
     * element; {@code depths} bind {@code ?3} and on, the depth written last.
     */
    private static int write(DSLContext dsl, String rule, String graph, LocalDateTime touchedAt, Object... depths) {
        var o = GRAPHITRON_OCCURRENCE;
        var parameters = new Object[2 + depths.length];
        parameters[0] = graph;
        parameters[1] = touchedAt;
        System.arraycopy(depths, 0, parameters, 2, depths.length);
        return RuleText.write(dsl, o, List.of(o.GRAPH_NAME, o.COORDINATE),
            List.of(o.GRAPH_NAME, o.COORDINATE, o.ELEMENT_COORDINATE, o.NAME, o.KIND, o.DEPTH, o.ELEMENT_GRAPH_REF,
                o.ELEMENT_COORDINATE_REF, o.TOUCHED_AT),
            "graphitron", STAGE, rule, parameters);
    }
}

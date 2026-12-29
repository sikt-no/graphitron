package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PIVOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PIVOT_SLOT;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * Writes {@code graphitron_occurrence_pivot}, the columns each {@code @pivot} reads on the table its
 * path reaches, then {@code graphitron_occurrence_pivot_slot}, the token each slot under one picks its
 * rows by, with the {@code PIVOT_SLOT} rows of {@code graphitron_occurrence_binding} derived from it.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths}, whose join paths it reads, and
 * before the other binding kinds: a slot named as a column of its pivot's table is a {@code COLUMN} there
 * until its field takes {@code @pivot}, so what the fields under a pivot bound at its table in an earlier
 * reading goes before the slots take those places, and a field no longer a pivot has given its slots'
 * places up before a column asks. A field under a pivot binding a value of its own there, a node id for
 * example, is written again by that kind's step.
 */
public final class OccurrencePivots {

    private OccurrencePivots() {}

    /** States the pivots of the occurrences, then their slots and bindings, from the stage's two rules. */
    public static void write(DSLContext dsl, String graph) {
        var p = GRAPHITRON_OCCURRENCE_PIVOT;
        var key = List.of(p.GRAPH_NAME, p.COORDINATE);
        var columns = List.of(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE, p.TABLE_SOURCE_NAME, p.TABLE_SCHEMA,
            p.TABLE_NAME, p.ON_COLUMN_NAME, p.VALUE_COLUMN_NAME);
        RuleText.fill(dsl, p, key, columns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_pivot_rule", graph);
        // A pivot whose table changed is deleted, its slots with it, and inserted again.
        var identity = List.of(p.GRAPH_NAME, p.COORDINATE, p.TARGET_TYPE, p.TABLE_SOURCE_NAME, p.TABLE_SCHEMA,
            p.TABLE_NAME);
        RuleText.prune(dsl, p, identity, noCondition(), graph);
        RuleText.merge(dsl, p, key, identity, columns, graph);

        var s = GRAPHITRON_OCCURRENCE_PIVOT_SLOT;
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var slotKey = List.of(s.GRAPH_NAME, s.COORDINATE);
        var slotColumns = List.of(s.GRAPH_NAME, s.COORDINATE, s.BOUND, s.KIND, s.TOKEN);
        var o = GRAPHITRON_OCCURRENCE;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph), b.KIND.ne("PIVOT_SLOT"),
                exists(selectOne().from(o)
                    .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.PARENT_COORDINATE))
                    .where(o.GRAPH_NAME.eq(b.GRAPH_NAME), o.COORDINATE.eq(b.COORDINATE), o.KIND.eq("FIELD"),
                        p.BOUND.eq(b.BOUND))))
            .execute();
        OccurrenceBindings.stageSubtype(dsl, graph, s, slotKey, slotColumns, noCondition(),
            b.KIND.eq("PIVOT_SLOT"), "occurrence-bindings", "graphitron_occurrence_pivot_slot_rule", graph);
    }
}

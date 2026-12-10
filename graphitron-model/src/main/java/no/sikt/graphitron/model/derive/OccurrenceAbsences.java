package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;

/**
 * Writes when a nesting occurrence is absent: {@code graphitron_occurrence_absence_column}, the
 * parent-row columns whose null makes each field under a nesting field absent, then
 * {@code graphitron_occurrence_nesting_absence}, each nesting occurrence the query can prove absent and
 * whether any or all of its members decide it, a depth at a time from the deepest, since a nesting
 * field is a member its parent can prove only where its own row is there. Each from its rule file in
 * the {@code occurrence-bindings} folder, staged, pruned of what the reading no longer finds and
 * merged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceColumns} and
 * {@link OccurrenceNestings} are staged, the join paths it reads being {@link OccurrenceDepths}'.
 */
public final class OccurrenceAbsences {

    private OccurrenceAbsences() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** States the graph's nesting absences, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        RuleText.stage(dsl, c,
            List.of(c.GRAPH_NAME, c.COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.NESTING_COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_absence_column_rule", graph);
        var o = GRAPHITRON_OCCURRENCE;
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        Integer deepest = dsl.select(max(o.DEPTH)).from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
            .where(n.GRAPH_NAME.eq(graph))
            .fetchOne(0, Integer.class);
        var a = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        List<Field<?>> key = List.of(a.GRAPH_NAME, a.COORDINATE);
        List<Field<?>> columns = List.of(a.GRAPH_NAME, a.COORDINATE, a.MODE);
        if (deepest == null) {
            return; // no nesting occurrence, so no row: each goes with its nesting occurrence
        }
        for (int depth = deepest; depth >= 0; depth--) {
            RuleText.fill(dsl, a, key, columns, "graphitron", STAGE, "graphitron_occurrence_nesting_absence_rule",
                graph, depth);
            RuleText.prune(dsl, a, key, a.COORDINATE.in(select(o.COORDINATE).from(o)
                .where(o.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth))), graph);
            RuleText.merge(dsl, a, key, key, columns, graph);
        }
    }
}

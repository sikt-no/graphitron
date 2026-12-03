package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes when a nesting occurrence is absent: {@code graphitron_occurrence_absence_column}, the
 * parent-row columns whose null makes each field under a nesting field absent, then
 * {@code graphitron_occurrence_nesting_absence}, each nesting occurrence that can be absent and
 * whether any or all of its column-mapped fields being absent makes it so, which closes over the
 * first. Each from its rule file in the {@code occurrence-bindings} folder, staged, pruned of what the
 * reading no longer finds and merged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceColumns} and
 * {@link OccurrenceNestings} are staged, the join paths it reads being {@link OccurrenceDepths}'.
 */
public final class OccurrenceAbsences {

    private OccurrenceAbsences() {}

    /** States the graph's nesting absences, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        RuleText.stage(dsl, c,
            List.of(c.GRAPH_NAME, c.COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.NESTING_COORDINATE, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
                c.TABLE_NAME, c.COLUMN_NAME),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_absence_column_rule", graph);
        var a = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE), List.of(a.GRAPH_NAME, a.COORDINATE, a.MODE),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_nesting_absence_rule", graph);
    }
}

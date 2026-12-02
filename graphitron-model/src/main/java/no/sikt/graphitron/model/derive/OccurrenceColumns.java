package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_column}: the column each scalar occurrence reads or binds where
 * its path lands, from the stage's rule file, staged with the {@code COLUMN} rows of
 * {@code graphitron_occurrence_binding} derived from it.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths}' needs and join paths, whose
 * landings it reads, and the node ids, whose occurrences read no column; the binding claims, whose
 * written names it reads, are written before both. The prune deletes the stale columns and
 * {@code COLUMN} bindings, what hangs off them going by the cascade.
 */
public final class OccurrenceColumns {

    private OccurrenceColumns() {}

    /**
     * States the column bindings of the occurrences: the columns from
     * {@code graphitron_occurrence_column_rule}, the stage's rule file, and the {@code COLUMN} bindings
     * derived from them.
     */
    public static void write(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_COLUMN;
        OccurrenceBindings.stageSubtype(dsl, graph, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.KIND, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME,
                c.COLUMN_NAME, c.MATCHED_BY),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq("COLUMN"),
            "occurrence-bindings", "graphitron_occurrence_column_rule", graph);
    }
}

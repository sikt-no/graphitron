package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;

/**
 * Writes {@code graphitron_occurrence_column}: the column each scalar occurrence reads or binds where
 * its path lands, from the stage's rule files, under a {@code COLUMN} row of
 * {@code graphitron_occurrence_binding}, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths}' needs and join paths, whose
 * landings it reads, and the node ids, whose occurrences read no column; the binding claims, whose
 * written names it reads, are written before both. The sweep deletes the stale {@code COLUMN}
 * bindings, and the subtype rows under them go by the cascade.
 */
public final class OccurrenceColumns {

    private OccurrenceColumns() {}

    /**
     * States the column bindings of the occurrences: the {@code COLUMN} bindings from
     * {@code graphitron_occurrence_column_binding_rule}, then the columns under them from
     * {@code graphitron_occurrence_column_rule}, both the stage's rule files and one query.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_column_binding_rule", graph, touchedAt);
        var c = GRAPHITRON_OCCURRENCE_COLUMN;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.BOUND, c.KIND, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME,
                c.COLUMN_NAME, c.MATCHED_BY, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_column_rule", graph, touchedAt);
    }

    /** Deletes the COLUMN bindings this reading did not mark, the subtype rows under them by the cascade. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("COLUMN"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

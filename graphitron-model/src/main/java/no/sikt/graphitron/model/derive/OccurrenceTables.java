package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;

/**
 * Writes {@code graphitron_occurrence_binding_table}: the table each occurrence's rows or value land
 * on, from the stage's rule files, under a {@code TABLE} row of {@code graphitron_occurrence_binding},
 * marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths}' join paths, whose targets
 * are the landings, and the node id and column bindings, which an argument or input field binding a
 * table must not have; it reads stored rows only, the producers' results and the participants
 * included, and adds no rule to {@link PathNeeds}.
 */
public final class OccurrenceTables {

    private OccurrenceTables() {}

    /**
     * States the table bindings of the occurrences: the {@code TABLE} bindings from
     * {@code graphitron_occurrence_binding_table_binding_rule}, then the tables under them from
     * {@code graphitron_occurrence_binding_table_rule}, both the stage's rule files and one query.
     */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_table_binding_rule", graph,
            touchedAt);
        var t = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND, t.KIND, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME,
                t.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_table_rule", graph, touchedAt);
    }

    /** Deletes the {@code TABLE} bindings this reading did not mark, their subtype rows by the cascade. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq("TABLE"))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

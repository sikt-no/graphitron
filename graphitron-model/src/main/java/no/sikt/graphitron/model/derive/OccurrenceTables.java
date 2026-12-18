package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_DETAIL_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_binding_table}: the table each occurrence's rows or value land
 * on, from the stage's rule file, staged with the {@code TABLE} rows of
 * {@code graphitron_occurrence_binding} derived from it; then
 * {@code graphitron_occurrence_binding_detail_table}, which of those tables is a discriminated participant's
 * detail table rather than the base the participants share.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths}' join paths, whose targets
 * are the landings, and the node id and column bindings, which an argument or input field binding a
 * table must not have; it reads stored rows only, the producers' results and the participants
 * included, and adds no rule to {@link PathNeeds}.
 */
public final class OccurrenceTables {

    private OccurrenceTables() {}

    /**
     * States the table bindings of the occurrences: the tables from
     * {@code graphitron_occurrence_binding_table_rule}, the stage's rule file, and the {@code TABLE}
     * bindings derived from them; then the detail tables among them, off the participants.
     */
    public static void write(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        OccurrenceBindings.stageSubtype(dsl, graph, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND, t.KIND, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq("TABLE"),
            "occurrence-bindings", "graphitron_occurrence_binding_table_rule", graph);
        var d = GRAPHITRON_OCCURRENCE_BINDING_DETAIL_TABLE;
        RuleText.stage(dsl, d, List.of(d.GRAPH_NAME, d.COORDINATE, d.BOUND),
            List.of(d.GRAPH_NAME, d.COORDINATE, d.BOUND),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_binding_detail_table_rule", graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_CROSS_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INTERFACE_SHARED_FIELD;

/**
 * Writes the facts a discriminated read of an interface's participants scopes each participant by:
 * {@code graphitron_field_cross_column}, a scalar field read one step off its type's own table, and
 * {@code graphitron_interface_shared_field}, a field the participants answer under one alias, each
 * from its rule file in the stage's folder, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}: the join paths both rules read are occurrence-depths'.
 */
public final class ParticipantFields {

    private ParticipantFields() {}

    /** States the graph's cross columns and shared fields, then deletes those this reading did not mark. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_FIELD_CROSS_COLUMN;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME),
            List.of(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME, c.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_field_cross_column_rule", graph, touchedAt);
        dsl.deleteFrom(c).where(c.GRAPH_NAME.eq(graph)).and(c.TOUCHED_AT.ne(touchedAt)).execute();

        var s = GRAPHITRON_INTERFACE_SHARED_FIELD;
        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.INTERFACE_TYPE, s.FIELD_NAME),
            List.of(s.GRAPH_NAME, s.INTERFACE_TYPE, s.FIELD_NAME, s.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_interface_shared_field_rule", graph, touchedAt);
        dsl.deleteFrom(s).where(s.GRAPH_NAME.eq(graph)).and(s.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

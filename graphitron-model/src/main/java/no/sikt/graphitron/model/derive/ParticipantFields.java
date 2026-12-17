package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_CROSS_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INTERFACE_SHARED_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes the facts a discriminated read of an interface's participants scopes each participant by:
 * {@code graphitron_field_cross_column}, a scalar field read one step off its type's own table, and
 * {@code graphitron_interface_shared_field}, a field the participants answer under one alias, and
 * {@code graphitron_occurrence_page_resident}, a joined participant's field its base's page row
 * answers, each from its rule file in the stage's folder, staged.
 *
 * <p>A step of {@link OccurrenceBindings}: the join paths the rules read are occurrence-depths', and
 * the participant joins the residence reads are path-elements', and the columns it reads this
 * stage's own, bound before it.
 */
public final class ParticipantFields {

    private ParticipantFields() {}

    /**
     * States the graph's cross columns, shared fields and page-resident participant fields, and
     * prunes what the reading no longer finds.
     */
    public static void derive(DSLContext dsl, String graph) {
        var c = GRAPHITRON_FIELD_CROSS_COLUMN;
        var crossKey = List.of(c.GRAPH_NAME, c.TYPE_NAME, c.FIELD_NAME);
        RuleText.stage(dsl, c, crossKey, crossKey, noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_field_cross_column_rule", graph);

        var s = GRAPHITRON_INTERFACE_SHARED_FIELD;
        var sharedKey = List.of(s.GRAPH_NAME, s.INTERFACE_TYPE, s.FIELD_NAME);
        RuleText.stage(dsl, s, sharedKey, sharedKey, noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_interface_shared_field_rule", graph);

        var r = GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
        var residentKey = List.of(r.GRAPH_NAME, r.COORDINATE, r.BASE_SOURCE_NAME, r.BASE_SCHEMA, r.BASE_TABLE);
        RuleText.stage(dsl, r, residentKey,
            List.of(r.GRAPH_NAME, r.COORDINATE, r.BASE_SOURCE_NAME, r.BASE_SCHEMA, r.BASE_TABLE,
                r.PARTICIPANT_TYPE, r.TARGET_TYPE, r.KIND, r.BASE_COLUMN),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_page_resident_rule", graph);
    }
}

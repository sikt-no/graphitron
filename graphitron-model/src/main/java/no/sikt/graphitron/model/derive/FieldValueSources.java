package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_VALUE_SOURCE;
import static org.jooq.impl.DSL.noCondition;

/**
 * The writer of {@code graphitron_field_value_source}: what the schema states each output field's value
 * comes from, whatever holds its parent at an occurrence. Run after the producer claims, the binding
 * claims, the path claims and the type backings' seeds it reads, and before the accessor closure,
 * which steps only along a field stating nothing of its own.
 */
public final class FieldValueSources {

    private FieldValueSources() {}

    /** Stages the graph's field value sources whole. */
    public static void derive(DSLContext dsl, String graphName) {
        var target = GRAPHITRON_FIELD_VALUE_SOURCE;
        RuleText.stage(dsl, target, target.getPrimaryKey().getFields(),
            List.of(target.GRAPH_NAME, target.TYPE_NAME, target.FIELD_NAME, target.KIND),
            noCondition(), "graphitron", "field-value-sources", "graphitron_field_value_source_rule", graphName);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;

/**
 * Writes {@code graphitron_occurrence_binding_value}: the member each occurrence with an object
 * source reads its value by, off the accessor path that meets its need, under a {@code VALUE} row of
 * {@code graphitron_occurrence_binding}, marked and swept.
 *
 * <p>Runs after the occurrence depths, whose accessor paths it reads. The sweep deletes the stale
 * {@code VALUE} bindings, and the subtype rows under them go by the cascade.
 */
public final class OccurrenceValues {

    private OccurrenceValues() {}

    private static final String VALUE = "VALUE";

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-values";

    /**
     * States the graph's value bindings, the binding from its rule file and then the member it details
     * from the value rule, and sweeps what the reading no longer finds.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_value_binding_rule", graph, touchedAt);
        RuleText.write(dsl, v, List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND),
            List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND, v.KIND, v.SOURCE_CLASS, v.VALUE_CLASS,
                v.SLOT_SOURCE_NAME, v.SLOT_CLASS_NAME, v.SLOT_METHOD_NAME, v.SLOT_DESCRIPTOR, v.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_value_rule", graph, touchedAt);
        dsl.deleteFrom(b)
            .where(b.GRAPH_NAME.eq(graph))
            .and(b.KIND.eq(VALUE))
            .and(b.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

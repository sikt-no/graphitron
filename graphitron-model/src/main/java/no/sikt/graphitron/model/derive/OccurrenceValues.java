package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_binding_value}: the member each occurrence with an object
 * source reads its value by, off the accessor path that meets its need, staged with the {@code VALUE}
 * rows of {@code graphitron_occurrence_binding} derived from it.
 *
 * <p>Runs after the occurrence depths, whose accessor paths it reads, and the occurrence bindings,
 * whose column fills its defects judge. The prune deletes the stale values and {@code VALUE}
 * bindings, the kind being the slice. Last it raises the stage's defects.
 */
public final class OccurrenceValues {

    private OccurrenceValues() {}

    private static final String VALUE = "VALUE";

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-values";

    /**
     * States the graph's value bindings, the member each details from the value rule and the binding
     * derived from it, and prunes what the reading no longer finds.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        OccurrenceBindings.stageSubtype(dsl, graph, v, List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND),
            List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND, v.KIND, v.SOURCE_CLASS, v.VALUE_CLASS,
                v.SLOT_SOURCE_NAME, v.SLOT_CLASS_NAME, v.SLOT_METHOD_NAME, v.SLOT_DESCRIPTOR),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq(VALUE),
            STAGE, "graphitron_occurrence_value_rule", graph);
        // The values each constructed type holds, once every kind of fill is stated.
        ConstructComponents.write(dsl, graph);
        // Last, the stage's defects: the fills of a nesting type's slots that disagree in type, a
        // construct field the store states no parent for.
        EntryDefects.derive(dsl, graph, EntryDefects.NESTING_SLOTS, EntryDefects.CONSTRUCTS,
            EntryDefects.NODE_KEY_SLOTS, EntryDefects.MEMBER_TYPES);
    }
}

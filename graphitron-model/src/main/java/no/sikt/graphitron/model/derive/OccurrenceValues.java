package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_HELD_CLASS_SUPERTYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_HELD_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_HELD_VALUE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_binding_value}: the member each occurrence with an object
 * source reads its value by, off the accessor path that meets its need, staged with the {@code VALUE}
 * rows of {@code graphitron_occurrence_binding} derived from it, and
 * {@code graphitron_occurrence_held_read}: what answers each field read off what its parent holds, with
 * what its member or getter delivers, {@code graphitron_occurrence_held_value}, and the supertypes of the
 * classes delivered, {@code graphitron_held_class_supertype}.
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
     * derived from it, and what answers each field read off what its parent holds, and prunes what the reading no longer finds.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        OccurrenceBindings.stageSubtype(dsl, graph, v, List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND),
            List.of(v.GRAPH_NAME, v.COORDINATE, v.BOUND, v.KIND, v.SOURCE_CLASS, v.VALUE_CLASS,
                v.SLOT_SOURCE_NAME, v.SLOT_CLASS_NAME, v.SLOT_METHOD_NAME, v.SLOT_DESCRIPTOR),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq(VALUE),
            STAGE, "graphitron_occurrence_value_rule", graph);
        // What answers each field read off what its parent holds, the members above among it.
        var h = GRAPHITRON_OCCURRENCE_HELD_READ;
        RuleText.stage(dsl, h, List.of(h.GRAPH_NAME, h.COORDINATE), 
            List.of(h.GRAPH_NAME, h.COORDINATE, h.ANSWERED_BY, h.NAME_ANSWERS),
            h.GRAPH_NAME.eq(graph), "graphitron", STAGE, "graphitron_occurrence_held_read_rule", graph);
        // What the member or the getter of each delivers, and what each class delivered is an instance of.
        var hv = GRAPHITRON_OCCURRENCE_HELD_VALUE;
        RuleText.stage(dsl, hv, List.of(hv.GRAPH_NAME, hv.COORDINATE),
            List.of(hv.GRAPH_NAME, hv.COORDINATE, hv.CLASS_NAME, hv.METHOD_NAME, hv.DECLARED_TYPE, hv.DELIVERY,
                hv.VALUE_CLASS, hv.ELEMENT_CLASS),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_held_value_rule", graph);
        supertypes(dsl, graph);
        // The values each constructed type holds, once every kind of fill is stated.
        ConstructComponents.write(dsl, graph);
        // Last, the stage's defects: the fills of a nesting type's slots that disagree in type, a
        // construct field the store states no parent for, a member or a getter delivering what its field
        // cannot hold, a value a handed record alone does not answer.
        EntryDefects.derive(dsl, graph, EntryDefects.NESTING_SLOTS, EntryDefects.CONSTRUCTS,
            EntryDefects.NODE_KEY_SLOTS, EntryDefects.HELD_VALUES, EntryDefects.HELD_READS);
    }

    /**
     * States the supertypes of the classes the held values are of, a depth at a time: each round climbs one
     * clause from the round before and writes what no nearer round reached, and one reaching nothing prunes
     * every depth from its own on. A class has finitely many supertypes and each is written once, so the
     * rounds end.
     */
    private static void supertypes(DSLContext dsl, String graph) {
        var t = GRAPHITRON_HELD_CLASS_SUPERTYPE;
        var key = List.<Field<?>>of(t.GRAPH_NAME, t.CLASS_NAME, t.SUPERTYPE_NAME);
        var columns = List.<Field<?>>of(t.GRAPH_NAME, t.CLASS_NAME, t.SUPERTYPE_NAME, t.DEPTH);
        int staged = 1;
        for (int depth = 1; staged > 0; depth++) {
            staged = depth == 1
                ? RuleText.fill(dsl, t, key, columns, "graphitron", STAGE,
                    "graphitron_held_class_supertype_start_rule", graph)
                : RuleText.fill(dsl, t, key, columns, "graphitron", STAGE,
                    "graphitron_held_class_supertype_step_rule", graph, depth - 1);
            RuleText.prune(dsl, t, key, staged == 0 ? t.DEPTH.ge(depth) : t.DEPTH.eq(depth), graph);
            RuleText.merge(dsl, t, key, key, columns, graph);
        }
    }
}

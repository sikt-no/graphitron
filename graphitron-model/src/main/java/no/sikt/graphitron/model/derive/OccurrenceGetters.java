package no.sikt.graphitron.model.derive;

import org.jooq.DSLContext;

/**
 * Writes the getter calls: a field with arguments read off the object its parent holds is read by
 * a getter of its class taking those arguments, which is a call like a {@code @service} method's,
 * its parameters filled by the arguments of their names. The candidates are the field's getters
 * taking parameters, from the stage's rule file of their name; the call and its method the one the
 * take rule chooses, {@link OccurrenceProducers#take(DSLContext, String, String, String, String)};
 * then the parameter list, and what fills each, {@link OccurrenceCallParameters#writeGetters}.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceDepths} has said which occurrences
 * are read off an object and which class it is. Of the call relations it owns the {@code GETTER}
 * kind's rows, the call kind being each prune's slice.
 */
public final class OccurrenceGetters {

    private OccurrenceGetters() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** The call kind of a getter's call, its candidates and its method, the slice it owns of each. */
    private static final String GETTER = "GETTER";

    /** States the getter calls and what fills them. */
    public static void write(DSLContext dsl, String graph) {
        OccurrenceProducers.candidates(dsl, graph, GETTER, STAGE, "graphitron_occurrence_getter_candidate_rule");
        OccurrenceProducers.take(dsl, graph, GETTER, STAGE, "graphitron_occurrence_getter_take_rule");
        OccurrenceProducers.declaredParameters(dsl, graph, GETTER, STAGE,
            "graphitron_occurrence_binding_call_declared_parameter_rule", GETTER);
        OccurrenceCallParameters.writeGetters(dsl, graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_binding_extraction}: how the value each argument or input field
 * supplies reaches the call parameter, the routine step's parameter or the built class's member it binds, and the container it is gathered in, from the stage's rule
 * file, staged.
 *
 * <p>A step of {@link OccurrenceBuilds} after the node ids' slots and shapes, the last of its inputs;
 * the parameter and member bindings and built classes it reads are written before it.
 */
public final class OccurrenceBindingExtractions {

    private OccurrenceBindingExtractions() {}

    /** States how each binding's value reaches its parameter or member, and prunes what the reading no longer finds. */
    public static void write(DSLContext dsl, String graph) {
        var e = GRAPHITRON_OCCURRENCE_BINDING_EXTRACTION;
        RuleText.stage(dsl, e, List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.BOUND, e.KIND, e.EXTRACTION, e.CONTAINER, e.COMPONENT), noCondition(),
            "graphitron", "occurrence-builds", "graphitron_occurrence_binding_extraction_rule", graph);
    }
}

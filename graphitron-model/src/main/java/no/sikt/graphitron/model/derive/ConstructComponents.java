package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_COMPONENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_PARENT;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_construct_component}: the values each type a {@code @construct} builds holds,
 * one per slot, as the Java type every fill of the slot agrees on, from the stage's rule file, staged;
 * then {@code graphitron_construct_parent}, what each construct builds from, which reads them.
 *
 * <p>A step of {@link OccurrenceValues}, which runs after every kind of fill is stated.
 */
public final class ConstructComponents {

    private ConstructComponents() {}

    /**
     * States the components from the rule file {@code graphitron_construct_component_rule}, and prunes
     * what the reading no longer finds.
     */
    public static void write(DSLContext dsl, String graph) {
        var t = GRAPHITRON_CONSTRUCT_COMPONENT;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.TYPE_NAME, t.SLOT),
            List.of(t.GRAPH_NAME, t.TYPE_NAME, t.SLOT, t.POSITION, t.JAVA_TYPE),
            noCondition(), "graphitron", OccurrenceValues.STAGE, "graphitron_construct_component_rule", graph);
        // What each construct builds from, which reads the components just stated.
        var c = GRAPHITRON_CONSTRUCT_PARENT;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.PARENT_KIND, c.PARENT_CLASS),
            noCondition(), "graphitron", OccurrenceValues.STAGE, "graphitron_construct_parent_rule", graph);
    }
}

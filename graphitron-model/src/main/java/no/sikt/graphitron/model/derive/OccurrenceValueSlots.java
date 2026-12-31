package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;
import java.util.Locale;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_PLACE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT_PARAMETER;

/**
 * Writes {@code graphitron_occurrence_value_place}, {@code graphitron_occurrence_value_slot} and the
 * slot's subtypes: the places a value that is no node id may land on in Java and the class arriving
 * at each, then where each value lands and whether it fits there, one kind of place and call at a
 * time: a service's or a root routine's from the producers stage's rule files, a {@code @condition}'s
 * from occurrence-builds' own, each written by the stage that writes those places. A {@code PARAMETER}
 * of a service's or a root routine's call is written once that kind's fills are, ahead of the defect
 * rule reading it; a {@code MEMBER} once the member bindings of its kind are. The places are staged
 * first, then the slots, which read their verdicts off the places, then the subtype, which reads its
 * key off the place each slot names, the kind and the call kind being the slice each prunes, so a
 * reader after it sees only this reading's verdicts.
 */
public final class OccurrenceValueSlots {

    private OccurrenceValueSlots() {}

    static final String PARAMETER = "PARAMETER";
    static final String MEMBER = "MEMBER";

    /** The stage whose folder holds the service and root routine calls' places' rule files. */
    private static final String PRODUCERS = "occurrence-producers";

    /** The stage whose folder holds the {@code @condition} calls' places' rule files. */
    private static final String BUILDS = "occurrence-builds";

    /** Stages the places of {@code kind} that {@code statedBy}'s calls state. */
    public static void write(DSLContext dsl, String graph, String kind, String statedBy) {
        if (OccurrenceBuilds.CONDITION.equals(statedBy)) {
            stage(dsl, graph, BUILDS, "condition", kind, statedBy, graph, kind);
        } else {
            stage(dsl, graph, PRODUCERS, "producer", kind, statedBy, graph, kind, statedBy);
        }
    }

    /**
     * The places one kind of call states, from {@code stage}'s rule files named for {@code owner}: the
     * places of the kind and call kind staged from the kind's own file, pruned of that slice and
     * merged, then the slots read off them the same way, then the subtype of the kind read off the
     * slots and their places. A place and a slot are pruned on their key, kind and call kind, so one
     * whose kind changed is deleted and inserted again, its slot and subtype with it by the cascade.
     * {@code parameters} bind the graph, the kind and, for the producers' files, the call kind.
     */
    private static void stage(DSLContext dsl, String graph, String stage, String owner, String kind,
                              String statedBy, Object... parameters) {
        String prefix = "graphitron_occurrence_" + owner + "_value_";
        var pl = GRAPHITRON_OCCURRENCE_VALUE_PLACE;
        var placeKey = List.of(pl.GRAPH_NAME, pl.COORDINATE, pl.SLOT);
        var placeIdentity = List.of(pl.GRAPH_NAME, pl.COORDINATE, pl.SLOT, pl.KIND, pl.STATED_BY);
        var placeColumns = List.of(pl.GRAPH_NAME, pl.COORDINATE, pl.KIND, pl.STATED_BY, pl.CALL_COORDINATE,
            pl.CALL, pl.POSITION, pl.BOUND, pl.ELEMENT_CLASS, pl.TAKES_MANY, pl.CONTAINER, pl.COMPONENT_CLASS);
        // The places' rule files are one per kind, so they bind the graph and the call kind alone.
        Object[] placeParameters = new Object[parameters.length - 1];
        placeParameters[0] = parameters[0];
        System.arraycopy(parameters, 2, placeParameters, 1, parameters.length - 2);
        RuleText.fill(dsl, pl, placeKey, placeColumns, "graphitron", stage,
            prefix + "place_" + kind.toLowerCase(Locale.ROOT) + "_rule", placeParameters);
        RuleText.prune(dsl, pl, placeIdentity, pl.KIND.eq(kind).and(pl.STATED_BY.eq(statedBy)), graph);
        RuleText.merge(dsl, pl, placeKey, placeIdentity, placeColumns, graph);
        var s = GRAPHITRON_OCCURRENCE_VALUE_SLOT;
        var slotKey = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT);
        var slotIdentity = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.STATED_BY);
        var slotColumns = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.STATED_BY, s.ELEMENT_CLASS,
            s.TAKES_MANY, s.CONTAINER, s.ARRIVES_MANY, s.ARRIVAL_KIND);
        RuleText.fill(dsl, s, slotKey, slotColumns, "graphitron", stage, prefix + "slot_rule", parameters);
        RuleText.prune(dsl, s, slotIdentity, s.KIND.eq(kind).and(s.STATED_BY.eq(statedBy)), graph);
        RuleText.merge(dsl, s, slotKey, slotIdentity, slotColumns, graph);
        if (PARAMETER.equals(kind)) {
            var p = GRAPHITRON_OCCURRENCE_VALUE_SLOT_PARAMETER;
            var key = List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION);
            var columns = List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION, p.COORDINATE, p.KIND,
                p.STATED_BY);
            RuleText.stage(dsl, p, key, columns, p.STATED_BY.eq(statedBy), "graphitron", stage,
                prefix + "slot_parameter_rule", parameters);
        } else {
            var m = GRAPHITRON_OCCURRENCE_VALUE_SLOT_MEMBER;
            var key = List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND);
            var columns = List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND, m.KIND, m.STATED_BY);
            RuleText.stage(dsl, m, key, columns, m.STATED_BY.eq(statedBy), "graphitron", stage,
                prefix + "slot_member_rule", parameters);
        }
    }
}

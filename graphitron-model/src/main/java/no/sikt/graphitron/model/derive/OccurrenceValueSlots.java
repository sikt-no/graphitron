package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_VALUE_SLOT_PARAMETER;

/**
 * Writes {@code graphitron_occurrence_value_slot} and its subtypes: where each value that is no node id
 * lands in Java, and whether it fits there, one kind of place and call at a time: a service's or a
 * root routine's from the producers stage's rule files, a {@code @condition}'s from occurrence-builds'
 * own, each written by the stage that writes those places. A {@code PARAMETER} of a service's or
 * a root routine's call is written once that kind's fills are, ahead of the defect rule reading it; a
 * {@code MEMBER} once the member bindings of its kind are. Each write stages the place and its subtype,
 * the kind and the call kind being the slice each prunes, so a reader after it sees only this
 * reading's verdicts.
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
     * place and the subtype of its kind each filled, then pruned of the kind's and call kind's slice,
     * the subtype first, then merged, the place first. A place is pruned on its key, kind and call
     * kind, which its subtype's key holds it to. {@code parameters} bind the graph, the kind and, for
     * the producers' files, the call kind.
     */
    private static void stage(DSLContext dsl, String graph, String stage, String owner, String kind,
                              String statedBy, Object... parameters) {
        String prefix = "graphitron_occurrence_" + owner + "_value_slot";
        var s = GRAPHITRON_OCCURRENCE_VALUE_SLOT;
        var slotKey = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT);
        var slotIdentity = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.STATED_BY);
        var slotColumns = List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.STATED_BY, s.ELEMENT_CLASS,
            s.TAKES_MANY, s.ARRIVES_MANY, s.ARRIVAL_KIND);
        RuleText.fill(dsl, s, slotKey, slotColumns, "graphitron", stage, prefix + "_rule", parameters);
        if (PARAMETER.equals(kind)) {
            var p = GRAPHITRON_OCCURRENCE_VALUE_SLOT_PARAMETER;
            var key = List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION);
            var columns = List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION, p.COORDINATE, p.KIND,
                p.STATED_BY);
            RuleText.fill(dsl, p, key, columns, "graphitron", stage, prefix + "_parameter_rule", parameters);
            RuleText.prune(dsl, p, key, p.STATED_BY.eq(statedBy), graph);
            pruneAndMerge(dsl, graph, kind, statedBy, slotKey, slotIdentity, slotColumns);
            RuleText.merge(dsl, p, key, key, columns, graph);
        } else {
            var m = GRAPHITRON_OCCURRENCE_VALUE_SLOT_MEMBER;
            var key = List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND);
            var columns = List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND, m.KIND, m.STATED_BY);
            RuleText.fill(dsl, m, key, columns, "graphitron", stage, prefix + "_member_rule", parameters);
            RuleText.prune(dsl, m, key, m.STATED_BY.eq(statedBy), graph);
            pruneAndMerge(dsl, graph, kind, statedBy, slotKey, slotIdentity, slotColumns);
            RuleText.merge(dsl, m, key, key, columns, graph);
        }
    }

    /** Prunes the places of {@code kind} {@code statedBy} states, then merges the staged ones. */
    private static void pruneAndMerge(DSLContext dsl, String graph, String kind, String statedBy,
                                      List<? extends Field<?>> key, List<? extends Field<?>> identity,
                                      List<? extends Field<?>> columns) {
        var s = GRAPHITRON_OCCURRENCE_VALUE_SLOT;
        RuleText.prune(dsl, s, identity, s.KIND.eq(kind).and(s.STATED_BY.eq(statedBy)), graph);
        RuleText.merge(dsl, s, key, identity, columns, graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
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
 * {@code MEMBER} once the member bindings of its kind are. Each write ends by sweeping the places of
 * its kind and call this reading did not mark, their subtype rows by the cascade, so a reader after it
 * sees only this reading's verdicts.
 */
public final class OccurrenceValueSlots {

    private OccurrenceValueSlots() {}

    static final String PARAMETER = "PARAMETER";
    static final String MEMBER = "MEMBER";

    /** The stage whose folder holds the service and root routine calls' places' rule files. */
    private static final String PRODUCERS = "occurrence-producers";

    /** The stage whose folder holds the {@code @condition} calls' places' rule files. */
    private static final String BUILDS = "occurrence-builds";

    /** Writes the places of {@code kind} that {@code statedBy}'s calls state, then sweeps the unmarked. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt, String kind, String statedBy) {
        var s = GRAPHITRON_OCCURRENCE_VALUE_SLOT;
        if (OccurrenceBuilds.CONDITION.equals(statedBy)) {
            writeFromFiles(dsl, BUILDS, "condition", kind, graph, touchedAt, kind);
        } else {
            writeFromFiles(dsl, PRODUCERS, "producer", kind, graph, touchedAt, kind, statedBy);
        }
        // A subtype row hangs under its slot by kind and owner, so the slot's sweep takes it too.
        dsl.deleteFrom(s)
            .where(s.GRAPH_NAME.eq(graph))
            .and(s.KIND.eq(kind))
            .and(s.STATED_BY.eq(statedBy))
            .and(s.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    /**
     * The places one kind of call states, from {@code stage}'s rule files named for {@code owner}: the
     * place, then the subtype of its kind. {@code parameters} bind the graph, the mark, the kind and,
     * for the producers' files, the call kind.
     */
    private static void writeFromFiles(DSLContext dsl, String stage, String owner, String kind,
                                       Object... parameters) {
        String prefix = "graphitron_occurrence_" + owner + "_value_slot";
        var s = GRAPHITRON_OCCURRENCE_VALUE_SLOT;
        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.SLOT, s.KIND, s.STATED_BY, s.ELEMENT_CLASS, s.TAKES_MANY,
                s.ARRIVES_MANY, s.ARRIVAL_KIND, s.TOUCHED_AT),
            "graphitron", stage, prefix + "_rule", parameters);
        if (PARAMETER.equals(kind)) {
            var p = GRAPHITRON_OCCURRENCE_VALUE_SLOT_PARAMETER;
            RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION),
                List.of(p.GRAPH_NAME, p.CALL_COORDINATE, p.CALL, p.POSITION, p.COORDINATE, p.KIND, p.STATED_BY,
                    p.TOUCHED_AT),
                "graphitron", stage, prefix + "_parameter_rule", parameters);
        } else {
            var m = GRAPHITRON_OCCURRENCE_VALUE_SLOT_MEMBER;
            RuleText.write(dsl, m, List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND),
                List.of(m.GRAPH_NAME, m.COORDINATE, m.BOUND, m.KIND, m.STATED_BY, m.TOUCHED_AT),
                "graphitron", stage, prefix + "_member_rule", parameters);
        }
    }
}

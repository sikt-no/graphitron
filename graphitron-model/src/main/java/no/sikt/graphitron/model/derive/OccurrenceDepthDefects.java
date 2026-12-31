package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIST_ELEMENT_DEFECT;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-depth-defects} stage: the defects judging what {@link OccurrenceDepths} and
 * {@link OccurrenceBuilds} write, a child producer's lift and the key it takes, and the column a
 * field reads or writes, from their rule files of the stage's folder, one per family. A stage of their
 * own, so neither the depth loop nor the gatherer's last rule carries them. First, the rules each list
 * element occurrence breaks, staged into {@code graphitron_occurrence_list_element_defect}, which the
 * defect rule groups to the declaration.
 */
public final class OccurrenceDepthDefects {

    private OccurrenceDepthDefects() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-depth-defects";

    /** Stages the list element defects, then the stage's defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        var t = GRAPHITRON_OCCURRENCE_LIST_ELEMENT_DEFECT;
        var key = List.of(t.GRAPH_NAME, t.COORDINATE, t.CODE);
        RuleText.stage(dsl, t, key, key, noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_list_element_defect_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.DEPTHS, EntryDefects.RESULT_SHAPES, EntryDefects.ROUTINE_RETURNS,
            EntryDefects.COLUMNS, EntryDefects.NEEDS, EntryDefects.FILTERS,
            EntryDefects.ROUTINE_WRITES, EntryDefects.ROUTINE_READ_PAYLOADS, EntryDefects.DML_WRITES, EntryDefects.SPLIT_QUERIES, EntryDefects.PIVOT_PARENTS, EntryDefects.MEMBER_PATHS,
            EntryDefects.CHILD_ROUTINES, EntryDefects.CHILD_ROUTINE_CALLS, EntryDefects.CONNECTIONS, EntryDefects.HANDED_PARTICIPANTS, EntryDefects.PARTICIPANT_ROUTES,
            EntryDefects.FACET_CARRIERS,
            EntryDefects.FACET_REFERENCES);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIST_ELEMENT_DEFECT;

/**
 * The {@code occurrence-depth-defects} stage: the defects judging what {@link OccurrenceDepths} and
 * {@link OccurrenceBuilds} write, a child producer's lift and the key it takes, and the column a
 * field reads or writes, from their rule files of the stage's folder, one per family. A stage of their
 * own, so neither the depth loop nor the gatherer's last rule carries them. First, the rules each list element occurrence breaks, into
 * {@code graphitron_occurrence_list_element_defect}, which the defect rule groups to the declaration.
 */
public final class OccurrenceDepthDefects {

    private OccurrenceDepthDefects() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-depth-defects";

    /** Writes the stage's defects, marked with this reading. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt) {
        var t = GRAPHITRON_OCCURRENCE_LIST_ELEMENT_DEFECT;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.CODE),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CODE, t.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_list_element_defect_rule", graph, readAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph), t.TOUCHED_AT.ne(readAt)).execute();
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.DEPTHS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.RESULT_SHAPES);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.PARTICIPANT_DETAILS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.COLUMNS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.NEEDS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.FILTERS);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.ROUTINE_WRITES);
        EntryDefects.derive(dsl, graph, readAt, EntryDefects.SPLIT_QUERIES);
    }
}

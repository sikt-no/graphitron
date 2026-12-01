package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_MEMBER;

/**
 * The members a per-member defect names, written under it in {@code graphitron_entry_defect_member}
 * from the member rule of the stage owning the defect: a polymorphic {@code @nodeId}'s,
 * occurrence-builds', and a {@code @discriminate}'s, table-types', each a rule file of its stage.
 * Each stage's defects are written by {@link EntryDefects} just before this runs in that stage; this
 * reads the rows that reading marked and marks its own with the same instant, and
 * {@link EntryDefects#sweep} takes what the reading did not mark.
 */
public final class EntryDefectMembers {

    private EntryDefectMembers() {}

    /** occurrence-builds' member rule, the polymorphic {@code @nodeId}'s members: a file of the stage. */
    public static final String BUILDS = "graphitron_occurrence_build_entry_defect_member_rule";

    /** table-types' member rule, the {@code @discriminate}'s members: a file of the stage. */
    public static final String GRAPHITRON = "graphitron_entry_defect_member_rule";

    /**
     * Writes the members {@code rule}, a file of {@code stage}, names under each of the graph's
     * defects the reading marked in that stage; the file keeps a row only under such a defect.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt, String rule, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_MEMBER;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE,
                t.STAGE, t.MEMBER_TYPE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.MEMBER_TYPE_NAME, t.TOUCHED_AT),
            "graphitron", stage, rule, graph, readAt, stage);
    }
}

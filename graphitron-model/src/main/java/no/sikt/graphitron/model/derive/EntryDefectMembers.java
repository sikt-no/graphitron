package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_MEMBER;

/**
 * The members a per-member defect names, written in {@code graphitron_entry_defect_member} from the
 * member rule of the stage owning the defect: a polymorphic {@code @nodeId}'s, binding-claims' for a
 * member that is no node and occurrence-builds' for one its slot cannot take, and a
 * {@code @discriminate}'s, table-types', each a rule file of its stage. The stage runs this
 * before {@link EntryDefects#derive}, and its defect rule raises the defect at the directive from the
 * members stored here, so the two cannot disagree. This stages its rows the way the defects are
 * staged, the stage being the slice it prunes.
 */
public final class EntryDefectMembers {

    private EntryDefectMembers() {}

    /** binding-claims' member rule, a polymorphic {@code @nodeId}'s members that are no node: a file of the stage. */
    public static final String BINDING_CLAIMS = "graphitron_binding_claim_entry_defect_member_rule";

    /** occurrence-builds' member rule, the members a polymorphic {@code @nodeId}'s slot cannot take: a file of the stage. */
    public static final String BUILDS = "graphitron_occurrence_build_entry_defect_member_rule";

    /** table-types' member rule, the {@code @discriminate}'s members: a file of the stage. */
    public static final String GRAPHITRON = "graphitron_entry_defect_member_rule";

    /**
     * Stages the members {@code rule}, a file of {@code stage}, names for the graph's per-member
     * defects, and prunes that stage's rows the reading no longer states.
     */
    public static void derive(DSLContext dsl, String graph, String rule, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_MEMBER;
        var key = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
            t.MEMBER_TYPE_NAME);
        RuleText.stage(dsl, t, key, key, t.STAGE.eq(stage), "graphitron", stage, rule, graph, stage);
    }
}

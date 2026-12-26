package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;

/**
 * The key columns an unresolved projection could have meant, written in
 * {@code graphitron_entry_defect_key_column} from the rule file {@code graphitron_entry_defect_key_column_rule}
 * in the raising stage's folder. {@link OccurrenceBindings} runs this before {@link EntryDefects#derive},
 * and the defect rule of {@link EntryDefects#BINDINGS} raises the defect at the string from the key
 * columns stored here, so the two cannot disagree. This stages its rows the way the defects are staged,
 * the stage being the slice it prunes.
 */
public final class EntryDefectKeyColumns {

    private EntryDefectKeyColumns() {}

    /**
     * Stages the key columns each of the graph's unresolved projections could have meant, with
     * {@code stage}, the stage that runs this, bound as {@code ?2}, and prunes that stage's rows the
     * reading no longer states.
     */
    public static void derive(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
        var key = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
            t.LANDING_COORDINATE, t.NODE_TYPE_NAME, t.POSITION);
        var columns = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
            t.LANDING_COORDINATE, t.NODE_TYPE_NAME, t.BOUND, t.POSITION);
        RuleText.stage(dsl, t, key, columns, t.STAGE.eq(stage), "graphitron", stage,
            "graphitron_entry_defect_key_column_rule", graph, stage);
    }
}

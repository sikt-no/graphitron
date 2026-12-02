package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;

/**
 * The key columns an unresolved projection could have meant, written under its defect in
 * {@code graphitron_entry_defect_key_column} from the rule file {@code graphitron_entry_defect_key_column_rule}
 * in the raising stage's folder. The defect itself is a row of {@link EntryDefects#BINDINGS}, which
 * {@link EntryDefects} stages just before this runs in {@link OccurrenceBindings}; this reads the
 * defects whole and stages its own rows the same way, the stage being the slice it prunes.
 */
public final class EntryDefectKeyColumns {

    private EntryDefectKeyColumns() {}

    /**
     * Stages the key columns under each of the graph's unresolved projections {@code stage} raised,
     * the stage that runs this, bound as {@code ?2}.
     */
    public static void derive(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
        var key = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
            t.LANDING_COORDINATE, t.BOUND, t.POSITION);
        RuleText.stage(dsl, t, key, key, t.STAGE.eq(stage), "graphitron", stage,
            "graphitron_entry_defect_key_column_rule", graph, stage);
    }
}

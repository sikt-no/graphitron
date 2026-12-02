package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_COLUMN;

/**
 * The columns a defect names, written under it in {@code graphitron_entry_defect_column} from the rule
 * file {@code graphitron_occurrence_build_entry_defect_column_rule} in the raising stage's folder: the
 * columns a validating service's record reads through no getter, its {@code VALIDATION_COLUMN_UNCHECKED}
 * a row of {@link EntryDefects#PARAMETER_BUILDS}. {@link EntryDefects} stages the defects just before
 * this runs in their stage; this reads them whole and stages its own rows the same way, the stage
 * being the slice it prunes.
 */
public final class EntryDefectColumns {

    private EntryDefectColumns() {}

    /**
     * Stages the unchecked columns under each of the graph's {@code VALIDATION_COLUMN_UNCHECKED}
     * defects {@code stage} raised, the stage that runs this, bound as {@code ?2}.
     */
    public static void derive(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_COLUMN;
        var key = List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
            t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME);
        RuleText.stage(dsl, t, key, key, t.STAGE.eq(stage), "graphitron", stage,
            "graphitron_occurrence_build_entry_defect_column_rule", graph, stage);
    }
}

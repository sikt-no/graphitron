package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_COLUMN;

/**
 * The columns a defect names, written under it in {@code graphitron_entry_defect_column} from the rule
 * file {@code graphitron_occurrence_build_entry_defect_column_rule} in the raising stage's folder: the
 * columns a validating service's record reads through no getter, its {@code VALIDATION_COLUMN_UNCHECKED}
 * a row of {@link EntryDefects#PARAMETER_BUILDS}. {@link EntryDefects} writes the defects just before
 * this runs in their stage; this reads the rows that reading marked and marks its own with the same
 * instant, and {@link EntryDefects#sweep} takes what the reading did not mark.
 */
public final class EntryDefectColumns {

    private EntryDefectColumns() {}

    /**
     * Writes the unchecked columns under each of the graph's {@code VALIDATION_COLUMN_UNCHECKED}
     * defects the reading marked in {@code stage}, the stage that raised them and runs this, bound as
     * {@code ?3}.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_COLUMN;
        RuleText.write(dsl, t,
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME, t.TOUCHED_AT),
            "graphitron", stage, "graphitron_occurrence_build_entry_defect_column_rule", graph, readAt, stage);
    }
}

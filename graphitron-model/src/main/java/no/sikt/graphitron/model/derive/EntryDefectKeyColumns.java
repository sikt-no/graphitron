package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;

/**
 * The key columns an unresolved projection could have meant, written under its defect in
 * {@code graphitron_entry_defect_key_column} from the rule file {@code graphitron_entry_defect_key_column_rule}
 * in the raising stage's folder. The defect itself is a row of {@link EntryDefects#BINDINGS}, which
 * {@link EntryDefects} writes just before this runs in {@link OccurrenceBindings}; this reads the rows
 * that reading marked and marks its own with the same instant, and {@link EntryDefects#sweep} takes
 * what the reading did not mark.
 */
public final class EntryDefectKeyColumns {

    private EntryDefectKeyColumns() {}

    /**
     * Writes the key columns under each of the graph's unresolved projections the reading marked in
     * {@code stage}, the stage that raised them and runs this, bound as {@code ?3}.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_KEY_COLUMN;
        RuleText.write(dsl, t,
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.LANDING_COORDINATE, t.BOUND, t.POSITION),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.LANDING_COORDINATE, t.BOUND, t.POSITION, t.TOUCHED_AT),
            "graphitron", stage, "graphitron_entry_defect_key_column_rule", graph, readAt, stage);
    }
}

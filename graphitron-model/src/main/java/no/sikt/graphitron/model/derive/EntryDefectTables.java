package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_TABLE;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

/**
 * The tables a defect names, written under it in {@code graphitron_entry_defect_table} from the rule
 * beside the stage raising it: an ambiguous {@code @table}'s candidates, its defect a row of
 * {@link EntryDefects#SPELLED_TABLES}, from a view, and the table a filter's name was looked for in,
 * its {@code COLUMN_UNRESOLVED} a row of {@link EntryDefects#FILTER_COLUMNS}, from a rule file of that
 * stage. {@link EntryDefects} writes the defects just before this runs in their stage; this reads the
 * rows that reading marked and marks its own with the same instant, and {@link EntryDefects#sweep}
 * takes what the reading did not mark.
 */
public final class EntryDefectTables {

    private EntryDefectTables() {}

    /**
     * Writes the candidate tables under each of the graph's ambiguous-table defects the reading marked
     * in {@code stage}, the stage that raised them and runs this.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime readAt, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_TABLE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE,
                t.STAGE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.TOUCHED_AT),
            "graphitron", "spelled-tables", "graphitron_entry_defect_table_rule", graph, readAt, stage);
    }

    /**
     * Writes the table each of the graph's {@code COLUMN_UNRESOLVED} filter defects the reading marked
     * in {@code stage} was looked for in, so the diagnostic view can offer that table's columns: the
     * rule file {@code graphitron_occurrence_tenant_entry_defect_table_rule} in that stage's folder,
     * {@code stage} bound as {@code ?3}.
     */
    public static void deriveFilterColumns(DSLContext dsl, String graph, LocalDateTime readAt, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_TABLE;
        RuleText.write(dsl, t,
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.CODE, t.STAGE,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.TOUCHED_AT),
            "graphitron", stage, "graphitron_occurrence_tenant_entry_defect_table_rule", graph, readAt, stage);
    }
}

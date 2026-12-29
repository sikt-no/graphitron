package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTRY_DEFECT_TABLE;

/**
 * The tables a defect names, written under it in {@code graphitron_entry_defect_table} from the rule
 * beside the stage raising it: an ambiguous {@code @table}'s candidates, its defect a row of
 * {@link EntryDefects#SPELLED_TABLES}, and the table a filter's name was looked for in, its
 * {@code COLUMN_UNRESOLVED} a row of {@link EntryDefects#FILTER_COLUMNS}, and the one a
 * {@code @pivot}'s column was, a row of {@link EntryDefects#PIVOT_COLUMNS}, each from a rule file of
 * that stage. {@link EntryDefects} stages the defects just before this runs in their stage; this reads
 * them whole and stages its own rows the same way, the stage being the slice it prunes.
 */
public final class EntryDefectTables {

    private EntryDefectTables() {}

    private static final List<Field<?>> KEY = List.of(GRAPHITRON_ENTRY_DEFECT_TABLE.GRAPH_NAME,
        GRAPHITRON_ENTRY_DEFECT_TABLE.SOURCE_NAME, GRAPHITRON_ENTRY_DEFECT_TABLE.SOURCE_LINE,
        GRAPHITRON_ENTRY_DEFECT_TABLE.SOURCE_COLUMN, GRAPHITRON_ENTRY_DEFECT_TABLE.CODE,
        GRAPHITRON_ENTRY_DEFECT_TABLE.STAGE, GRAPHITRON_ENTRY_DEFECT_TABLE.TABLE_SOURCE_NAME,
        GRAPHITRON_ENTRY_DEFECT_TABLE.TABLE_SCHEMA, GRAPHITRON_ENTRY_DEFECT_TABLE.TABLE_NAME);

    /**
     * Stages the candidate tables under each of the graph's ambiguous-table defects {@code stage}
     * raised, the stage that runs this.
     */
    public static void derive(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_TABLE;
        RuleText.stage(dsl, t, KEY, KEY, t.STAGE.eq(stage), "graphitron", "spelled-tables",
            "graphitron_entry_defect_table_rule", graph, stage);
    }

    /**
     * Stages the table each of the graph's {@code COLUMN_UNRESOLVED} filter defects {@code stage}
     * raised was looked for in, so the diagnostic view can offer that table's columns: the rule file
     * {@code graphitron_occurrence_tenant_entry_defect_table_rule} in that stage's folder,
     * {@code stage} bound as {@code ?2}.
     */
    public static void deriveFilterColumns(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_TABLE;
        RuleText.stage(dsl, t, KEY, KEY, t.STAGE.eq(stage), "graphitron", stage,
            "graphitron_occurrence_tenant_entry_defect_table_rule", graph, stage);
    }

    /**
     * Stages the table each of the graph's {@code COLUMN_UNRESOLVED} pivot defects {@code stage} raised
     * was looked for in, the stage that runs this.
     */
    public static void derivePivotColumns(DSLContext dsl, String graph, String stage) {
        var t = GRAPHITRON_ENTRY_DEFECT_TABLE;
        RuleText.stage(dsl, t, KEY, KEY, t.STAGE.eq(stage), "graphitron", stage,
            "graphitron_occurrence_pivot_column_entry_defect_table_rule", graph, stage);
    }
}

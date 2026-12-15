package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_SLOT_FILL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_slot_fill_column} and the {@code COLUMN} rows of
 * {@code graphitron_occurrence_slot_fill} it hangs under: the column of the parent's row filling each
 * slot a field of a nesting type reads, from the stage's rule file, staged; and the {@code COLUMN} rows
 * of {@code graphitron_field_slot_fill_type}, the Java types those columns fill each slot with.
 *
 * <p>A step of {@link OccurrenceBindings}, after the column and foreign node id bindings it reads.
 */
public final class OccurrenceSlotFills {

    private OccurrenceSlotFills() {}

    private static final String COLUMN = "COLUMN";

    /**
     * States the column fills from the rule file {@code graphitron_occurrence_slot_fill_column_rule}
     * and the fills they detail, and prunes what the reading no longer finds.
     */
    public static void write(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
        var f = GRAPHITRON_OCCURRENCE_SLOT_FILL;
        List<Field<?>> columnKey = List.of(c.GRAPH_NAME, c.COORDINATE, c.POSITION);
        List<Field<?>> columns = List.of(c.GRAPH_NAME, c.COORDINATE, c.POSITION, c.KIND, c.TABLE_SOURCE_NAME,
            c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME);
        List<Field<?>> fillKey = List.of(f.GRAPH_NAME, f.COORDINATE, f.POSITION);
        List<Field<?>> fillColumns = List.of(f.GRAPH_NAME, f.COORDINATE, f.POSITION, f.KIND);
        RuleText.fill(dsl, c, columnKey, columns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_slot_fill_column_rule", graph);
        RuleText.fill(dsl, f, fillKey, fillColumns, dsl
            .selectDistinct(at(f.GRAPH_NAME), at(f.COORDINATE), at(f.POSITION), at(f.KIND))
            .from(RuleText.staged(c).as("s")));
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, f, fillKey, f.KIND.eq(COLUMN), graph);
        RuleText.merge(dsl, f, fillKey, fillKey, fillColumns, graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columns, graph);
        // The Java types each nesting field fills a slot with, after the column fills they type.
        var t = GRAPHITRON_FIELD_SLOT_FILL_TYPE;
        List<Field<?>> typeKey = List.of(t.GRAPH_NAME, t.COORDINATE, t.ELEMENT_COORDINATE, t.POSITION, t.VALUE_TYPE,
            t.KIND);
        RuleText.stage(dsl, t, typeKey, typeKey, t.KIND.eq(COLUMN), "graphitron", "occurrence-bindings",
            "graphitron_field_slot_fill_column_type_rule", graph);
    }

    /** {@code column} of the staged subtype, which names the fill's columns as the fill does. */
    private static <T> Field<T> at(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}

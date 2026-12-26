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
 * Writes what fills each slot a field of a nesting type reads, under each nesting occurrence:
 * {@code graphitron_occurrence_slot_fill} and its column subtype. A column fill,
 * {@code graphitron_occurrence_slot_fill_column}, is the column of the parent's row the field's
 * binding resolved, from the stage's rule file. A value fill is the accessor landing,
 * {@code graphitron_argmapping_landing_accessor}, of the {@code @construct} pair filling the slot
 * under a service's object, which {@link ArgMappingLandings#constructs} states earlier in the stage;
 * it adds nothing to the landing, so it is a supertype row of kind {@code VALUE} and no subtype,
 * staged from {@code graphitron_occurrence_slot_fill_value_rule}. The
 * levels are pruned leaf to root and merged root to leaf. Then the {@code COLUMN} and {@code VALUE}
 * rows of {@code graphitron_field_slot_fill_type}, the Java types those fills fill each slot with.
 *
 * <p>A step of {@link OccurrenceBindings}, after the nesting occurrences and the column and foreign
 * node id bindings it reads.
 */
public final class OccurrenceSlotFills {

    private OccurrenceSlotFills() {}

    private static final String COLUMN = "COLUMN";
    private static final String VALUE = "VALUE";

    /** The value fills' stage, which no relation backs: a value fill adds nothing to the fill's row. */
    private static final org.jooq.Table<?> VALUES = RuleText.source(GRAPHITRON_OCCURRENCE_SLOT_FILL, "value");

    /**
     * States the column fills from the rule files {@code graphitron_occurrence_slot_fill_column_rule} and
     * {@code graphitron_occurrence_slot_fill_constructed_id_rule},
     * the value fills from the accessor landings under the construct occurrences, and the fills they
     * detail, and prunes what the reading no longer finds.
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
            List.of("graphitron_occurrence_slot_fill_column_rule", "graphitron_occurrence_slot_fill_constructed_id_rule"),
            List.of(new Object[] {graph}, new Object[] {graph}));

        // A field under a construct occurrence whose parent is a service's object reads each slot off
        // the accessor landing of the pair filling it: a source of the fill with no subtype, staged on
        // its own and read beside the column fills.
        RuleText.fill(dsl, VALUES, fillKey, fillColumns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_slot_fill_value_rule", graph);
        RuleText.fill(dsl, f, fillKey, fillColumns, dsl
            .selectDistinct(at("c", f.GRAPH_NAME), at("c", f.COORDINATE), at("c", f.POSITION), at("c", f.KIND))
            .from(RuleText.staged(c).as("c"))
            .unionAll(dsl.select(at("v", f.GRAPH_NAME), at("v", f.COORDINATE), at("v", f.POSITION), at("v", f.KIND))
                .from(RuleText.staged(VALUES).as("v"))));

        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, f, fillKey, noCondition(), graph);
        RuleText.merge(dsl, f, fillKey, fillKey, fillColumns, graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columns, graph);
        // The Java types each nesting field fills a slot with, after the fills they type.
        var t = GRAPHITRON_FIELD_SLOT_FILL_TYPE;
        List<Field<?>> typeKey = List.of(t.GRAPH_NAME, t.COORDINATE, t.ELEMENT_COORDINATE, t.POSITION, t.VALUE_TYPE,
            t.KIND);
        RuleText.stage(dsl, t, typeKey, typeKey, t.KIND.eq(COLUMN), "graphitron", "occurrence-bindings",
            "graphitron_field_slot_fill_column_type_rule", graph);
        RuleText.stage(dsl, t, typeKey, typeKey, t.KIND.eq(VALUE), "graphitron", "occurrence-bindings",
            "graphitron_field_slot_fill_value_type_rule", graph);
    }

    /** {@code column} of the staged level aliased {@code alias}, which names the fill's columns as the fill does. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }
}

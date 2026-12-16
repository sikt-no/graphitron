package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import java.util.List;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_SLOT_FILL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;

/**
 * Writes what fills each slot a field of a nesting type reads, under each nesting occurrence:
 * {@code graphitron_occurrence_slot_fill} and its column subtype. A column fill,
 * {@code graphitron_occurrence_slot_fill_column}, is the column of the parent's row the field's
 * binding resolved, from the stage's rule file. A value fill is the accessor landing,
 * {@code graphitron_argmapping_landing_accessor}, of the {@code @construct} pair filling the slot
 * under a service's object, which {@link ArgMappingLandings#constructs} states earlier in the stage;
 * it adds nothing to the landing, so it is a supertype row of kind {@code VALUE} and no subtype. The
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

    /**
     * States the column fills from the rule file {@code graphitron_occurrence_slot_fill_column_rule},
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
            "graphitron_occurrence_slot_fill_column_rule", graph);

        // A field under a construct occurrence whose parent is a service's object reads each slot off
        // the accessor landing of the pair filling it.
        var n = GRAPHITRON_OCCURRENCE_NESTING.as("n");
        var no = GRAPHITRON_OCCURRENCE.as("no");
        var m = GRAPHITRON_OCCURRENCE.as("m");
        var cs = GRAPHITRON_CONSTRUCT_SLOT.as("cs");
        var la = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR.as("la");
        var values = select(m.GRAPH_NAME, m.COORDINATE, cs.POSITION, inline(VALUE))
            .from(n)
            .join(no).on(no.GRAPH_NAME.eq(n.GRAPH_NAME), no.COORDINATE.eq(n.COORDINATE))
            .join(m).on(m.GRAPH_NAME.eq(n.GRAPH_NAME), m.PARENT_COORDINATE.eq(n.COORDINATE))
            .join(cs).on(cs.GRAPH_NAME.eq(m.GRAPH_NAME), cs.COORDINATE.eq(no.ELEMENT_COORDINATE),
                cs.ELEMENT_COORDINATE.eq(m.ELEMENT_COORDINATE))
            .join(la).on(la.GRAPH_NAME.eq(cs.GRAPH_NAME), la.COORDINATE.eq(cs.COORDINATE),
                la.DIRECTIVE_NAME.eq(cs.DIRECTIVE_NAME), la.ORDINAL.eq(cs.ORDINAL), la.OWNER.eq(cs.OWNER),
                la.TARGET_KIND.eq(cs.TARGET_KIND), la.TARGET_NAME.eq(cs.TARGET_NAME),
                la.CALL_COORDINATE.eq(n.COORDINATE))
            .where(n.GRAPH_NAME.eq(graph), m.KIND.eq("FIELD"));
        RuleText.fill(dsl, f, fillKey, fillColumns, dsl
            .selectDistinct(at("c", f.GRAPH_NAME), at("c", f.COORDINATE), at("c", f.POSITION), at("c", f.KIND))
            .from(RuleText.staged(c).as("c"))
            .unionAll(values));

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

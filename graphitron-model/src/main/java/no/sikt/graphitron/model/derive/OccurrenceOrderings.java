package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INDEX;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INPUT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_HOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SORT_ENUM;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-orderings} stage: the orders each table-bound list or connection can be read
 * in and the keys each sorts by, with the {@code @orderBy} input types' shapes they read, each from
 * its rule file of the stage's folder over the whole graph; last, the defects of an ordering these
 * cannot state, from the stage's own rules.
 *
 * <p>After {@link OccurrenceLookupKeys}, reading only what {@link OccurrenceBindings} and the stages
 * before it wrote: the table a list's binding reads and the catalog. Each relation is written after the one its rule reads, the argument shapes before the
 * orders their choices are, the orders, each stated once, before the
 * occurrences' orders that reference them, an order before its keys, a key before its column, the
 * keys identifying a looked-up child's rows after them, and an order's completion after the written
 * columns it reads. A
 * sort key's path is written a hop at a time after the keys, the table a whole path lands on after
 * its hops, and the column it lands on with the columns the other keys read, after that.
 */
public final class OccurrenceOrderings {

    private OccurrenceOrderings() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-orderings";

    /** Writes the stage's relations and its defects, marked with this reading. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        replace(dsl, GRAPHITRON_SORT_ENUM, "graphitron_sort_enum_rule", graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER_INPUT, "graphitron_order_input_rule", graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER, "graphitron_order_rule", graph, touchedAt);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDER, "graphitron_occurrence_order_rule", graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER_INDEX, "graphitron_order_index_rule", graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY, "graphitron_order_sort_key_rule", graph, touchedAt);
        hops(dsl, graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY_LANDING, "graphitron_order_sort_key_landing_rule", graph,
            touchedAt);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY_COLUMN, "graphitron_order_sort_key_column_rule", graph,
            touchedAt);
        replace(dsl, GRAPHITRON_OCCURRENCE_IDENTIFYING_KEY_COLUMN, "graphitron_occurrence_identifying_key_column_rule",
            graph, touchedAt);
        replace(dsl, GRAPHITRON_ORDER_COMPLETION, "graphitron_order_completion_rule", graph, touchedAt);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.ORDERINGS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.READ_ORDERS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.SORT_KEY_PATHS);
    }

    /**
     * The sort keys' hops, a hop at a time: the rule reads the hop before from the table it feeds, so
     * each pass settles the hops whose predecessor the pass before settled, the hop binding {@code ?3}:
     * a hop the rule no longer states goes, one it newly states is added, and one it states again is
     * left as it is. The first hop the rule states none of ends the path, and every later hop goes.
     */
    private static void hops(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var h = GRAPHITRON_ORDER_SORT_KEY_HOP;
        var stated = List.<Field<?>>of(h.GRAPH_NAME, h.ORDER_KIND, h.CHOICE, h.READ_SOURCE_NAME, h.READ_SCHEMA,
            h.READ_TABLE, h.POSITION, h.HOP, h.CONSTRAINT_SOURCE_NAME, h.CONSTRAINT_SCHEMA, h.CONSTRAINT_TABLE,
            h.CONSTRAINT_NAME, h.DIRECTION, h.FROM_SOURCE_NAME, h.FROM_SCHEMA, h.FROM_TABLE, h.TO_SOURCE_NAME,
            h.TO_SCHEMA, h.TO_TABLE, h.TO_ONE);
        var columns = new ArrayList<Field<?>>(stated);
        columns.add(h.TOUCHED_AT);
        String rule = "graphitron_order_sort_key_hop_rule";
        for (int hop = 0; ; hop++) {
            RuleText.sweep(dsl, h, stated, h.HOP.eq(hop), "graphitron", STAGE, rule, graph, touchedAt, hop);
            RuleText.add(dsl, h, h.getPrimaryKey().getFields(), columns, "graphitron", STAGE, rule, graph, touchedAt,
                hop);
            if (!dsl.fetchExists(h, h.GRAPH_NAME.eq(graph), h.HOP.eq(hop))) {
                dsl.deleteFrom(h).where(h.GRAPH_NAME.eq(graph), h.HOP.gt(hop)).execute();
                return;
            }
        }
    }

    /**
     * Makes {@code target}'s rows of {@code graph} be those of {@code rule}, a file of this stage's
     * folder whose select list names the target's columns in its order, the mark last. A row the rule
     * no longer states, every column compared and a null matching a null, goes first, its subtypes with
     * it by cascade, so a key whose kind changed is not held back by a subtype naming the old one; the
     * rest are merged on the primary key and marked with this reading.
     */
    private static void replace(DSLContext dsl, Table<?> target, String rule, String graph,
                                LocalDateTime touchedAt) {
        Field<LocalDateTime> touched = target.field("TOUCHED_AT", LocalDateTime.class);
        var columns = new ArrayList<Field<?>>();
        for (Field<?> column : target.fields()) {
            if (!column.getName().equals(touched.getName())) {
                columns.add(column);
            }
        }
        RuleText.sweep(dsl, target, columns, noCondition(), "graphitron", STAGE, rule, graph, touchedAt);
        columns.add(touched);
        RuleText.write(dsl, target, target.getPrimaryKey().getFields(), columns, "graphitron", STAGE, rule, graph,
            touchedAt);
        dsl.deleteFrom(target)
            .where(target.field("GRAPH_NAME", String.class).eq(graph), touched.ne(touchedAt))
            .execute();
    }
}

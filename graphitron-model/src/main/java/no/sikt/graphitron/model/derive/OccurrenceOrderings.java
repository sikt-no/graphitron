package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_ORDER_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_INDEX;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_MATCHED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_LANDING;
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
 * in and the keys each sorts by, with the {@code @orderBy} input types' shapes they read, each staged
 * from its rule file of the stage's folder over the whole graph; last, the defects of an ordering these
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
 *
 * <p>Beside those, each list's choice set and its default, and what each choice resolves to on each
 * table the list binds, in the same order: the choices and the enum value each names before the
 * ordering naming its default among them, then per bound table the index, the keys, their hops, each
 * pass of hops followed by the key or primary key each rides and the column pairs it joins on, the
 * landings and columns, and the completion.
 *
 * <p>Last, the keys a plural routine write keeps its input's order by, read off the routine's own
 * result: that order is no list's choice, so it hangs under the write's input order.
 */
public final class OccurrenceOrderings {

    private OccurrenceOrderings() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-orderings";

    /** Stages the stage's relations, then its defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        replace(dsl, GRAPHITRON_SORT_ENUM, "graphitron_sort_enum_rule", graph);
        replace(dsl, GRAPHITRON_ORDER_INPUT, "graphitron_order_input_rule", graph);
        replace(dsl, GRAPHITRON_ORDER, "graphitron_order_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDER, "graphitron_occurrence_order_rule", graph);
        replace(dsl, GRAPHITRON_ORDER_INDEX, "graphitron_order_index_rule", graph);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY, "graphitron_order_sort_key_rule", graph);
        hops(dsl, GRAPHITRON_ORDER_SORT_KEY_HOP, GRAPHITRON_ORDER_SORT_KEY_HOP.HOP, "graphitron_order_sort_key_hop_rule",
            graph);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY_LANDING, "graphitron_order_sort_key_landing_rule", graph);
        replace(dsl, GRAPHITRON_ORDER_SORT_KEY_COLUMN, "graphitron_order_sort_key_column_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_IDENTIFYING_KEY_COLUMN, "graphitron_occurrence_identifying_key_column_rule",
            graph);
        replace(dsl, GRAPHITRON_ORDER_COMPLETION, "graphitron_order_completion_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_CHOICE, "graphitron_occurrence_ordering_choice_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_CHOICE_VALUE, "graphitron_occurrence_ordering_choice_value_rule",
            graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING,"graphitron_occurrence_ordering_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_INDEX, "graphitron_occurrence_ordering_index_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_KEY, "graphitron_occurrence_ordering_key_rule", graph);
        hops(dsl, GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP, GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP.HOP,
            "graphitron_occurrence_ordering_key_hop_rule", graph,
            new Level(GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_KEY, GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_KEY.HOP,
                "graphitron_occurrence_ordering_key_hop_key_rule"),
            new Level(GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_MATCHED, GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_MATCHED.HOP,
                "graphitron_occurrence_ordering_key_hop_matched_rule"),
            new Level(GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_PAIR, GRAPHITRON_OCCURRENCE_ORDERING_KEY_HOP_PAIR.HOP,
                "graphitron_occurrence_ordering_key_hop_pair_rule"));
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_KEY_LANDING, "graphitron_occurrence_ordering_key_landing_rule",
            graph);
        // A column's bound is generated from its kind, so no writer names it.
        var keyColumn = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        replace(dsl, keyColumn, Stream.of(keyColumn.fields()).filter(f -> f != keyColumn.COLUMN_BOUND).toList(),
            "graphitron_occurrence_ordering_key_column_rule", graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION, "graphitron_occurrence_ordering_completion_rule",
            graph);
        replace(dsl, GRAPHITRON_OCCURRENCE_INPUT_ORDER_KEY, "graphitron_occurrence_input_order_key_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.ORDERINGS, EntryDefects.ORDER_DEFAULTS, EntryDefects.READ_ORDERS,
            EntryDefects.SORT_KEY_PATHS, EntryDefects.WRITE_ORDERS);
    }

    /** A relation hanging under a hop, staged a hop at a time after it from {@code rule}. */
    private record Level(Table<?> table, Field<Integer> hop, String rule) {}

    /**
     * A key's hops into {@code h}, a hop at a time: the rule reads the hop before from the table it
     * feeds, so each pass settles the hops whose predecessor the pass before settled, the hop binding
     * {@code ?2} and being the prune's slice: a hop the rule no longer states as it stands goes, and one
     * it states is inserted where it is not there already. Each of {@code under}, in order, is then
     * settled for the same hop from the rows before it. The first hop the rule states none of ends
     * the path, and every later hop goes with it, what hangs under them by cascade.
     */
    private static void hops(DSLContext dsl, Table<?> h, Field<Integer> hopField, String rule, String graph,
                             Level... under) {
        for (int hop = 0; ; hop++) {
            int staged = hop(dsl, h, hopField, rule, graph, hop, true);
            if (staged == 0) {
                return;
            }
            for (var level : under) {
                hop(dsl, level.table(), level.hop(), level.rule(), graph, hop, false);
            }
        }
    }

    /**
     * {@code t}'s rows at {@code hop} made those {@code rule} states for it; where {@code drives} and
     * the rule states none, every later hop's rows go too.
     *
     * @return the rows staged
     */
    private static int hop(DSLContext dsl, Table<?> t, Field<Integer> hopField, String rule, String graph, int hop,
                           boolean drives) {
        var key = t.getPrimaryKey().getFields();
        var columns = List.of(t.fields());
        int staged = RuleText.fill(dsl, t, key, columns, "graphitron", STAGE, rule, graph, hop);
        RuleText.prune(dsl, t, columns, drives && staged == 0 ? hopField.ge(hop) : hopField.eq(hop), graph);
        if (staged > 0) {
            RuleText.merge(dsl, t, key, columns, columns, graph);
        }
        return staged;
    }

    /**
     * Makes {@code target}'s rows of {@code graph} be those of {@code rule}, a file of this stage's
     * folder whose select list names the target's columns in its order, staged. A row the rule no
     * longer states, every column compared and a null matching a null, is pruned, its subtypes with it
     * by cascade, so a key whose kind changed is not held back by a subtype naming the old one, and the
     * merge inserts it anew; a row stated again as it stands is not written.
     */
    private static void replace(DSLContext dsl, Table<?> target, String rule, String graph) {
        replace(dsl, target, List.of(target.fields()), rule, graph);
    }

    /**
     * As {@link #replace(DSLContext, Table, String, String)}, writing and comparing {@code columns}
     * alone, the target's columns less those the store generates.
     */
    private static void replace(DSLContext dsl, Table<?> target, List<? extends Field<?>> columns, String rule,
                                String graph) {
        RuleText.fill(dsl, target, target.getPrimaryKey().getFields(), columns, "graphitron", STAGE, rule, graph);
        RuleText.prune(dsl, target, columns, noCondition(), graph);
        RuleText.merge(dsl, target, target.getPrimaryKey().getFields(), columns, columns, graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectJoinStep;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_ENTRY_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_LOOKUP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_STEP;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;

/**
 * The writer of {@code graphitron_argmapping_entry_call}, {@code graphitron_argmapping_step} and
 * {@code graphitron_argmapping_landing} with its subtypes: each written argMapping entry under each
 * occurrence of its call, each step its argument path takes there, and where each path lands, for one
 * graph.
 *
 * <p>The landing is a supertype, one subtype per thing a path lands on, and two stages write it, each
 * its own kinds. {@link #derive} is a step of the graphitron assembly, right after the occurrences it
 * walks. The entries under their calls are staged first, from {@code graphitron_argmapping_entry_call_rule},
 * a {@code @construct}'s among them: the step heads start from them, and so do the refusals of a path
 * that lands nowhere. The steps are staged a count at a time, the heads from
 * {@code graphitron_argmapping_step_head_rule} and each later count from
 * {@code graphitron_argmapping_step_next_rule} over the steps one count down, each count pruned and
 * merged before the next reads it, so every statement is over one graph's rows; a path ends because
 * each step consumes a name. The landing on an occurrence is then the deepest step, staged from
 * {@code graphitron_argmapping_landing_occurrence_rule} once the steps are whole, so a step an older
 * reading took cannot pass for the deepest, with its supertype rows.
 *
 * <p>{@link #constructs} is a step of {@link OccurrenceBindings}, its first: a {@code @construct}'s
 * right-hand side is looked up in the parent of its field's occurrence, a table row or a service's
 * object, which the depths decide after this stage's first step has run. A column of the row lands
 * from the stage's {@code graphitron_argmapping_landing_column_rule}; a chain of members on the object
 * is stepped one name a position, each name looked up on {@code code_read_slot_name} and stored with
 * how many members answer it, the call at that position the one member answering where exactly one
 * does, each with a rule of its own. The levels are filled, pruned leaf to
 * root and merged root to leaf.
 */
public final class ArgMappingLandings {

    private ArgMappingLandings() {}

    private static final String OCCURRENCE = "OCCURRENCE";
    private static final String COLUMN = "COLUMN";
    private static final String ACCESSOR = "ACCESSOR";

    /** The landing's key, which every subtype carries and the accessor steps extend. */
    private static final List<Field<?>> KEY = List.of(GRAPHITRON_ARGMAPPING_LANDING.GRAPH_NAME,
        GRAPHITRON_ARGMAPPING_LANDING.COORDINATE, GRAPHITRON_ARGMAPPING_LANDING.DIRECTIVE_NAME,
        GRAPHITRON_ARGMAPPING_LANDING.ORDINAL, GRAPHITRON_ARGMAPPING_LANDING.OWNER,
        GRAPHITRON_ARGMAPPING_LANDING.TARGET_KIND, GRAPHITRON_ARGMAPPING_LANDING.TARGET_NAME,
        GRAPHITRON_ARGMAPPING_LANDING.CALL_COORDINATE);

    /** The supertype's columns: the key and the kind. */
    private static final List<Field<?>> LANDING_COLUMNS = concat(KEY, GRAPHITRON_ARGMAPPING_LANDING.KIND);

    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var e = GRAPHITRON_ARGMAPPING_ENTRY_CALL;
        RuleText.stage(dsl, e, e.getPrimaryKey().getFields(),
            List.of(e.GRAPH_NAME, e.COORDINATE, e.DIRECTIVE_NAME, e.ORDINAL, e.OWNER, e.TARGET_KIND,
                e.TARGET_NAME, e.CALL_COORDINATE),
            noCondition(), "graphitron", "argmapping-landings", "graphitron_argmapping_entry_call_rule", graph);
        steps(dsl, graph);
        var o = GRAPHITRON_ARGMAPPING_LANDING_OCCURRENCE;
        var l = GRAPHITRON_ARGMAPPING_LANDING;
        List<Field<?>> occurrenceKey = keyOf(o);
        List<Field<?>> occurrenceColumns = List.of(o.GRAPH_NAME, o.COORDINATE, o.DIRECTIVE_NAME, o.ORDINAL, o.OWNER,
            o.TARGET_KIND, o.TARGET_NAME, o.CALL_COORDINATE, o.KIND, o.LANDING_COORDINATE, o.TRAILING_NAME,
            o.REPEATS_OWN_NAME, o.DESCENDS, o.RECEIVES, o.COMPONENT_KIND);
        RuleText.fill(dsl, o, occurrenceKey, occurrenceColumns, "graphitron", "argmapping-landings",
            "graphitron_argmapping_landing_occurrence_rule", graph);
        RuleText.fill(dsl, l, KEY, LANDING_COLUMNS, supertypeOf(o));
        RuleText.prune(dsl, o, occurrenceKey, noCondition(), graph);
        RuleText.prune(dsl, l, KEY, l.KIND.eq(OCCURRENCE), graph);
        RuleText.merge(dsl, l, KEY, KEY, LANDING_COLUMNS, graph);
        RuleText.merge(dsl, o, occurrenceKey, occurrenceKey, occurrenceColumns, graph);
    }

    /**
     * States where each {@code @construct} mapping entry lands in the parent of each occurrence of its
     * field, a column of the row or a chain of members on the object, with the supertype rows, and
     * prunes the landings of those kinds the reading no longer finds. The column landings come from
     * {@code graphitron_argmapping_landing_column_rule}. The chain is stepped a position at a time: the
     * head's lookup from {@code graphitron_argmapping_landing_accessor_lookup_head_rule}, each later one
     * from {@code graphitron_argmapping_landing_accessor_lookup_next_rule} over the calls one position
     * down, and each position's call from {@code graphitron_argmapping_landing_accessor_step_rule} over
     * its lookups, each pruned and merged before the next reads it; the accessor landing is then the
     * call at the path's last name, from {@code graphitron_argmapping_landing_accessor_rule}.
     */
    public static void constructs(DSLContext dsl, String graph) {
        var l = GRAPHITRON_ARGMAPPING_LANDING;
        var c = GRAPHITRON_ARGMAPPING_LANDING_COLUMN;
        var a = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
        List<Field<?>> columnKey = keyOf(c);
        List<Field<?>> columns = List.of(c.GRAPH_NAME, c.COORDINATE, c.DIRECTIVE_NAME, c.ORDINAL, c.OWNER,
            c.TARGET_KIND, c.TARGET_NAME, c.CALL_COORDINATE, c.KIND, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
            c.TABLE_NAME, c.COLUMN_NAME, c.MATCHED_BY);
        List<Field<?>> accessorKey = keyOf(a);
        List<Field<?>> accessors = List.of(a.GRAPH_NAME, a.COORDINATE, a.DIRECTIVE_NAME, a.ORDINAL, a.OWNER,
            a.TARGET_KIND, a.TARGET_NAME, a.CALL_COORDINATE, a.KIND, a.START_CLASS, a.DECLARED_TYPE,
            a.TARGET_CLASS_NAME, a.TARGET_CLASS_SOURCE_REF, a.TARGET_CLASS_NAME_REF, a.LAST_POSITION);

        accessorSteps(dsl, graph);
        RuleText.fill(dsl, c, columnKey, columns, "graphitron", "occurrence-bindings",
            "graphitron_argmapping_landing_column_rule", graph);
        RuleText.fill(dsl, a, accessorKey, accessors, "graphitron", "occurrence-bindings",
            "graphitron_argmapping_landing_accessor_rule", graph);
        RuleText.fill(dsl, l, KEY, LANDING_COLUMNS, supertypeOf(c).unionAll(supertypeOf(a)));

        RuleText.prune(dsl, a, accessorKey, noCondition(), graph);
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, l, KEY, l.KIND.in(COLUMN, ACCESSOR), graph);
        RuleText.merge(dsl, l, KEY, KEY, LANDING_COLUMNS, graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columns, graph);
        RuleText.merge(dsl, a, accessorKey, accessorKey, accessors, graph);
    }

    /**
     * Stages, prunes and merges each name a {@code @construct} entry's path looks up on the parent's
     * object and each member it calls, a position at a time: the lookups at a position, then the calls
     * answering them, then the lookups one position on from those calls, until no path looks a name up
     * further. A path stopping short keeps the lookups and calls it made, as an argument path's steps do.
     */
    private static void accessorSteps(DSLContext dsl, String graph) {
        var k = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_LOOKUP;
        List<Field<?>> lookupKey = List.of(k.GRAPH_NAME, k.COORDINATE, k.DIRECTIVE_NAME, k.ORDINAL, k.OWNER,
            k.TARGET_KIND, k.TARGET_NAME, k.CALL_COORDINATE, k.POSITION);
        List<Field<?>> lookups = concat(lookupKey, k.CLASS_SOURCE_NAME, k.CLASS_NAME, k.SLOT_NAME, k.REACH);
        var s = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
        List<Field<?>> key = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER,
            s.TARGET_KIND, s.TARGET_NAME, s.CALL_COORDINATE, s.POSITION);
        List<Field<?>> columns = concat(key, s.SLOT_SOURCE_NAME, s.SLOT_CLASS_NAME, s.SLOT_METHOD_NAME,
            s.SLOT_DESCRIPTOR);
        int looked = RuleText.fill(dsl, k, lookupKey, lookups, "graphitron", "occurrence-bindings",
            "graphitron_argmapping_landing_accessor_lookup_head_rule", graph);
        for (int position = 0; ; position++) {
            RuleText.prune(dsl, k, lookupKey, looked == 0 ? k.POSITION.ge(position) : k.POSITION.eq(position), graph);
            if (looked == 0) {
                // No lookup at this position, so no call either: staged all the same, as the prune
                // keeps what the reading staged and so needs its stage.
                RuleText.fill(dsl, s, key, columns, "graphitron", "occurrence-bindings",
                    "graphitron_argmapping_landing_accessor_step_rule", graph, position);
                RuleText.prune(dsl, s, key, s.POSITION.ge(position), graph);
                return;
            }
            RuleText.merge(dsl, k, lookupKey, lookupKey, lookups, graph);
            int called = RuleText.fill(dsl, s, key, columns, "graphitron", "occurrence-bindings",
                "graphitron_argmapping_landing_accessor_step_rule", graph, position);
            RuleText.prune(dsl, s, key, called == 0 ? s.POSITION.ge(position) : s.POSITION.eq(position), graph);
            if (called == 0) {
                RuleText.prune(dsl, k, lookupKey, k.POSITION.gt(position), graph);
                return;
            }
            RuleText.merge(dsl, s, key, key, columns, graph);
            looked = RuleText.fill(dsl, k, lookupKey, lookups, "graphitron", "occurrence-bindings",
                "graphitron_argmapping_landing_accessor_lookup_next_rule", graph, position);
        }
    }

    /**
     * The heads, then each count from the one before, each count its prune's slice; the count no
     * path reaches is pruned with every count past it, a step not hanging off the one before it.
     */
    private static void steps(DSLContext dsl, String graph) {
        var s = GRAPHITRON_ARGMAPPING_STEP;
        var key = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED);
        var columns = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER, s.TARGET_KIND,
            s.TARGET_NAME, s.CALL_COORDINATE, s.CONSUMED, s.BOUND_TO, s.SEGMENTS, s.REST, s.STEP_COORDINATE,
            s.REPEATS_OWN_NAME);
        int taken = RuleText.fill(dsl, s, key, columns, "graphitron", "argmapping-landings",
            "graphitron_argmapping_step_head_rule", graph);
        // Each count takes the paths one name further, until none has a name left: the rule steps
        // from the merged steps at the count before, ?2.
        for (int count = 1; ; count++) {
            RuleText.prune(dsl, s, key, taken == 0 ? s.CONSUMED.ge(count) : s.CONSUMED.eq(count), graph);
            if (taken == 0) {
                return;
            }
            RuleText.merge(dsl, s, key, key, columns, graph);
            taken = RuleText.fill(dsl, s, key, columns, "graphitron", "argmapping-landings",
                "graphitron_argmapping_step_next_rule", graph, count);
        }
    }

    /** The supertype's rows for the staged rows of {@code subtype}, which carry the key and the kind. */
    private static SelectJoinStep<Record> supertypeOf(org.jooq.Table<?> subtype) {
        return select(LANDING_COLUMNS.stream().map(f -> field(name("s", f.getName()), f.getDataType())).toList())
            .from(RuleText.staged(subtype).as("s"));
    }

    /** {@code table}'s fields named as the landing's key. */
    private static List<Field<?>> keyOf(org.jooq.Table<?> table) {
        return KEY.stream().<Field<?>>map(f -> table.field(f.getName())).toList();
    }

    private static List<Field<?>> concat(List<Field<?>> head, Field<?>... tail) {
        var all = new ArrayList<>(head);
        all.addAll(List.of(tail));
        return List.copyOf(all);
    }
}

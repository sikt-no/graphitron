package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Select;
import org.jooq.SelectJoinStep;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_ENTRY_CALL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.when;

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
 * is resolved one name a step by {@link AccessorChains}, the resolver a field's own accessor path is
 * resolved by. The levels are filled, pruned leaf to root and merged root to leaf.
 */
public final class ArgMappingLandings {

    private ArgMappingLandings() {}

    private static final String OCCURRENCE = "OCCURRENCE";
    private static final String COLUMN = "COLUMN";
    private static final String ACCESSOR = "ACCESSOR";
    private static final String CONSTRUCT = "construct";
    private static final String ROW = "ROW";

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
     * prunes the landings of those kinds the reading no longer finds.
     */
    public static void constructs(DSLContext dsl, String graph) {
        var l = GRAPHITRON_ARGMAPPING_LANDING;
        var c = GRAPHITRON_ARGMAPPING_LANDING_COLUMN;
        var a = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
        var s = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
        List<Field<?>> columnKey = keyOf(c);
        List<Field<?>> columns = List.of(c.GRAPH_NAME, c.COORDINATE, c.DIRECTIVE_NAME, c.ORDINAL, c.OWNER,
            c.TARGET_KIND, c.TARGET_NAME, c.CALL_COORDINATE, c.KIND, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
            c.TABLE_NAME, c.COLUMN_NAME, c.MATCHED_BY);
        List<Field<?>> accessorKey = keyOf(a);
        List<Field<?>> accessors = List.of(a.GRAPH_NAME, a.COORDINATE, a.DIRECTIVE_NAME, a.ORDINAL, a.OWNER,
            a.TARGET_KIND, a.TARGET_NAME, a.CALL_COORDINATE, a.KIND, a.START_CLASS, a.DECLARED_TYPE,
            a.TARGET_CLASS_NAME, a.TARGET_CLASS_SOURCE_REF, a.TARGET_CLASS_NAME_REF);
        List<Field<?>> stepKey = List.of(s.GRAPH_NAME, s.COORDINATE, s.DIRECTIVE_NAME, s.ORDINAL, s.OWNER,
            s.TARGET_KIND, s.TARGET_NAME, s.CALL_COORDINATE, s.POSITION);
        List<Field<?>> steps = concat(stepKey, s.SLOT_SOURCE_NAME, s.SLOT_CLASS_NAME, s.SLOT_METHOD_NAME,
            s.SLOT_DESCRIPTOR);

        RuleText.fill(dsl, c, columnKey, columns, "graphitron", "occurrence-bindings",
            "graphitron_argmapping_landing_column_rule", graph);
        int longest = longestChain(dsl, graph);
        RuleText.fill(dsl, a, accessorKey, accessors, accessorLandings(graph, longest));
        RuleText.fill(dsl, s, stepKey, steps, accessorSteps(graph, longest));
        RuleText.fill(dsl, l, KEY, LANDING_COLUMNS, supertypeOf(c).unionAll(supertypeOf(a)));

        RuleText.prune(dsl, s, stepKey, noCondition(), graph);
        RuleText.prune(dsl, a, accessorKey, noCondition(), graph);
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, l, KEY, l.KIND.in(COLUMN, ACCESSOR), graph);
        RuleText.merge(dsl, l, KEY, KEY, LANDING_COLUMNS, graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columns, graph);
        RuleText.merge(dsl, a, accessorKey, accessorKey, accessors, graph);
        RuleText.merge(dsl, s, stepKey, stepKey, steps, graph);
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

    /** The most names any construct mapping's right-hand side in its parent has in the graph, 0 where none. */
    private static int longestChain(DSLContext dsl, String graph) {
        var p = GRAPHITRON_ARGMAPPING_PAIR;
        Integer longest = dsl.select(max(p.PATH_SEGMENTS)).from(p)
            .where(p.GRAPH_NAME.eq(graph), p.DIRECTIVE_NAME.eq(CONSTRUCT), p.CONTEXT.eq(ROW))
            .fetchOne(0, Integer.class);
        return longest == null ? 0 : longest;
    }

    /**
     * Each accessor landing: the chain's start class, what its last member declares and the class it
     * reaches, referenced in the graph's own classpath entries, the first by name where two declare it.
     */
    private static Select<Record> accessorLandings(String graph, int longest) {
        Select<Record> all = null;
        for (int names = 1; names <= Math.max(1, longest); names++) {
            var chain = new Chain(names);
            var last = chain.steps.get(names - 1);
            var reached = last.delivers();
            var cc = CODE_CLASSPATH_CLASS.as("cc");
            Field<String> sourceRef = field(select(min(cc.SOURCE_NAME)).from(cc)
                .where(cc.CLASSPATH_ID.eq(AccessorChains.classpathOf(graph)), cc.CLASS_NAME.eq(reached)));
            var one = chain.join(selectDistinct(chain.keyFields(inline(ACCESSOR), chain.so.CLASS_NAME,
                    last.member().SLOT_TYPE, reached, sourceRef, when(sourceRef.isNotNull(), reached)))
                .from(chain.e), graph)
                .where(chain.where(graph));
            all = all == null ? one : all.unionAll(one);
        }
        return all;
    }

    /** Each member call in each accessor landing, by its place in the chain. */
    private static Select<Record> accessorSteps(String graph, int longest) {
        Select<Record> all = null;
        for (int names = 1; names <= Math.max(1, longest); names++) {
            for (int step = 0; step < names; step++) {
                var chain = new Chain(names);
                var member = chain.steps.get(step).member();
                var one = chain.join(selectDistinct(chain.keyFields(inline(step), member.SOURCE_NAME,
                        member.CLASS_NAME, member.METHOD_NAME, member.DESCRIPTOR))
                    .from(chain.e), graph)
                    .where(chain.where(graph));
                all = all == null ? one : all.unionAll(one);
            }
        }
        return all;
    }

    /**
     * One length of chain: a {@code @construct} entry under one occurrence of its field whose parent is
     * a service's object, its pair written as {@code names} names, and one {@link AccessorChains.Step}
     * per name, the first on the object's class, each next on the class the one before delivers.
     */
    private static final class Chain {
        final int names;
        final no.sikt.graphitron.model.tables.GraphitronArgmappingEntryCall e = GRAPHITRON_ARGMAPPING_ENTRY_CALL.as("e");
        final no.sikt.graphitron.model.tables.GraphitronArgmappingPair p = GRAPHITRON_ARGMAPPING_PAIR.as("p");
        final no.sikt.graphitron.model.tables.GraphitronOccurrenceSourceObject so =
            GRAPHITRON_OCCURRENCE_SOURCE_OBJECT.as("so");
        final List<AccessorChains.Step> steps = new ArrayList<>();

        Chain(int names) {
            this.names = names;
            for (int i = 0; i < names; i++) {
                steps.add(AccessorChains.Step.at("v", i));
            }
        }

        /** The entry's key, then {@code rest}. */
        List<Field<?>> keyFields(Field<?>... rest) {
            var fields = new ArrayList<Field<?>>(List.of(e.GRAPH_NAME, e.COORDINATE, e.DIRECTIVE_NAME, e.ORDINAL,
                e.OWNER, e.TARGET_KIND, e.TARGET_NAME, e.CALL_COORDINATE));
            fields.addAll(List.of(rest));
            return fields;
        }

        /** The name at place {@code step} of the pair's right-hand side, 0 its head. */
        Field<String> name(int step) {
            return step == 0 ? p.PATH_HEAD
                : field("REGEXP_SUBSTR({0}, '[^.]+', 1, {1})", String.class, p.PATH_REST, inline(step));
        }

        <R extends Record> SelectJoinStep<R> join(SelectJoinStep<R> from, String graph) {
            var step = from
                .join(p).on(p.GRAPH_NAME.eq(e.GRAPH_NAME), p.COORDINATE.eq(e.COORDINATE),
                    p.DIRECTIVE_NAME.eq(e.DIRECTIVE_NAME), p.ORDINAL.eq(e.ORDINAL), p.OWNER.eq(e.OWNER),
                    p.TARGET_KIND.eq(e.TARGET_KIND), p.TARGET_NAME.eq(e.TARGET_NAME))
                .join(so).on(so.GRAPH_NAME.eq(e.GRAPH_NAME), so.COORDINATE.eq(e.CALL_COORDINATE));
            Field<String> onClass = so.CLASS_NAME;
            for (int i = 0; i < names; i++) {
                var s = steps.get(i);
                step = step.join(s.owner()).on(s.owns(onClass, graph)).join(s.member()).on(s.named(name(i)));
                onClass = s.delivers();
            }
            return step;
        }

        org.jooq.Condition where(String graph) {
            return e.GRAPH_NAME.eq(graph).and(e.DIRECTIVE_NAME.eq(CONSTRUCT)).and(p.CONTEXT.eq(ROW))
                .and(p.PATH_SEGMENTS.eq(names)).and(so.CLASS_NAME.isNotNull());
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

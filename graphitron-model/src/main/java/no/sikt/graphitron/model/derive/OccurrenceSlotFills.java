package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Record6;
import org.jooq.Record8;
import org.jooq.Select;
import org.jooq.SelectJoinStep;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_SLOT_FILL_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_VALUE_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;

/**
 * Writes what fills each slot a field of a nesting type reads, under each nesting occurrence:
 * {@code graphitron_occurrence_slot_fill} and its two subtypes. A column fill,
 * {@code graphitron_occurrence_slot_fill_column}, is the column of the parent's row the field's
 * binding resolved, from the stage's rule file. A value fill, {@code graphitron_occurrence_slot_fill_value}
 * with its {@code _step} rows, is the chain of members a {@code @construct}'s mapping names off the
 * object a service handed back, resolved against the parent's class one name a step by
 * {@link AccessorChains}, the resolver a field's own accessor path is resolved by. Each kind is staged,
 * the levels pruned leaf to root and merged root to leaf. Then the {@code COLUMN} and {@code VALUE} rows
 * of {@code graphitron_field_slot_fill_type}, the Java types those fills fill each slot with.
 *
 * <p>A step of {@link OccurrenceBindings}, after the nesting occurrences and the column and foreign
 * node id bindings it reads.
 */
public final class OccurrenceSlotFills {

    private OccurrenceSlotFills() {}

    private static final String COLUMN = "COLUMN";
    private static final String VALUE = "VALUE";
    private static final String ROW = "ROW";

    /**
     * States the column fills from the rule file {@code graphitron_occurrence_slot_fill_column_rule},
     * the value fills from the construct mappings under a service's object, and the fills they
     * detail, and prunes what the reading no longer finds.
     */
    public static void write(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
        var v = GRAPHITRON_OCCURRENCE_SLOT_FILL_VALUE;
        var s = GRAPHITRON_OCCURRENCE_SLOT_FILL_VALUE_STEP;
        var f = GRAPHITRON_OCCURRENCE_SLOT_FILL;
        List<Field<?>> columnKey = List.of(c.GRAPH_NAME, c.COORDINATE, c.POSITION);
        List<Field<?>> columns = List.of(c.GRAPH_NAME, c.COORDINATE, c.POSITION, c.KIND, c.TABLE_SOURCE_NAME,
            c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME);
        List<Field<?>> valueKey = List.of(v.GRAPH_NAME, v.COORDINATE, v.POSITION);
        List<Field<?>> values = List.of(v.GRAPH_NAME, v.COORDINATE, v.POSITION, v.KIND, v.START_CLASS,
            v.DECLARED_TYPE);
        List<Field<?>> stepKey = List.of(s.GRAPH_NAME, s.COORDINATE, s.POSITION, s.STEP);
        List<Field<?>> steps = List.of(s.GRAPH_NAME, s.COORDINATE, s.POSITION, s.STEP, s.SLOT_SOURCE_NAME,
            s.SLOT_CLASS_NAME, s.SLOT_METHOD_NAME, s.SLOT_DESCRIPTOR);
        List<Field<?>> fillKey = List.of(f.GRAPH_NAME, f.COORDINATE, f.POSITION);
        List<Field<?>> fillColumns = List.of(f.GRAPH_NAME, f.COORDINATE, f.POSITION, f.KIND);

        RuleText.fill(dsl, c, columnKey, columns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_slot_fill_column_rule", graph);

        int longest = longestChain(dsl, graph);
        RuleText.fill(dsl, v, valueKey, values, valueFills(graph, longest));
        RuleText.fill(dsl, s, stepKey, steps, valueSteps(graph, longest));

        RuleText.fill(dsl, f, fillKey, fillColumns, dsl
            .selectDistinct(at("c", f.GRAPH_NAME), at("c", f.COORDINATE), at("c", f.POSITION), at("c", f.KIND))
            .from(RuleText.staged(c).as("c"))
            .unionAll(select(at("v", f.GRAPH_NAME), at("v", f.COORDINATE), at("v", f.POSITION), at("v", f.KIND))
                .from(RuleText.staged(v).as("v"))));

        RuleText.prune(dsl, s, stepKey, noCondition(), graph);
        RuleText.prune(dsl, v, valueKey, noCondition(), graph);
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, f, fillKey, noCondition(), graph);
        RuleText.merge(dsl, f, fillKey, fillKey, fillColumns, graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columns, graph);
        RuleText.merge(dsl, v, valueKey, valueKey, values, graph);
        RuleText.merge(dsl, s, stepKey, stepKey, steps, graph);
        // The Java types each nesting field fills a slot with, after the fills they type.
        var t = GRAPHITRON_FIELD_SLOT_FILL_TYPE;
        List<Field<?>> typeKey = List.of(t.GRAPH_NAME, t.COORDINATE, t.ELEMENT_COORDINATE, t.POSITION, t.VALUE_TYPE,
            t.KIND);
        RuleText.stage(dsl, t, typeKey, typeKey, t.KIND.eq(COLUMN), "graphitron", "occurrence-bindings",
            "graphitron_field_slot_fill_column_type_rule", graph);
        RuleText.stage(dsl, t, typeKey, typeKey, t.KIND.eq(VALUE), "graphitron", "occurrence-bindings",
            "graphitron_field_slot_fill_value_type_rule", graph);
    }

    /** The most names any construct mapping's right-hand side has in the graph, 0 where none. */
    private static int longestChain(DSLContext dsl, String graph) {
        var p = GRAPHITRON_ARGMAPPING_PAIR;
        Integer longest = dsl.select(max(p.PATH_SEGMENTS)).from(p)
            .where(p.GRAPH_NAME.eq(graph), p.DIRECTIVE_NAME.eq("construct"), p.CONTEXT.eq(ROW))
            .fetchOne(0, Integer.class);
        return longest == null ? 0 : longest;
    }

    /** Each slot a value fills, the chain's start class and what its last member declares. */
    private static Select<Record6<String, String, Integer, String, String, String>> valueFills(String graph, int longest) {
        Select<Record6<String, String, Integer, String, String, String>> all = null;
        for (int names = 1; names <= Math.max(1, longest); names++) {
            var chain = new Chain(names);
            var last = chain.steps.get(names - 1).member();
            var one = chain.join(select(chain.o.GRAPH_NAME, chain.o.COORDINATE, chain.slot.POSITION, inline(VALUE),
                    chain.so.CLASS_NAME, last.SLOT_TYPE).from(chain.n), graph)
                .where(chain.where(graph));
            all = all == null ? one : all.unionAll(one);
        }
        return all;
    }

    /** Each member call in each chain filling a slot, by its place in the chain. */
    private static Select<Record8<String, String, Integer, Integer, String, String, String, String>> valueSteps(
            String graph, int longest) {
        Select<Record8<String, String, Integer, Integer, String, String, String, String>> all = null;
        for (int names = 1; names <= Math.max(1, longest); names++) {
            for (int step = 0; step < names; step++) {
                var chain = new Chain(names);
                var member = chain.steps.get(step).member();
                var one = chain.join(select(chain.o.GRAPH_NAME, chain.o.COORDINATE, chain.slot.POSITION, inline(step),
                        member.SOURCE_NAME, member.CLASS_NAME, member.METHOD_NAME, member.DESCRIPTOR).from(chain.n), graph)
                    .where(chain.where(graph));
                all = all == null ? one : all.unionAll(one);
            }
        }
        return all;
    }

    /**
     * One length of chain: a field occurrence under a {@code @construct} nesting occurrence whose source
     * is a service's object, the slot it reads, the mapping pair filling it, written as {@code names}
     * names, and one {@link AccessorChains.Step} per name, the first on the parent's class, each next on
     * the class the one before delivers.
     */
    private static final class Chain {
        final int names;
        final no.sikt.graphitron.model.tables.GraphitronOccurrenceNesting n = GRAPHITRON_OCCURRENCE_NESTING.as("n");
        final no.sikt.graphitron.model.tables.GraphitronOccurrence o = GRAPHITRON_OCCURRENCE.as("o");
        final no.sikt.graphitron.model.tables.GraphitronOccurrenceSourceObject so = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT.as("so");
        final no.sikt.graphitron.model.tables.GraphitronOccurrence nc = GRAPHITRON_OCCURRENCE.as("no");
        final no.sikt.graphitron.model.tables.GraphitronElementSlot slot = GRAPHITRON_ELEMENT_SLOT.as("es");
        final no.sikt.graphitron.model.tables.GraphitronConstructSlot cs = GRAPHITRON_CONSTRUCT_SLOT.as("cs");
        final no.sikt.graphitron.model.tables.GraphitronArgmappingPair p = GRAPHITRON_ARGMAPPING_PAIR.as("p");
        final List<AccessorChains.Step> steps = new ArrayList<>();

        Chain(int names) {
            this.names = names;
            for (int i = 0; i < names; i++) {
                steps.add(AccessorChains.Step.at("v", i));
            }
        }

        /** The name at place {@code step} of the pair's right-hand side, 0 its head. */
        Field<String> name(int step) {
            return step == 0 ? p.PATH_HEAD
                : field("REGEXP_SUBSTR({0}, '[^.]+', 1, {1})", String.class, p.PATH_REST, inline(step));
        }

        <R extends Record> SelectJoinStep<R> join(SelectJoinStep<R> from, String graph) {
            var step = from
                .join(nc).on(nc.GRAPH_NAME.eq(n.GRAPH_NAME), nc.COORDINATE.eq(n.COORDINATE))
                .join(so).on(so.GRAPH_NAME.eq(n.GRAPH_NAME), so.COORDINATE.eq(n.COORDINATE))
                .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.PARENT_COORDINATE.eq(n.COORDINATE))
                .join(cs).on(cs.GRAPH_NAME.eq(o.GRAPH_NAME), cs.COORDINATE.eq(nc.ELEMENT_COORDINATE),
                    cs.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE))
                .join(slot).on(slot.GRAPH_NAME.eq(o.GRAPH_NAME), slot.COORDINATE.eq(o.ELEMENT_COORDINATE),
                    slot.POSITION.eq(cs.POSITION))
                .join(p).on(p.GRAPH_NAME.eq(cs.GRAPH_NAME), p.COORDINATE.eq(cs.COORDINATE),
                    p.DIRECTIVE_NAME.eq(cs.DIRECTIVE_NAME), p.ORDINAL.eq(cs.ORDINAL), p.OWNER.eq(cs.OWNER),
                    p.TARGET_KIND.eq(cs.TARGET_KIND), p.TARGET_NAME.eq(cs.TARGET_NAME));
            Field<String> onClass = so.CLASS_NAME;
            for (int i = 0; i < names; i++) {
                var s = steps.get(i);
                step = step.join(s.owner()).on(s.owns(onClass, graph)).join(s.member()).on(s.named(name(i)));
                onClass = s.delivers();
            }
            return step;
        }

        org.jooq.Condition where(String graph) {
            return n.GRAPH_NAME.eq(graph).and(o.KIND.eq("FIELD")).and(p.CONTEXT.eq(ROW))
                .and(p.PATH_SEGMENTS.eq(names));
        }
    }

    /** {@code column} of the staged level aliased {@code alias}, which names the fill's columns as the fill does. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }
}

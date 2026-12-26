package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Select;
import org.jooq.Table;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_PIVOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_BACKING;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * Fills {@code graphitron_result} and its subtypes: the closure of a result flowing down from the
 * producer that made it, through the readers that hand it on, staged a depth at a time.
 *
 * <p>The start rule states the producers' results and the federation entities' rows at depth 0, and
 * the step rule one step from the rows at the depth above, three of the levels being parents: a
 * type's row of a table, a pivot's row, and an object. A view cannot state the closure, and H2
 * evaluates a recursive view again for every row joined to it and does not deduplicate. Each level
 * carries its own depth, the fewest steps its row is from a seed, so a type a step reaches through a
 * second table hands that table on from the depth it is reached at, though the type's result was
 * reached nearer; the supertype's depth is the least of its subtypes'.
 *
 * <p>A depth's rule rows are staged once, in the supertype's stage table, wide enough for every level;
 * each subtype's stage is derived from it, leaving out a row that level already holds at the depth
 * above or nearer, and the supertype is merged from it on the same terms. The subtypes' slices at
 * that depth are pruned before the supertype's, and the supertype merged before the subtypes keyed
 * into it, so a step reads this reading's rows alone and a result an older reading held, a cycle of
 * readers that lost its producer among them, hands nothing on. The depth no level stages anything at
 * is pruned with every depth past it. A supertype row that moves to a deeper depth is pruned and
 * merged again, and takes its subtype rows with it by the cascade; they are staged again at their own
 * depths.
 *
 * <p>The classes the object results are instances of are staged last, off the type backings, and do
 * not step.
 */
public final class Results {

    private Results() {}

    /** This stage's folder, which holds its rule files. */
    private static final String STAGE = "fetchers";

    /** Far more depths than any nesting is deep; reaching it means the step stopped converging. */
    private static final int DEPTH_LIMIT = 1000;

    /** The rule's columns, every level's, in its select list's order. */
    private static final List<Field<?>> RULE_COLUMNS = List.of(GRAPHITRON_RESULT.GRAPH_NAME,
        GRAPHITRON_RESULT.TYPE_NAME, GRAPHITRON_RESULT.SHAPE, GRAPHITRON_RESULT_TABLE.TABLE_SOURCE_NAME,
        GRAPHITRON_RESULT_TABLE.TABLE_SCHEMA, GRAPHITRON_RESULT_TABLE.TABLE_NAME,
        GRAPHITRON_RESULT_PIVOT.PIVOT_TYPE_NAME, GRAPHITRON_RESULT_PIVOT.PIVOT_FIELD_NAME,
        GRAPHITRON_RESULT.DEPTH);

    /** Stages the results a depth at a time, then their classes; see the class javadoc. */
    public static void derive(DSLContext dsl, String graph) {
        write(dsl, "graphitron_result_start_rule", graph, 0);
        for (int depth = 1; write(dsl, "graphitron_result_step_rule", graph, depth, depth - 1, depth) > 0;
             depth++) {
            if (depth == DEPTH_LIMIT) {
                throw new IllegalStateException("graphitron_result did not converge for " + graph
                    + " in " + DEPTH_LIMIT + " depths");
            }
        }
        classes(dsl, graph);
    }

    /**
     * Stages {@code rule}'s rows at {@code depth} into every level, prunes each level's rows at that
     * depth its stage lacks, or every row from that depth on where no level staged one, and merges the
     * levels in; {@code depths} bind {@code ?2} and on. Answers the rows staged across the levels.
     */
    private static int write(DSLContext dsl, String rule, String graph, int depth, Object... depths) {
        var r = GRAPHITRON_RESULT;
        var t = GRAPHITRON_RESULT_TABLE;
        var p = GRAPHITRON_RESULT_PIVOT;
        var parameters = new Object[1 + depths.length];
        parameters[0] = graph;
        System.arraycopy(depths, 0, parameters, 1, depths.length);
        RuleText.fill(dsl, r, List.of(), RULE_COLUMNS, "graphitron", STAGE, rule, parameters);

        List<Field<?>> rKey = List.of(r.GRAPH_NAME, r.TYPE_NAME, r.SHAPE);
        List<Field<?>> tKey = List.of(t.GRAPH_NAME, t.TYPE_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME);
        List<Field<?>> tColumns = List.of(t.GRAPH_NAME, t.TYPE_NAME, t.SHAPE, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA,
            t.TABLE_NAME, t.DEPTH);
        List<Field<?>> pKey = List.of(p.GRAPH_NAME, p.TYPE_NAME, p.PIVOT_TYPE_NAME, p.PIVOT_FIELD_NAME);
        List<Field<?>> pColumns = List.of(p.GRAPH_NAME, p.TYPE_NAME, p.SHAPE, p.PIVOT_TYPE_NAME, p.PIVOT_FIELD_NAME,
            p.DEPTH);
        int staged = RuleText.fill(dsl, t, tKey, tColumns, level(t, tKey, tColumns, t.DEPTH, depth, t.TABLE_NAME))
            + RuleText.fill(dsl, p, pKey, pColumns,
                level(p, pKey, pColumns, p.DEPTH, depth, p.PIVOT_FIELD_NAME))
            + dsl.fetchCount(supertypes(depth - 1));

        RuleText.prune(dsl, t, tKey, staged == 0 ? t.DEPTH.ge(depth) : t.DEPTH.eq(depth), graph);
        RuleText.prune(dsl, p, pKey, staged == 0 ? p.DEPTH.ge(depth) : p.DEPTH.eq(depth), graph);
        RuleText.prune(dsl, r, rKey, staged == 0 ? r.DEPTH.ge(depth) : r.DEPTH.eq(depth), graph);

        // The supertype merged off the wide stage, which holds several rows of one key, so not through
        // RuleText.merge: a row held at this depth is left as it is, and one held deeper takes it.
        var n = supertypes(depth).asTable("n");
        dsl.mergeInto(r)
            .using(n)
            .on(r.GRAPH_NAME.eq(n.field(r.GRAPH_NAME)), r.TYPE_NAME.eq(n.field(r.TYPE_NAME)),
                r.SHAPE.eq(n.field(r.SHAPE)))
            .whenMatchedThenUpdate().set(r.DEPTH, depth)
            .whenNotMatchedThenInsert(r.GRAPH_NAME, r.TYPE_NAME, r.SHAPE, r.DEPTH)
            .values(n.field(r.GRAPH_NAME), n.field(r.TYPE_NAME), n.field(r.SHAPE), val(depth))
            .execute();
        RuleText.merge(dsl, t, tKey, tKey, tColumns, graph);
        RuleText.merge(dsl, p, pKey, pKey, pColumns, graph);
        return staged;
    }

    /**
     * A subtype's rows at {@code depth} off the wide stage: those naming its own {@code present}
     * column, less those {@code level} already holds at the depth above or nearer by its key.
     */
    private static Select<?> level(Table<?> level, List<Field<?>> key, List<Field<?>> columns,
                                   Field<Integer> levelDepth, int depth, Field<String> present) {
        var held = level.as("held");
        Condition same = noCondition();
        for (var k : key) {
            same = same.and(same(held, k));
        }
        var fields = new ArrayList<Field<?>>();
        for (var c : columns) {
            fields.add(staged(c));
        }
        return selectDistinct(fields)
            .from(RuleText.staged(GRAPHITRON_RESULT).as("s"))
            .where(staged(present).isNotNull())
            .andNotExists(selectOne().from(held).where(same, held.field(levelDepth).lt(depth)));
    }

    /**
     * The supertype's rows off the wide stage, less those it already holds at {@code nearest} or
     * nearer: the depth above, for what this depth stages, or this depth, for what its merge writes.
     */
    private static Select<?> supertypes(int nearest) {
        var r = GRAPHITRON_RESULT;
        var held = r.as("held");
        return selectDistinct(staged(r.GRAPH_NAME), staged(r.TYPE_NAME), staged(r.SHAPE))
            .from(RuleText.staged(r).as("s"))
            .whereNotExists(selectOne().from(held)
                .where(held.GRAPH_NAME.eq(staged(r.GRAPH_NAME)), held.TYPE_NAME.eq(staged(r.TYPE_NAME)),
                    held.SHAPE.eq(staged(r.SHAPE)), held.DEPTH.le(nearest)));
    }

    /** {@code column} of the wide stage, read under the alias {@code s} by name. */
    private static <T> Field<T> staged(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }

    /** {@code held}'s {@code column} equal to the wide stage's. */
    private static <T> Condition same(Table<?> held, Field<T> column) {
        return held.field(column).eq(staged(column));
    }

    /**
     * The class an object result is an instance of, where a class backs the type, staged off the
     * results just merged.
     */
    private static void classes(DSLContext dsl, String graph) {
        var result = GRAPHITRON_RESULT;
        var cls = GRAPHITRON_RESULT_CLASS;
        var backing = GRAPHITRON_TYPE_BACKING;
        List<Field<?>> key = List.of(cls.GRAPH_NAME, cls.TYPE_NAME, cls.CLASS_NAME);
        List<Field<?>> columns = List.of(cls.GRAPH_NAME, cls.TYPE_NAME, cls.SHAPE, cls.CLASS_NAME);
        RuleText.fill(dsl, cls, key, columns, selectDistinct(result.GRAPH_NAME, result.TYPE_NAME, result.SHAPE,
                backing.CLASS_NAME)
            .from(result)
            .join(backing)
            .on(backing.GRAPH_NAME.eq(result.GRAPH_NAME))
            .and(backing.TYPE_NAME.eq(result.TYPE_NAME))
            .where(result.GRAPH_NAME.eq(graph))
            .and(result.SHAPE.eq(inline("OBJECT")))
            .and(backing.DECLARED_VIA.in("PRODUCER", "ACCESSOR")));
        RuleText.prune(dsl, cls, key, noCondition(), graph);
        RuleText.merge(dsl, cls, key, key, columns, graph);
    }
}

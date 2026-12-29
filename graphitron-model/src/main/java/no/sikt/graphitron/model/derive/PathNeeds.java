package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_PRECEDENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;

/**
 * The capture-cadence writer of {@code graphitron_path_need}: every type an occurrence with a table
 * source must reach, with the source table it starts on and the table it lands on, staged a depth at a
 * time.
 *
 * <p>Written a depth at a time over the occurrences. Each rule claims what it finds in
 * {@code graphitron_path_need_claim}, one rule file of the stage's per rule, and the needs are written
 * from the claims that take effect, as the stage's need table rule file states, a record a service call
 * takes overriding every other rule on its occurrence. A field reaches its target where the target has a table of its own
 * and is no interface, or is an interface carrying {@code @discriminate}, whose page is read off its
 * own table whether its participants share it or sit on tables of their own; each member with a table
 * of a multi-table interface or a union, starting on the table of the records a member of an object
 * hands over where the field is read off an object and so has no source table; and otherwise its target type itself, landing on its start, or on no table
 * where its declaration writes a path, a reader asking the join path where such a field lands. An
 * argument copies its field's needs, starting where the field lands for each type, where its join
 * path reaches for a field that writes a path; under a field with no needs, a root field with no
 * path, it expands the field's target as a field's needs do, starting on the type's table, which a
 * discriminated interface's arguments also land on, an interface's own table for its members where it
 * has one, or on its own one source table where the
 * type has none. A
 * connection's pagination arguments' needs stand until the connection's binding states what they
 * take. An input field copies its parent's needs and starts, landing where its parent lands, or on
 * its parent's start where the parent writes a path. An argument or input field writing a path for a
 * need, its own {@code @reference} or a {@code @referenceFor} naming the need's type, lands on no
 * table yet, its join path saying where.
 *
 * <p>A need's start is a reference to one of the occurrence's {@code graphitron_occurrence_source_table}
 * rows; a start the rules give that is none of them keeps a null reference, which says so.
 *
 * <p>A step of the assembly's per-depth loop: reads the sources {@link OccurrenceSources} writes for
 * the same depth, and the needs it wrote and the join paths {@link Paths} and {@link Steps} wrote
 * for the depth above. Each depth's needs hold exactly this reading's once {@link #writeDepth}
 * returns, a need pruned taking its side, path, steps and stop with it.
 */
public final class PathNeeds {

    private PathNeeds() {}

    /** This stage, whose folder holds the need and claim rule files. */
    private static final String STAGE = "occurrence-depths";

    /** A need that starts on the object an occurrence's values are read off. */
    private static final String OBJECT = "OBJECT";

    /** The claim's columns, in its rule files' select lists' order, and its key. */
    private static final List<Field<?>> CLAIM_COLUMNS = List.of(GRAPHITRON_PATH_NEED_CLAIM.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_CLAIM.COORDINATE, GRAPHITRON_PATH_NEED_CLAIM.TARGET_TYPE, GRAPHITRON_PATH_NEED_CLAIM.RULE,
        GRAPHITRON_PATH_NEED_CLAIM.START_SOURCE_NAME, GRAPHITRON_PATH_NEED_CLAIM.START_SCHEMA,
        GRAPHITRON_PATH_NEED_CLAIM.START_TABLE, GRAPHITRON_PATH_NEED_CLAIM.LANDING_SOURCE_NAME,
        GRAPHITRON_PATH_NEED_CLAIM.LANDING_SCHEMA, GRAPHITRON_PATH_NEED_CLAIM.LANDING_TABLE,
        GRAPHITRON_PATH_NEED_CLAIM.PRIORITY);
    private static final List<Field<?>> CLAIM_KEY = List.of(GRAPHITRON_PATH_NEED_CLAIM.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_CLAIM.COORDINATE, GRAPHITRON_PATH_NEED_CLAIM.TARGET_TYPE, GRAPHITRON_PATH_NEED_CLAIM.RULE);

    /** The need's columns, its key, and the key with the start kind, which a need cannot change in place. */
    private static final List<Field<?>> NEED_COLUMNS = List.of(GRAPHITRON_PATH_NEED.GRAPH_NAME,
        GRAPHITRON_PATH_NEED.COORDINATE, GRAPHITRON_PATH_NEED.TARGET_TYPE, GRAPHITRON_PATH_NEED.START_KIND,
        GRAPHITRON_PATH_NEED.TARGET_GRAPH_REF, GRAPHITRON_PATH_NEED.TARGET_TYPE_REF);
    private static final List<Field<?>> NEED_KEY = List.of(GRAPHITRON_PATH_NEED.GRAPH_NAME,
        GRAPHITRON_PATH_NEED.COORDINATE, GRAPHITRON_PATH_NEED.TARGET_TYPE);
    private static final List<Field<?>> NEED_IDENTITY = List.of(GRAPHITRON_PATH_NEED.GRAPH_NAME,
        GRAPHITRON_PATH_NEED.COORDINATE, GRAPHITRON_PATH_NEED.TARGET_TYPE, GRAPHITRON_PATH_NEED.START_KIND);

    /** The table side's columns, in its rule file's select list's order, and its key. */
    private static final List<Field<?>> TABLE_COLUMNS = List.of(GRAPHITRON_PATH_NEED_TABLE.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_TABLE.COORDINATE, GRAPHITRON_PATH_NEED_TABLE.TARGET_TYPE,
        GRAPHITRON_PATH_NEED_TABLE.START_KIND, GRAPHITRON_PATH_NEED_TABLE.START_SOURCE_NAME,
        GRAPHITRON_PATH_NEED_TABLE.START_SCHEMA, GRAPHITRON_PATH_NEED_TABLE.START_TABLE,
        GRAPHITRON_PATH_NEED_TABLE.LANDING_SOURCE_NAME, GRAPHITRON_PATH_NEED_TABLE.LANDING_SCHEMA,
        GRAPHITRON_PATH_NEED_TABLE.LANDING_TABLE, GRAPHITRON_PATH_NEED_TABLE.RULE,
        GRAPHITRON_PATH_NEED_TABLE.START_GRAPH_REF, GRAPHITRON_PATH_NEED_TABLE.START_COORDINATE_REF,
        GRAPHITRON_PATH_NEED_TABLE.START_SOURCE_REF, GRAPHITRON_PATH_NEED_TABLE.START_SCHEMA_REF,
        GRAPHITRON_PATH_NEED_TABLE.START_TABLE_REF, GRAPHITRON_PATH_NEED_TABLE.LANDING_SOURCE_REF,
        GRAPHITRON_PATH_NEED_TABLE.LANDING_SCHEMA_REF, GRAPHITRON_PATH_NEED_TABLE.LANDING_TABLE_REF);
    private static final List<Field<?>> TABLE_KEY = List.of(GRAPHITRON_PATH_NEED_TABLE.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_TABLE.COORDINATE, GRAPHITRON_PATH_NEED_TABLE.TARGET_TYPE);

    /** The object side's columns and its key. */
    private static final List<Field<?>> OBJECT_COLUMNS = List.of(GRAPHITRON_PATH_NEED_OBJECT.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_OBJECT.COORDINATE, GRAPHITRON_PATH_NEED_OBJECT.TARGET_TYPE,
        GRAPHITRON_PATH_NEED_OBJECT.START_KIND, GRAPHITRON_PATH_NEED_OBJECT.START_CLASS,
        GRAPHITRON_PATH_NEED_OBJECT.START_GRAPH_REF, GRAPHITRON_PATH_NEED_OBJECT.START_COORDINATE_REF);
    private static final List<Field<?>> OBJECT_KEY = List.of(GRAPHITRON_PATH_NEED_OBJECT.GRAPH_NAME,
        GRAPHITRON_PATH_NEED_OBJECT.COORDINATE, GRAPHITRON_PATH_NEED_OBJECT.TARGET_TYPE);

    /**
     * States the needs of the occurrences at {@code depth}: the claims, staged, pruned and merged, then
     * the need with its two sides, each side staged, the need derived from the staged sides, the
     * three pruned of the depth's rows the reading no longer states, leaf to root, and merged root to
     * leaf. A need whose start kind changed is pruned with its side and path and inserted again.
     */
    public static void writeDepth(DSLContext dsl, String graph, int depth) {
        requireOneSourceTablePerField(dsl, graph, depth);
        claims(dsl, graph, depth);

        var n = GRAPHITRON_PATH_NEED;
        var nt = GRAPHITRON_PATH_NEED_TABLE;
        var no = GRAPHITRON_PATH_NEED_OBJECT;
        RuleText.fill(dsl, nt, TABLE_KEY, TABLE_COLUMNS, "graphitron", STAGE, "graphitron_path_need_table_rule",
            graph, depth);
        fillObject(dsl, graph, depth);
        fillNeed(dsl);
        RuleText.prune(dsl, no, OBJECT_KEY, atDepth(no.GRAPH_NAME, no.COORDINATE, depth), graph);
        RuleText.prune(dsl, nt, TABLE_KEY, atDepth(nt.GRAPH_NAME, nt.COORDINATE, depth), graph);
        RuleText.prune(dsl, n, NEED_IDENTITY, atDepth(n.GRAPH_NAME, n.COORDINATE, depth), graph);
        RuleText.merge(dsl, n, NEED_KEY, NEED_IDENTITY, NEED_COLUMNS, graph);
        RuleText.merge(dsl, nt, TABLE_KEY, TABLE_KEY, TABLE_COLUMNS, graph);
        RuleText.merge(dsl, no, OBJECT_KEY, OBJECT_KEY, OBJECT_COLUMNS, graph);
    }

    /**
     * The claims on the occurrences at {@code depth} of the rules this stage owns, each from the
     * stage's file named for the rule: the prefix, the rule in snake case, {@code _rule}. Each file
     * filters by the graph, {@code ?1}, carries the rule's priority as {@code ?2} and reads the depth
     * as {@code ?3}. Staged a statement per rule, then pruned of the depth's rows of those rules and
     * merged.
     */
    private static void claims(DSLContext dsl, String graph, int depth) {
        var p = GRAPHITRON_PATH_NEED_PRECEDENCE;
        var precedence = dsl.select(p.RULE, p.PRIORITY).from(p).where(p.OWNER_STAGE.eq(STAGE))
            .orderBy(p.PRIORITY).fetch();
        var files = new ArrayList<String>();
        var parameters = new ArrayList<Object[]>();
        for (var rule : precedence) {
            var snake = new StringBuilder();
            for (char ch : rule.value1().toCharArray()) {
                snake.append(Character.isUpperCase(ch) ? "_" + Character.toLowerCase(ch) : String.valueOf(ch));
            }
            files.add("graphitron_path_need_claim_" + snake + "_rule");
            parameters.add(new Object[] {graph, rule.value2(), depth});
        }
        var c = GRAPHITRON_PATH_NEED_CLAIM;
        RuleText.fill(dsl, c, CLAIM_KEY, CLAIM_COLUMNS, "graphitron", STAGE, files, parameters);
        RuleText.prune(dsl, c, CLAIM_KEY,
            c.RULE.in(precedence.getValues(p.RULE)).and(atDepth(c.GRAPH_NAME, c.COORDINATE, depth)), graph);
        RuleText.merge(dsl, c, CLAIM_KEY, CLAIM_KEY, CLAIM_COLUMNS, graph);
    }

    /**
     * Stages one depth's needs that start on an object: a field read off an object source needs its
     * target type, starting on the class the source names. Not where the field needs each participant
     * from the records a member of the object hands over, the {@code fieldMemberHanded} claims staged
     * on the table side: those needs are its own, and one on its target besides would lift it again.
     */
    private static void fillObject(DSLContext dsl, String graph, int depth) {
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var so = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT.as("so");
        var f = GRAPHITRON_FIELD.as("f");
        var ft = GRAPHITRON_FIELD_TARGET.as("ft");
        RuleText.fill(dsl, GRAPHITRON_PATH_NEED_OBJECT, OBJECT_KEY, OBJECT_COLUMNS, dsl
            .selectDistinct(o.GRAPH_NAME, o.COORDINATE, ft.TARGET_TYPE_NAME, inline(OBJECT), so.CLASS_NAME,
                so.GRAPH_NAME, so.COORDINATE)
            .from(o)
            .join(so).on(so.GRAPH_NAME.eq(o.GRAPH_NAME), so.COORDINATE.eq(o.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .where(o.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth), o.KIND.eq("FIELD"))
            .andNotExists(dsl.selectOne().from(RuleText.staged(GRAPHITRON_PATH_NEED_TABLE).as("h"))
                .where(at("h", GRAPHITRON_PATH_NEED_TABLE.COORDINATE).eq(o.COORDINATE),
                    at("h", GRAPHITRON_PATH_NEED_TABLE.RULE).eq(inline("fieldMemberHanded")))));
    }

    /**
     * Stages the need from its staged sides, which hold only this depth's rows of this reading's
     * graph, each target type referenced where the graph declares it.
     */
    private static void fillNeed(DSLContext dsl) {
        var n = GRAPHITRON_PATH_NEED;
        var t = GRAPHITRON_TYPE.as("t");
        var u = GRAPHITRON_TYPE.as("u");
        RuleText.fill(dsl, n, NEED_KEY, NEED_COLUMNS, dsl
            .select(at("s", n.GRAPH_NAME), at("s", n.COORDINATE), at("s", n.TARGET_TYPE), at("s", n.START_KIND),
                t.GRAPH_NAME, t.TYPE_NAME)
            .from(RuleText.staged(GRAPHITRON_PATH_NEED_TABLE).as("s"))
            .leftJoin(t).on(t.GRAPH_NAME.eq(at("s", n.GRAPH_NAME)), t.TYPE_NAME.eq(at("s", n.TARGET_TYPE)))
            .unionAll(dsl
                .select(at("b", n.GRAPH_NAME), at("b", n.COORDINATE), at("b", n.TARGET_TYPE), at("b", n.START_KIND),
                    u.GRAPH_NAME, u.TYPE_NAME)
                .from(RuleText.staged(GRAPHITRON_PATH_NEED_OBJECT).as("b"))
                .leftJoin(u).on(u.GRAPH_NAME.eq(at("b", n.GRAPH_NAME)), u.TYPE_NAME.eq(at("b", n.TARGET_TYPE)))));
    }

    /** {@code column} of the stage table under {@code alias}, typed as the target's. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }

    /**
     * A field's need starts on its one source table: a field under a parent that forks is an
     * occurrence per participant, so no field has two.
     */
    private static void requireOneSourceTablePerField(DSLContext dsl, String graph, int depth) {
        var o = GRAPHITRON_OCCURRENCE;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var forked = dsl.select(o.COORDINATE).from(o)
            .join(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE))
            .where(o.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth),
                o.KIND.eq("FIELD"))
            .groupBy(o.COORDINATE)
            .having(count().gt(1))
            .limit(5)
            .fetch(o.COORDINATE);
        if (!forked.isEmpty()) {
            throw new IllegalStateException("A field occurrence has several source tables, which no "
                + "rule gives a field: " + forked);
        }
    }

    /**
     * Adds to the needs of the occurrences at {@code depth} the table and node each reaches, from the
     * stage's reached rule file: the join path's table, else the landing, and the target where it is a
     * node, else the one node over that table. Runs once the depth's paths and steps are staged, so it
     * reads only the join paths this reading stated. A merge on the need's key, never a
     * stage: the columns are no part of what the depth stages.
     */
    public static void writeReached(DSLContext dsl, String graph, int depth) {
        var nt = GRAPHITRON_PATH_NEED_TABLE;
        RuleText.write(dsl, nt, List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE),
            List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE, nt.REACHED_SOURCE_NAME, nt.REACHED_SCHEMA,
                nt.REACHED_TABLE, nt.REACHED_NODE_TYPE_NAME),
            "graphitron", STAGE, "graphitron_path_need_table_reached_rule", graph, depth);
    }
}

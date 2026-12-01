package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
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
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.val;

/**
 * The capture-cadence writer of {@code graphitron_path_need}: every type an occurrence with a table
 * source must reach, with the source table it starts on and the table it lands on, marked and swept.
 *
 * <p>Written a depth at a time over the occurrences. Each rule claims what it finds in
 * {@code graphitron_path_need_claim}, one rule file of the stage's per rule, and the needs are written
 * from the claims that take effect, as the stage's need rule files state, a record a service call
 * takes overriding every other rule on its occurrence. A field reaches its target where the target has a table of its own
 * and is no interface; each member with a table of a single-table interface, a multi-table
 * interface or a union; and otherwise its target type itself, landing on its start, or on no table
 * where its declaration writes a path, a reader asking the join path where such a field lands. An
 * argument copies its field's needs, starting where the field lands for each type, where its join
 * path reaches for a field that writes a path; under a field with no needs, a root field with no
 * path, it expands the field's target as a field's needs do, starting on the type's table, an
 * interface's own table for its members where it has one, or on its own one source table where the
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
 * for the depth above. {@link #sweep} runs as each depth completes.
 */
public final class PathNeeds {

    private PathNeeds() {}

    /** States the needs of the occurrences at {@code depth}. */
    public static void writeDepth(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        requireOneSourceTablePerField(dsl, graph, touchedAt, depth);
        // The rules a need is claimed by that this stage owns, each stated by its own file.
        var p = GRAPHITRON_PATH_NEED_PRECEDENCE;
        var precedence = dsl.select(p.RULE, p.PRIORITY).from(p).where(p.OWNER_STAGE.eq("occurrence-depths"))
            .orderBy(p.PRIORITY).fetch();
        var rules = precedence.getValues(p.RULE);
        for (var rule : precedence) {
            writeClaims(dsl, graph, depth, touchedAt, rule.value1(), rule.value2());
        }
        var c = GRAPHITRON_PATH_NEED_CLAIM;
        dsl.deleteFrom(c)
            .where(c.GRAPH_NAME.eq(graph))
            .and(c.RULE.in(rules))
            .and(c.TOUCHED_AT.ne(touchedAt))
            .and(OccurrenceProducers.atDepth(c.GRAPH_NAME, c.COORDINATE, depth))
            .execute();
        write(dsl, graph, depth, touchedAt);
        writeObject(dsl, graph, depth, touchedAt);
    }

    /**
     * One rule's claims on the occurrences at {@code depth}, each carrying the rule's priority, from the
     * stage's file named for the rule: the prefix, the rule in snake case, {@code _rule}. Each file
     * filters by the graph, {@code ?1}, marks with {@code ?2}, carries the priority as {@code ?3} and
     * reads the depth as {@code ?4}.
     */
    private static void writeClaims(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt,
                                    String rule, int priority) {
        var snake = new StringBuilder();
        for (char ch : rule.toCharArray()) {
            snake.append(Character.isUpperCase(ch) ? "_" + Character.toLowerCase(ch) : String.valueOf(ch));
        }
        var c = GRAPHITRON_PATH_NEED_CLAIM;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.TARGET_TYPE, c.RULE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.TARGET_TYPE, c.RULE, c.START_SOURCE_NAME, c.START_SCHEMA,
                c.START_TABLE, c.LANDING_SOURCE_NAME, c.LANDING_SCHEMA, c.LANDING_TABLE, c.PRIORITY, c.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_path_need_claim_" + snake + "_rule", graph, touchedAt, priority, depth);
    }

    /** This stage, whose folder holds the need and claim rule files. */
    private static final String STAGE = "occurrence-depths";

    /**
     * Upserts one depth's needs that start on an object: a field read off an object source needs its
     * target type, starting on the class the source names; the need, then its object side.
     */
    private static void writeObject(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        var o = GRAPHITRON_OCCURRENCE.as("o");
        var so = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT.as("so");
        var f = GRAPHITRON_FIELD.as("f");
        var ft = GRAPHITRON_FIELD_TARGET.as("ft");
        var t = GRAPHITRON_TYPE.as("t");
        var n = GRAPHITRON_PATH_NEED;
        // A need that started on a table goes, with its table side and path, where the occurrence now
        // reads off an object.
        var sx = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT.as("sx");
        dsl.deleteFrom(n)
            .where(n.GRAPH_NAME.eq(graph), n.START_KIND.ne(OBJECT))
            .and(exists(selectOne().from(sx).where(sx.GRAPH_NAME.eq(n.GRAPH_NAME),
                sx.COORDINATE.eq(n.COORDINATE), sx.TOUCHED_AT.eq(touchedAt))))
            .execute();
        dsl.insertInto(n)
            .columns(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, n.START_KIND, n.TOUCHED_AT,
                n.TARGET_GRAPH_REF, n.TARGET_TYPE_REF)
            .select(selectDistinct(o.GRAPH_NAME, o.COORDINATE, ft.TARGET_TYPE_NAME, inline(OBJECT),
                    val(touchedAt, n.TOUCHED_AT), t.GRAPH_NAME, t.TYPE_NAME)
                .from(o)
                .join(so).on(so.GRAPH_NAME.eq(o.GRAPH_NAME), so.COORDINATE.eq(o.COORDINATE),
                    so.TOUCHED_AT.eq(touchedAt))
                .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                    ft.FIELD_NAME.eq(f.FIELD_NAME))
                .leftJoin(t).on(t.GRAPH_NAME.eq(ft.GRAPH_NAME), t.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
                .where(o.GRAPH_NAME.eq(graph), o.TOUCHED_AT.eq(touchedAt), o.DEPTH.eq(depth),
                    o.KIND.eq("FIELD")))
            .onConflict(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE)
            .doUpdate()
            .set(n.START_KIND, excluded(n.START_KIND))
            .set(n.TOUCHED_AT, excluded(n.TOUCHED_AT))
            .set(n.TARGET_GRAPH_REF, excluded(n.TARGET_GRAPH_REF))
            .set(n.TARGET_TYPE_REF, excluded(n.TARGET_TYPE_REF))
            .execute();
        var no = GRAPHITRON_PATH_NEED_OBJECT;
        var nn = GRAPHITRON_PATH_NEED.as("nn");
        dsl.insertInto(no)
            .columns(no.GRAPH_NAME, no.COORDINATE, no.TARGET_TYPE, no.START_KIND, no.START_CLASS,
                no.TOUCHED_AT, no.START_GRAPH_REF, no.START_COORDINATE_REF)
            .select(selectDistinct(nn.GRAPH_NAME, nn.COORDINATE, nn.TARGET_TYPE, nn.START_KIND,
                    so.CLASS_NAME, val(touchedAt, no.TOUCHED_AT), so.GRAPH_NAME, so.COORDINATE)
                .from(nn)
                .join(o).on(o.GRAPH_NAME.eq(nn.GRAPH_NAME), o.COORDINATE.eq(nn.COORDINATE))
                .join(so).on(so.GRAPH_NAME.eq(nn.GRAPH_NAME), so.COORDINATE.eq(nn.COORDINATE))
                .where(nn.GRAPH_NAME.eq(graph), nn.TOUCHED_AT.eq(touchedAt), nn.START_KIND.eq(OBJECT),
                    o.DEPTH.eq(depth)))
            .onConflict(no.GRAPH_NAME, no.COORDINATE, no.TARGET_TYPE)
            .doUpdate()
            .set(no.START_CLASS, excluded(no.START_CLASS))
            .set(no.TOUCHED_AT, excluded(no.TOUCHED_AT))
            .set(no.START_GRAPH_REF, excluded(no.START_GRAPH_REF))
            .set(no.START_COORDINATE_REF, excluded(no.START_COORDINATE_REF))
            .execute();
    }

    /** A need that starts on the object an occurrence's values are read off. */
    private static final String OBJECT = "OBJECT";

    /** Deletes the needs no depth of this reading marked. */
    public static void sweep(DSLContext dsl, String graph, Integer depth, LocalDateTime touchedAt) {
        var n = GRAPHITRON_PATH_NEED;
        dsl.deleteFrom(n)
            .where(n.GRAPH_NAME.eq(graph))
            .and(n.TOUCHED_AT.ne(touchedAt))
            .and(OccurrenceProducers.atDepth(n.GRAPH_NAME, n.COORDINATE, depth))
            .execute();
    }

    /**
     * A field's need starts on its one source table: a field under a parent that forks is an
     * occurrence per participant, so no field has two.
     */
    private static void requireOneSourceTablePerField(DSLContext dsl, String graph,
                                                      LocalDateTime touchedAt, int depth) {
        var o = GRAPHITRON_OCCURRENCE;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var forked = dsl.select(o.COORDINATE).from(o)
            .join(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE),
                st.TOUCHED_AT.eq(touchedAt))
            .where(o.GRAPH_NAME.eq(graph), o.TOUCHED_AT.eq(touchedAt), o.DEPTH.eq(depth),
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
     * Writes one depth's needs from the claims that took effect, the need and then its table side,
     * each start, target type and landing referenced where it stands.
     */
    private static void write(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        var n = GRAPHITRON_PATH_NEED;
        // A need that started on an object goes, with its object side and path, where the occurrence
        // now reads off a table.
        var sx = GRAPHITRON_OCCURRENCE_SOURCE_TABLE.as("sx");
        dsl.deleteFrom(n)
            .where(n.GRAPH_NAME.eq(graph), n.START_KIND.ne(TABLE))
            .and(exists(selectOne().from(sx).where(sx.GRAPH_NAME.eq(n.GRAPH_NAME),
                sx.COORDINATE.eq(n.COORDINATE), sx.TOUCHED_AT.eq(touchedAt))))
            .execute();
        RuleText.write(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.TARGET_TYPE, n.START_KIND, n.TARGET_GRAPH_REF, n.TARGET_TYPE_REF,
                n.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_path_need_rule", graph, touchedAt, depth);
        var nt = GRAPHITRON_PATH_NEED_TABLE;
        RuleText.write(dsl, nt, List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE),
            List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE, nt.START_KIND, nt.START_SOURCE_NAME,
                nt.START_SCHEMA, nt.START_TABLE, nt.LANDING_SOURCE_NAME, nt.LANDING_SCHEMA, nt.LANDING_TABLE,
                nt.RULE, nt.START_GRAPH_REF, nt.START_COORDINATE_REF, nt.START_SOURCE_REF, nt.START_SCHEMA_REF,
                nt.START_TABLE_REF, nt.LANDING_SOURCE_REF, nt.LANDING_SCHEMA_REF, nt.LANDING_TABLE_REF,
                nt.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_path_need_table_rule", graph, touchedAt, depth);
    }

    /**
     * Adds to the needs of the occurrences at {@code depth} the table and node each reaches, from the
     * stage's reached rule file: the join path's table, else the landing, and the target where it is a
     * node, else the one node over that table. Runs once the depth's paths and steps are written and
     * swept, so it reads only the join paths this reading stated.
     */
    public static void writeReached(DSLContext dsl, String graph, int depth, LocalDateTime touchedAt) {
        var nt = GRAPHITRON_PATH_NEED_TABLE;
        RuleText.write(dsl, nt, List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE),
            List.of(nt.GRAPH_NAME, nt.COORDINATE, nt.TARGET_TYPE, nt.REACHED_SOURCE_NAME, nt.REACHED_SCHEMA,
                nt.REACHED_TABLE, nt.REACHED_NODE_TYPE_NAME),
            "graphitron", STAGE, "graphitron_path_need_table_reached_rule", graph, touchedAt, depth);
    }

    /** A need that starts on one of the occurrence's source tables. */
    private static final String TABLE = "TABLE";
}

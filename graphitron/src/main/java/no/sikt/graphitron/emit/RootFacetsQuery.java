package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.tables.GraphitronJoinPathStep;
import no.sikt.graphitron.model.tables.GraphitronOccurrenceProducerFacet;
import org.jooq.Field;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FACET_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TABLE_FACETS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

/**
 * The facets a query root's connection groups its rows by, read by the root emitters' own query: one
 * row per faceted query-root connection whose facets the store states it generates
 * ({@code graphitron_occurrence_table_facets}), over a plain table, a discriminated one or a routine's
 * call. Beneath it each facet it surfaces, in the order it surfaces them, the column its counts group by
 * and the steps its filter's path takes from the connection's table to that column's, each with the
 * table it reaches, its column pairs and the condition methods it joins by. A refused connection
 * stops the build before anything reads this, so a faceted root missing here is a generator bug.
 *
 * <p>A child connection's facets are not read here: they are the batched read's.
 */
public final class RootFacetsQuery {

    private RootFacetsQuery() {}

    /**
     * One facet of a root connection: the name it surfaces under, which labels its buckets and keys its
     * own condition method, whether a value may be null, the column its counts group by, on the
     * connection's table where it takes no step and on the last step's table where it does, and those
     * steps in order.
     */
    public record Facet(String name, boolean valueNullable, ColumnRef column, List<Step> steps) {
        public Facet {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(column, "column");
            steps = List.copyOf(steps);
        }
    }

    /**
     * One step a facet's path takes: the table it reaches, the column pairs it joins on, from the table
     * it leaves to the one it reaches, and the condition methods it joins by, each taking both tables.
     */
    public record Step(TableRef target, List<Pair> pairs, List<JoinMethod> methods) {
        public Step {
            Objects.requireNonNull(target, "target");
            pairs = List.copyOf(pairs);
            methods = List.copyOf(methods);
        }
    }

    /** One column pair a step joins on: the column of the table it leaves and the one it reaches. */
    public record Pair(ColumnRef from, ColumnRef to) {
        public Pair {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    /** A condition method a step joins by, taking the table it leaves and the one it reaches. */
    public record JoinMethod(String className, String methodName) {
        public JoinMethod {
            Objects.requireNonNull(className, "className");
            Objects.requireNonNull(methodName, "methodName");
        }
    }

    /** One facet as stated, its column {@code null} where no column is bound, which only a refused facet has. */
    private record Stated(String name, boolean valueNullable, ColumnRef column, List<Step> steps) {}

    /** Each faceted query-root connection's facets, by producing occurrence, in the order it surfaces them. */
    public static Map<String, List<Facet>> read(StoreHandle store) {
        var tf = GRAPHITRON_OCCURRENCE_TABLE_FACETS;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var out = new LinkedHashMap<String, List<Facet>>();
        store.dsl()
            .select(tf.COORDINATE, facets(tf.GRAPH_NAME, tf.COORDINATE))
            .from(tf)
            .join(p).on(p.GRAPH_NAME.eq(tf.GRAPH_NAME), p.COORDINATE.eq(tf.COORDINATE))
            .where(tf.GRAPH_NAME.eq(store.graphName()), p.START.eq("ROOT"))
            .orderBy(tf.COORDINATE)
            .forEach(row -> out.put(row.value1(), row.value2().stream().map(stated -> {
                if (stated.column() == null) {
                    throw new IllegalStateException("Graphitron generator bug (root facets): the store states "
                        + row.value1() + " a connection whose facets are generated, and its facet " + stated.name()
                        + " no column, where a facet binding none is refused");
                }
                return new Facet(stated.name(), stated.valueNullable(), stated.column(), stated.steps());
            }).toList()));
        return out;
    }

    /**
     * The connection's facets in position order, each with the column its filter occurrence binds and
     * the steps that occurrence's path takes.
     */
    private static Field<List<Stated>> facets(Field<String> graph, Field<String> coordinate) {
        var pf = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        var fb = GRAPHITRON_FACET_BINDING;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN.as("facet_column");
        return multiset(
            select(pf.FACET_NAME, fb.VALUE_NULLABLE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                    steps(pf))
                .from(pf)
                .join(fb).on(fb.GRAPH_NAME.eq(pf.GRAPH_NAME), fb.TYPE_NAME.eq(pf.FACET_TYPE_NAME),
                    fb.FIELD_NAME.eq(pf.FACET_NAME))
                .leftJoin(oc).on(oc.GRAPH_NAME.eq(pf.GRAPH_NAME), oc.COORDINATE.eq(pf.FILTER_COORDINATE))
                .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .where(pf.GRAPH_NAME.eq(graph), pf.COORDINATE.eq(coordinate))
                .orderBy(pf.POSITION))
            .convertFrom(rs -> rs.map(r -> new Stated(r.value1(), Boolean.TRUE.equals(r.value2()),
                r.value3() == null ? null : new ColumnRef(r.value3(), r.value4(), r.value5(), r.value6()),
                r.value7())));
    }

    /**
     * The steps the facet's filter occurrence's path takes from the table its field reads, in position
     * order: the need starting on that table, one per target type the occurrence reaches.
     */
    private static Field<List<Step>> steps(GraphitronOccurrenceProducerFacet pf) {
        var pn = GRAPHITRON_PATH_NEED_TABLE;
        var js = GRAPHITRON_JOIN_PATH_STEP;
        return multiset(
            select(target(js), pairs(js),
                    methods(js))
                .from(pn)
                .join(js).on(js.GRAPH_NAME.eq(pn.GRAPH_NAME), js.COORDINATE.eq(pn.COORDINATE),
                    js.TARGET_TYPE.eq(pn.TARGET_TYPE))
                .where(pn.GRAPH_NAME.eq(pf.GRAPH_NAME), pn.COORDINATE.eq(pf.FILTER_COORDINATE))
                .orderBy(js.POSITION))
            .convertFrom(rs -> rs.map(r -> {
                if (r.value1() == null) {
                    throw new IllegalStateException("Graphitron generator bug (root facets): a facet's step reaches a"
                        + " table the catalog does not state, where a path landing on no table is refused");
                }
                return new Step(r.value1(), r.value2(), r.value3());
            }));
    }

    /**
     * The table the step reaches, as the catalog states it: its names and generated classes, its
     * primary key in key order and its columns in declaration order; {@code null} where the catalog
     * holds no such table. At most one row, the table's key.
     */
    private static Field<TableRef> target(GraphitronJoinPathStep js) {
        var t = SQL_TABLE.as("facet_step_table");
        var s = SQL_SCHEMA.as("facet_step_schema");
        var pk = SQL_PRIMARY_KEY.as("facet_step_pk");
        var cc = SQL_CONSTRAINT_COLUMN.as("facet_step_pk_column");
        var kc = SQL_COLUMN.as("facet_step_key");
        var c = SQL_COLUMN.as("facet_step_column");
        var keys = multiset(
            select(kc.COLUMN_NAME, kc.JOOQ_NAME, kc.BINDING_TYPE, kc.DATABASE_TYPE)
                .from(pk)
                .join(cc).on(cc.SOURCE_NAME.eq(pk.SOURCE_NAME), cc.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                    cc.TABLE_NAME.eq(pk.TABLE_NAME), cc.CONSTRAINT_NAME.eq(pk.CONSTRAINT_NAME))
                .join(kc).on(kc.SOURCE_NAME.eq(cc.SOURCE_NAME), kc.TABLE_SCHEMA.eq(cc.TABLE_SCHEMA),
                    kc.TABLE_NAME.eq(cc.TABLE_NAME), kc.COLUMN_NAME.eq(cc.COLUMN_NAME))
                .where(pk.SOURCE_NAME.eq(t.SOURCE_NAME), pk.TABLE_SCHEMA.eq(t.TABLE_SCHEMA),
                    pk.TABLE_NAME.eq(t.TABLE_NAME))
                .orderBy(cc.POSITION))
            .convertFrom(rs -> rs.map(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4())));
        var columns = multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(c)
                .where(c.SOURCE_NAME.eq(t.SOURCE_NAME), c.TABLE_SCHEMA.eq(t.TABLE_SCHEMA), c.TABLE_NAME.eq(t.TABLE_NAME))
                .orderBy(c.ORDINAL))
            .convertFrom(rs -> rs.map(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4())));
        return multiset(
            select(t.TABLE_NAME, t.JOOQ_NAME, t.CLASS_FQN, t.RECORD_CLASS_FQN, s.TABLES_CLASS_FQN, keys, columns)
                .from(t)
                .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
                .where(t.SOURCE_NAME.eq(js.TO_SOURCE_NAME), t.TABLE_SCHEMA.eq(js.TO_SCHEMA), t.TABLE_NAME.eq(js.TO_TABLE)))
            .convertFrom(rs -> rs.isEmpty() ? null : rs.map(r -> new TableRef(r.value1(), r.value2(), r.value3(),
                r.value4(), r.value5(), r.value6(), r.value7())).getFirst());
    }

    /** The step's column pairs in pair order, each the column of the table it leaves beside the one it reaches. */
    private static Field<List<Pair>> pairs(GraphitronJoinPathStep js) {
        var jc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var fc = SQL_COLUMN.as("facet_step_from_column");
        var tc = SQL_COLUMN.as("facet_step_to_column");
        return multiset(
            select(fc.COLUMN_NAME, fc.JOOQ_NAME, fc.BINDING_TYPE, fc.DATABASE_TYPE,
                    tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE, tc.DATABASE_TYPE)
                .from(jc)
                .join(fc).on(fc.SOURCE_NAME.eq(jc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(jc.FROM_SCHEMA),
                    fc.TABLE_NAME.eq(jc.FROM_TABLE), fc.COLUMN_NAME.eq(jc.FROM_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(jc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(jc.TO_SCHEMA),
                    tc.TABLE_NAME.eq(jc.TO_TABLE), tc.COLUMN_NAME.eq(jc.TO_COLUMN))
                .where(jc.GRAPH_NAME.eq(js.GRAPH_NAME), jc.COORDINATE.eq(js.COORDINATE),
                    jc.TARGET_TYPE.eq(js.TARGET_TYPE), jc.POSITION.eq(js.POSITION))
                .orderBy(jc.ORDINAL))
            .convertFrom(rs -> rs.map(r -> new Pair(new ColumnRef(r.value1(), r.value2(), r.value3(),
                r.value4()), new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8()))));
    }

    /** The condition methods the step joins by, each taking the table it leaves and the one it reaches. */
    private static Field<List<JoinMethod>> methods(GraphitronJoinPathStep js) {
        var jm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        return multiset(
            select(jm.METHOD_CLASS_NAME, jm.METHOD_NAME)
                .from(jm)
                .where(jm.GRAPH_NAME.eq(js.GRAPH_NAME), jm.COORDINATE.eq(js.COORDINATE),
                    jm.TARGET_TYPE.eq(js.TARGET_TYPE), jm.POSITION.eq(js.POSITION))
                .orderBy(jm.METHOD_CLASS_NAME, jm.METHOD_NAME))
            .convertFrom(rs -> rs.map(r -> new JoinMethod(r.value1(), r.value2())));
    }
}

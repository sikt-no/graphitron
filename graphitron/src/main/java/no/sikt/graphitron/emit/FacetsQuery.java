package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.ForeignKeyRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FACET_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;

/**
 * The facets each faceted connection surfaces, read off the store by producing occurrence, for the
 * launchers that still page it: an interface result's, a root the store holds back, and a child
 * connection {@link ReadAdmission} does not admit. A connection the store reads, root or child, reads
 * its facets through {@link ConnectionFacetsQuery}. Which faceted
 * connections graphitron generates facets for is the store's {@code graphitron_entry_defect} to say
 * ({@code FACETED_CONNECTION_UNSUPPORTED} and its siblings): a refused one stops the build before any
 * reader looks at it, so this reads every faceted producer and decides nothing again.
 *
 * <p>The facets of a field are its own filter arguments', so every occurrence of one field states the
 * same facets; a reader that is per field collapses them by {@link Faceted#fieldCoordinate} itself.
 */
public final class FacetsQuery {

    private FacetsQuery() {}

    /**
     * Every faceted connection, by producing occurrence: each producer the store states faceted
     * ({@code graphitron_occurrence_producer_connection.faceted}), with its facets.
     */
    public record Result(Map<String, Faceted> byOccurrence) {
        public Result {
            byOccurrence = Map.copyOf(byOccurrence);
        }

        /** No faceted connection: the answer for a caller with no store. */
        public static Result empty() {
            return new Result(Map.of());
        }
    }

    /**
     * One faceted connection-producing occurrence: its coordinate, the {@code Type.field} its element
     * is, and its facets in the order it surfaces them, or {@code null} where the store states one of
     * them no column or bucket type, which only a connection the store refuses has.
     */
    public record Faceted(String coordinate, String fieldCoordinate, List<Facet> facets) {
        public Faceted {
            facets = facets == null ? null : List.copyOf(facets);
        }
    }

    /**
     * One facet a connection surfaces, in the order it surfaces them: its name, the filter argument
     * whose input field it is, the type its values are and whether one may be null, the type its
     * buckets are, whether it reaches its column through {@code @reference}, the column its counts
     * group by, and the steps from the connection's table to the one that column is on, none where it
     * is the connection's own.
     */
    public record Facet(String name, String filterArgument, String valueType, boolean valueNullable, String bucketType,
                        boolean referenceBound, ColumnRef column, List<FacetStep> steps) {
        public Facet {
            steps = List.copyOf(steps);
        }
    }

    /**
     * One step a facet's path takes: the table it leaves and the one it reaches, the foreign key it
     * rides or the primary key it joins a row to itself on, {@code null} for a step a condition method
     * joins alone, its column pairs, and the condition method it joins by or narrows its join with,
     * {@code null} where it has none.
     */
    public record FacetStep(TableRef origin, TableRef target, ForeignKeyRef foreignKey, String primaryKey,
                            List<RootQuery.Pair> pairs, RootQuery.JoinMethod method) {
        public FacetStep {
            pairs = List.copyOf(pairs);
        }
    }

    /**
     * Each faceted connection, by occurrence, with its facets in the order it surfaces them: each
     * facet's binding, the column its filter occurrence binds where its path lands, and the steps that
     * path takes from the connection's table, the connection at the root or under another type alike.
     */
    public static Result read(StoreHandle store) {
        var pc = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        var o = GRAPHITRON_OCCURRENCE;
        var pf = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        var fo = GRAPHITRON_OCCURRENCE.as("fo");
        var fb = GRAPHITRON_FACET_BINDING;
        var gf = GRAPHITRON_FIELD;
        var cf = GRAPHITRON_CONNECTION_FACET;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var steps = facetSteps(store);
        var facets = new LinkedHashMap<String, List<Facet>>();
        var held = new java.util.HashSet<String>();
        store.dsl()
            .select(pf.COORDINATE, pf.FACET_NAME, pf.FILTER_ARGUMENT_NAME, pf.FILTER_COORDINATE, fb.VALUE_TYPE_NAME,
                fb.VALUE_NULLABLE, cf.BUCKET_TYPE_NAME, fb.REFERENCE_BOUND, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE,
                c.DATABASE_TYPE)
            .from(pf)
            .join(fo).on(fo.GRAPH_NAME.eq(pf.GRAPH_NAME), fo.COORDINATE.eq(pf.COORDINATE))
            .join(fb).on(fb.GRAPH_NAME.eq(pf.GRAPH_NAME), fb.TYPE_NAME.eq(pf.FACET_TYPE_NAME),
                fb.FIELD_NAME.eq(pf.FACET_NAME))
            .join(gf).on(gf.GRAPH_NAME.eq(fo.GRAPH_NAME), gf.COORDINATE.eq(fo.ELEMENT_COORDINATE))
            .leftJoin(cf).on(cf.GRAPH_NAME.eq(gf.GRAPH_NAME), cf.TYPE_NAME.eq(gf.TYPE_NAME),
                cf.FIELD_NAME.eq(gf.FIELD_NAME), cf.FACET_TYPE_NAME.eq(pf.FACET_TYPE_NAME),
                cf.FACET_FIELD_NAME.eq(pf.FACET_NAME))
            .leftJoin(oc).on(oc.GRAPH_NAME.eq(pf.GRAPH_NAME), oc.COORDINATE.eq(pf.FILTER_COORDINATE))
            .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .where(pf.GRAPH_NAME.eq(store.graphName()))
            .orderBy(pf.COORDINATE, pf.POSITION)
            .forEach(row -> {
                String coordinate = row.value1();
                if (row.value9() == null || row.value7() == null) {
                    held.add(coordinate);
                    return;
                }
                facets.computeIfAbsent(coordinate, k -> new ArrayList<>()).add(new Facet(row.value2(), row.value3(),
                    row.value5(), Boolean.TRUE.equals(row.value6()), row.value7(), Boolean.TRUE.equals(row.value8()),
                    new ColumnRef(row.value9(), row.value10(), row.value11(), row.value12()),
                    steps.getOrDefault(row.value4(), List.of())));
            });
        var out = new LinkedHashMap<String, Faceted>();
        store.dsl()
            .select(pc.COORDINATE, o.ELEMENT_COORDINATE)
            .from(pc)
            .join(o).on(o.GRAPH_NAME.eq(pc.GRAPH_NAME), o.COORDINATE.eq(pc.COORDINATE))
            .where(pc.GRAPH_NAME.eq(store.graphName()), pc.FACETED.isTrue())
            .orderBy(pc.COORDINATE)
            .forEach(row -> out.put(row.value1(), new Faceted(row.value1(), row.value2(),
                held.contains(row.value1()) ? null : facets.getOrDefault(row.value1(), null))));
        return new Result(out);
    }

    /**
     * The steps each facet's filter occurrence's path takes from the table its field reads, by that
     * occurrence, in step order: the tables each leaves and reaches, the foreign key it rides, written
     * or inferred, or the primary key it joins a row to itself on, its column pairs, and its condition
     * method.
     */
    private static Map<String, List<FacetStep>> facetSteps(StoreHandle store) {
        var pf = GRAPHITRON_OCCURRENCE_PRODUCER_FACET;
        var pn = GRAPHITRON_PATH_NEED_TABLE;
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var wk = GRAPHITRON_JOIN_PATH_STEP_KEY;
        var pk = GRAPHITRON_JOIN_PATH_STEP_PRIMARY_KEY;
        var jm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var k = SQL_CONSTRAINT;
        var s = SQL_SCHEMA;
        var spk = SQL_PRIMARY_KEY;
        var jc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        var keySource = wk.CONSTRAINT_SOURCE_NAME;
        var keySchema = wk.CONSTRAINT_SCHEMA;
        var keyTable = wk.CONSTRAINT_TABLE;
        var keyName = wk.CONSTRAINT_NAME;
        var out = new LinkedHashMap<String, List<FacetStep>>();
        var rows = store.dsl()
            .select(js.COORDINATE, js.TARGET_TYPE, js.POSITION, js.FROM_SOURCE_NAME, js.FROM_SCHEMA, js.FROM_TABLE,
                js.TO_SOURCE_NAME, js.TO_SCHEMA, js.TO_TABLE, keyName, k.JOOQ_NAME, s.KEYS_CLASS_FQN,
                spk.CONSTRAINT_NAME, jm.METHOD_CLASS_NAME, jm.METHOD_NAME)
            .from(pf)
            .join(pn).on(pn.GRAPH_NAME.eq(pf.GRAPH_NAME), pn.COORDINATE.eq(pf.FILTER_COORDINATE))
            .join(js).on(js.GRAPH_NAME.eq(pn.GRAPH_NAME), js.COORDINATE.eq(pn.COORDINATE),
                js.TARGET_TYPE.eq(pn.TARGET_TYPE))
            .leftJoin(wk).on(wk.GRAPH_NAME.eq(js.GRAPH_NAME), wk.COORDINATE.eq(js.COORDINATE),
                wk.TARGET_TYPE.eq(js.TARGET_TYPE), wk.POSITION.eq(js.POSITION))
            .leftJoin(k).on(k.SOURCE_NAME.eq(keySource), k.TABLE_SCHEMA.eq(keySchema), k.TABLE_NAME.eq(keyTable),
                k.CONSTRAINT_NAME.eq(keyName))
            .leftJoin(s).on(s.SOURCE_NAME.eq(k.SOURCE_NAME), s.TABLE_SCHEMA.eq(k.TABLE_SCHEMA))
            .leftJoin(pk).on(pk.GRAPH_NAME.eq(js.GRAPH_NAME), pk.COORDINATE.eq(js.COORDINATE),
                pk.TARGET_TYPE.eq(js.TARGET_TYPE), pk.POSITION.eq(js.POSITION))
            .leftJoin(spk).on(spk.SOURCE_NAME.eq(pk.TABLE_SOURCE_NAME), spk.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                spk.TABLE_NAME.eq(pk.TABLE_NAME))
            .leftJoin(jm).on(jm.GRAPH_NAME.eq(js.GRAPH_NAME), jm.COORDINATE.eq(js.COORDINATE),
                jm.TARGET_TYPE.eq(js.TARGET_TYPE), jm.POSITION.eq(js.POSITION))
            .where(pf.GRAPH_NAME.eq(store.graphName()))
            .orderBy(js.COORDINATE, js.TARGET_TYPE, js.POSITION)
            .fetch();
        for (var row : rows) {
            var pairs = store.dsl()
                .select(fc.COLUMN_NAME, fc.JOOQ_NAME, fc.BINDING_TYPE, fc.DATABASE_TYPE,
                    tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE, tc.DATABASE_TYPE)
                .from(jc)
                .join(fc).on(fc.SOURCE_NAME.eq(jc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(jc.FROM_SCHEMA),
                    fc.TABLE_NAME.eq(jc.FROM_TABLE), fc.COLUMN_NAME.eq(jc.FROM_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(jc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(jc.TO_SCHEMA),
                    tc.TABLE_NAME.eq(jc.TO_TABLE), tc.COLUMN_NAME.eq(jc.TO_COLUMN))
                .where(jc.GRAPH_NAME.eq(store.graphName()), jc.COORDINATE.eq(row.value1()),
                    jc.TARGET_TYPE.eq(row.value2()), jc.POSITION.eq(row.value3()))
                .orderBy(jc.ORDINAL)
                .fetch(r -> new RootQuery.Pair(new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                    new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8())));
            var foreignKey = row.value10() == null || row.value12() == null ? null
                : new ForeignKeyRef(row.value10(), row.value12(), row.value11());
            out.computeIfAbsent(row.value1(), x -> new ArrayList<>()).add(new FacetStep(
                RootQuery.tableRef(store, row.value4(), row.value5(), row.value6()),
                RootQuery.tableRef(store, row.value7(), row.value8(), row.value9()),
                foreignKey, row.value13(), pairs,
                row.value14() == null ? null : new RootQuery.JoinMethod(row.value14(), row.value15())));
        }
        return out;
    }
}

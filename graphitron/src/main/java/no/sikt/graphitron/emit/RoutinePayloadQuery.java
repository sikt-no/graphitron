package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.RoutineWriteQuery.Call;
import no.sikt.graphitron.emit.RoutineWriteQuery.ReRead;
import no.sikt.graphitron.emit.RoutineWriteQuery.Table;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.SQL_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

/**
 * {@link RoutinePayloadEmitter}'s query: every routine read on the query root whose result is an
 * object, the payload, with the field under it that re-reads the keys the call captured. The store
 * states two producers, and so does this query's row: the read's own ({@code ROUTINE}, its result
 * {@code OBJECT}), which calls the routine and captures the keys of the table the re-reading field's
 * fill names, matched by name out of the routine's result ({@link RoutineCaptureQuery}); and the
 * re-reading field's ({@code graphitron_occurrence_producer_lift}, read {@code COLUMNS}), which reads
 * that table's rows by those keys ({@link LiftQuery}). Nothing is re-invoked: the second statement
 * reads the table, never the routine.
 *
 * <p>Admission is those facts being present: a read has a row where the store states its call, one
 * re-reading field under it and that field's total key pairing. Whether the schema is valid is the
 * build's question, answered by the store's defects, which refuse every shape the emitter does not
 * render (several re-reading fields, a payload in a list, a field the payload holds no value for, a
 * re-read walking on past the table, a single re-reading field, a connection) before anything is
 * emitted; this query reads no defect, and an admitted read whose parts do not hold is a generator
 * bug, refused where the parts are paired.
 *
 * <p>Three statements at their grains. The read grain, each query root routine read whose result is
 * an object with its call, its result table and the one field under it filled with columns; the
 * captured pairing, {@link RoutineCaptureQuery}'s, at the grain of one key column; and the routine's
 * parameters with the store's fills for them, {@link RoutineArgumentQuery}'s.
 */
public final class RoutinePayloadQuery {

    private RoutinePayloadQuery() {}

    /**
     * One admitted read: the query root field calling the routine, the payload type it returns, its
     * call, and the field under it re-reading the captured keys, by its occurrence coordinate.
     */
    public record Row(String typeName, String fieldName, String payloadType, Call call,
                      String reReadCoordinate, ReRead reRead) {
        public Row {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(payloadType, "payloadType");
            Objects.requireNonNull(call, "call");
            Objects.requireNonNull(reReadCoordinate, "reReadCoordinate");
            Objects.requireNonNull(reRead, "reRead");
        }

        /** The read's coordinate: its type and field. */
        public String coordinate() {
            return typeName + "." + fieldName;
        }
    }

    /**
     * Every admitted read, keyed by its coordinate, and beside each its frame from {@link FrameQuery},
     * its connection and the re-reading field's from {@link ConnectionQuery} where the store states
     * them, the re-reading field's lift from {@link LiftQuery}, the graph's node id decodes, which an
     * argument's decode is resolved against, the types whose projection reads the session, and the
     * Java type the graph's tenant columns agree on, where a routed key is built.
     */
    public record Rows(List<Row> rows, Map<String, FrameQuery.Row> frames,
                       Map<String, ConnectionQuery.Row> connections, Map<String, LiftQuery.Row> lifts,
                       Optional<NodeIdDecodeQuery> decodes, Set<String> sessionProjections,
                       Optional<String> tenantType) {

        public Rows {
            rows = List.copyOf(rows);
            frames = Map.copyOf(frames);
            connections = Map.copyOf(connections);
            lifts = Map.copyOf(lifts);
            Objects.requireNonNull(decodes, "decodes");
            sessionProjections = Set.copyOf(sessionProjections);
            Objects.requireNonNull(tenantType, "tenantType");
        }

        /** No rows: a graph with no such read, or a run with no store. */
        public static Rows empty() {
            return new Rows(List.of(), Map.of(), Map.of(), Map.of(), Optional.empty(), Set.of(), Optional.empty());
        }

        /**
         * These rows with each one's frame, connections and lift out of the graph's, the rest dropped.
         * A read is a root occurrence, which {@link FrameQuery} frames by construction, and its
         * re-reading field is a {@link LiftQuery} row by the same facts admission reads, so a row with
         * either missing is drift between the queries.
         */
        public Rows framed(List<FrameQuery.Row> graphFrames, Map<String, ConnectionQuery.Row> graphConnections,
                           List<LiftQuery.Row> graphLifts, NodeIdDecodeQuery graphDecodes,
                           Set<String> graphSessionProjections, Optional<String> graphTenantType) {
            var byFrame = new LinkedHashMap<String, FrameQuery.Row>();
            graphFrames.forEach(f -> byFrame.put(f.coordinate(), f));
            var byLift = new LinkedHashMap<String, LiftQuery.Row>();
            graphLifts.forEach(l -> byLift.put(l.coordinate(), l));
            var ownFrames = new LinkedHashMap<String, FrameQuery.Row>();
            var ownConnections = new LinkedHashMap<String, ConnectionQuery.Row>();
            var ownLifts = new LinkedHashMap<String, LiftQuery.Row>();
            for (var r : rows) {
                var frame = byFrame.get(r.coordinate());
                if (frame == null) {
                    throw new IllegalStateException("Graphitron generator bug (routine payload frame): "
                        + r.coordinate() + " has a routine payload row and no frame; the two queries have drifted");
                }
                ownFrames.put(r.coordinate(), frame);
                var lift = byLift.get(r.reReadCoordinate());
                if (lift == null) {
                    throw new IllegalStateException("Graphitron generator bug (routine payload lift): "
                        + r.reReadCoordinate() + " re-reads a routine payload and has no lift; the two"
                        + " queries have drifted");
                }
                ownLifts.put(r.reReadCoordinate(), lift);
                for (var coordinate : List.of(r.coordinate(), r.reReadCoordinate())) {
                    var connection = graphConnections.get(coordinate);
                    if (connection != null) {
                        ownConnections.put(coordinate, connection);
                    }
                }
            }
            return new Rows(rows, ownFrames, ownConnections, ownLifts, Optional.of(graphDecodes),
                graphSessionProjections, graphTenantType);
        }

        /** The row of the read at {@code typeName.fieldName}, empty where it is none. */
        public Optional<Row> readAt(String typeName, String fieldName) {
            return rows.stream()
                .filter(r -> r.typeName().equals(typeName) && r.fieldName().equals(fieldName))
                .findFirst();
        }

        /**
         * The rows whose re-reading field is {@code typeName.fieldName}, a field of a payload type: one
         * per read returning it.
         */
        public List<Row> reReadsAt(String typeName, String fieldName) {
            return rows.stream()
                .filter(r -> r.payloadType().equals(typeName) && r.reRead().fieldName().equals(fieldName))
                .toList();
        }

        /**
         * The payload types a read returns, each with its re-reading fields, in name order: the fields
         * these rows' fetchers are.
         */
        public Map<String, List<String>> payloadFields() {
            var out = new java.util.TreeMap<String, java.util.TreeSet<String>>();
            rows.forEach(r -> out.computeIfAbsent(r.payloadType(), k -> new java.util.TreeSet<>())
                .add(r.reRead().fieldName()));
            var copy = new LinkedHashMap<String, List<String>>();
            out.forEach((type, fields) -> copy.put(type, List.copyOf(fields)));
            return copy;
        }

        public FrameQuery.Row frameFor(Row row) {
            return Optional.ofNullable(frames.get(row.coordinate())).orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug (routine payload frame): " + row.coordinate()
                + "'s rows were read with no frame beside them"));
        }

        public LiftQuery.Row liftFor(Row row) {
            return Optional.ofNullable(lifts.get(row.reReadCoordinate())).orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug (routine payload lift): " + row.reReadCoordinate()
                + "'s rows were read with no lift beside them"));
        }

        /** The read's connection, empty where the store states none. */
        public Optional<ConnectionQuery.Row> connectionFor(Row row) {
            return Optional.ofNullable(connections.get(row.coordinate()));
        }

        /** The re-reading field's connection, empty where the store states none. */
        public Optional<ConnectionQuery.Row> reReadConnectionFor(Row row) {
            return Optional.ofNullable(connections.get(row.reReadCoordinate()));
        }

        /** Whether {@code typeName}'s projection reads the session, so a lift onto it hands over the connection. */
        public boolean projectsWithSession(String typeName) {
            return sessionProjections.contains(typeName);
        }

        /** The decode of {@code argument}'s node id, as {@link RoutineArgumentQuery#decodeFor} resolves it. */
        public NodeIdDecodeQuery.Decode decodeFor(Row row, RoutineArgumentQuery.Argument argument) {
            var graphDecodes = decodes.orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug (routine payload decode): " + row.coordinate() + " decodes a node id"
                + " and its rows were read with no decodes beside them"));
            return RoutineArgumentQuery.decodeFor(graphDecodes, row.coordinate(), argument);
        }
    }

    /** One read as the read-grain statement states it, before its pairing and arguments are paired in. */
    private record Read(String coordinate, String typeName, String fieldName, String payloadType,
                        String routinesClassName, String methodName, Table resultTable,
                        String reReadCoordinate, String reReadField, boolean reReadList, Table reReadTable) {}

    /** Reads every admitted read of the graph, in coordinate order. */
    public static Rows read(StoreHandle store) {
        var reads = reads(store);
        // A read with several re-reading fields is refused, ROUTINE_READ_SEVERAL_RE_READS_UNSUPPORTED;
        // the statement admits only the reads with one.
        var pairs = RoutineCaptureQuery.pairs(store, reads.stream().map(Read::reReadCoordinate).toList());
        var arguments = RoutineArgumentQuery.read(store, reads.stream().map(Read::coordinate).toList());
        var rows = new ArrayList<Row>();
        for (var r : reads) {
            var captured = pairs.get(r.reReadCoordinate());
            if (captured == null) {
                throw new IllegalStateException("Graphitron generator bug (routine payload capture): "
                    + r.reReadCoordinate() + " re-reads the keys of " + r.reReadTable().sqlName()
                    + " out of the routine " + r.coordinate() + " calls, whose result names no total key of it;"
                    + " a re-read with no route to its table is refused as NO_ROUTE_TO_TARGET");
            }
            rows.add(new Row(r.typeName(), r.fieldName(), r.payloadType(),
                new Call(r.routinesClassName(), r.methodName(), r.resultTable(),
                    arguments.getOrDefault(r.coordinate(), List.of())),
                r.reReadCoordinate(),
                new ReRead(r.reReadField(), r.reReadTable(), r.reReadList(), captured)));
        }
        return new Rows(rows, Map.of(), Map.of(), Map.of(), Optional.empty(), Set.of(), Optional.empty());
    }

    /**
     * The read grain: each routine read on the query root whose result is an object and which has
     * exactly one field under it filled with columns, with its call surface, the routine's result
     * table, and that field with the table its fill names. The call surface and the tables are inner
     * joins: a read missing one states no call to render.
     */
    private static List<Read> reads(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ro = GRAPHQL_ROOT_OPERATION;
        var res = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var pr = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        var sr = SQL_ROUTINE;
        var rt = SQL_TABLE.as("routine_result");
        var rs = SQL_SCHEMA.as("routine_schema");
        var co = GRAPHITRON_OCCURRENCE.as("re_reading");
        var cf = GRAPHITRON_FIELD.as("re_reading_field");
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var kr2 = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT.as("other_re_read");
        var co2 = GRAPHITRON_OCCURRENCE.as("other_re_reading");
        var kt = SQL_TABLE.as("re_read_table");
        var ks = SQL_SCHEMA.as("re_read_schema");
        return store.dsl()
            .select(p.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, cf.TYPE_NAME,
                sr.ROUTINES_CLASS_FQN, sr.ROUTINES_METHOD_NAME,
                rt.TABLE_NAME, rt.JOOQ_NAME, rt.CLASS_FQN, rs.TABLES_CLASS_FQN,
                co.COORDINATE, cf.FIELD_NAME, cf.IS_LIST,
                kt.TABLE_NAME, kt.JOOQ_NAME, kt.CLASS_FQN, ks.TABLES_CLASS_FQN)
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ro).on(ro.GRAPH_NAME.eq(f.GRAPH_NAME), ro.TYPE_NAME.eq(f.TYPE_NAME), ro.OPERATION.eq("QUERY"))
            .join(res).on(res.GRAPH_NAME.eq(p.GRAPH_NAME), res.COORDINATE.eq(p.COORDINATE), res.SHAPE.eq("OBJECT"))
            .join(pr).on(pr.GRAPH_NAME.eq(p.GRAPH_NAME), pr.COORDINATE.eq(p.COORDINATE))
            .join(sr).on(sr.SOURCE_NAME.eq(pr.ROUTINE_SOURCE_NAME), sr.TABLE_SCHEMA.eq(pr.TABLE_SCHEMA),
                sr.ROUTINE_NAME.eq(pr.ROUTINE_NAME), sr.ROUTINES_CLASS_FQN.isNotNull())
            .join(rt).on(rt.SOURCE_NAME.eq(sr.SOURCE_NAME), rt.TABLE_SCHEMA.eq(sr.TABLE_SCHEMA),
                rt.TABLE_NAME.eq(sr.ROUTINE_NAME))
            .join(rs).on(rs.SOURCE_NAME.eq(rt.SOURCE_NAME), rs.TABLE_SCHEMA.eq(rt.TABLE_SCHEMA))
            .join(co).on(co.GRAPH_NAME.eq(p.GRAPH_NAME), co.PARENT_COORDINATE.eq(p.COORDINATE), co.KIND.eq("FIELD"))
            .join(kr).on(kr.GRAPH_NAME.eq(co.GRAPH_NAME), kr.COORDINATE.eq(co.COORDINATE), kr.READ.eq("COLUMNS"))
            .join(cf).on(cf.GRAPH_NAME.eq(co.GRAPH_NAME), cf.COORDINATE.eq(co.ELEMENT_COORDINATE))
            .join(kt).on(kt.SOURCE_NAME.eq(kr.KEY_SOURCE_NAME), kt.TABLE_SCHEMA.eq(kr.KEY_SCHEMA),
                kt.TABLE_NAME.eq(kr.KEY_TABLE))
            .join(ks).on(ks.SOURCE_NAME.eq(kt.SOURCE_NAME), ks.TABLE_SCHEMA.eq(kt.TABLE_SCHEMA))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("ROUTINE"), p.START.eq("ROOT"),
                org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(co2)
                    .join(kr2).on(kr2.GRAPH_NAME.eq(co2.GRAPH_NAME), kr2.COORDINATE.eq(co2.COORDINATE),
                        kr2.READ.eq("COLUMNS"))
                    .where(co2.GRAPH_NAME.eq(p.GRAPH_NAME), co2.PARENT_COORDINATE.eq(p.COORDINATE),
                        co2.KIND.eq("FIELD"), co2.COORDINATE.ne(co.COORDINATE))))
            .orderBy(p.COORDINATE)
            .fetch(r -> new Read(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                new Table(r.value7(), r.value8(), r.value9(), r.value10()),
                r.value11(), r.value12(), Boolean.TRUE.equals(r.value13()),
                new Table(r.value14(), r.value15(), r.value16(), r.value17())));
    }
}

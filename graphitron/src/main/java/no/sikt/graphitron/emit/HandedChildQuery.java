package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERRORS_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLE_SHAPED_TYPE;

/**
 * {@link HandedChildEmitter}'s query: every field of an object a root producer hands its records to,
 * where the producer is an insert, an update, a delete or a routine, the object's type binds no table,
 * and the field reads what it was handed: a lift off the records ({@link LiftQuery#children}), the
 * node id of each record ({@code graphitron_occurrence_node_id_type}), or the errors the producer
 * claimed ({@code graphitron_errors_field}). One row per occurrence: a type several producers return
 * has a row for each, and the field's fetcher picks the one it is reached through.
 *
 * <p>Each occurrence carries the connection the store states for it ({@link ConnectionQuery}), which
 * is the child's own and never the producer's: a field reading a table that lies in no tenant's scope
 * runs on the key with an empty tenant part though the producer was routed.
 */
public final class HandedChildQuery {

    private HandedChildQuery() {}

    /** The producer kinds whose objects the store renders the fields of. */
    static final Set<String> KINDS = Set.of("INSERT", "UPDATE", "DELETE", "ROUTINE");

    /** What one occurrence of a handed field reads. */
    public sealed interface Read {
        /** Lifts the records along the occurrence's path, onto the table its target binds. */
        record Lift(LiftQuery.Row lift) implements Read {
            public Lift {
                Objects.requireNonNull(lift, "lift");
            }
        }

        /** Encodes each record's node id: the id of a {@code node}, a list of them where {@code list}. */
        record Id(NodeIdEncoderQuery.Node node, boolean list) implements Read {
            public Id {
                Objects.requireNonNull(node, "node");
            }
        }

        /** The errors the producer claimed into the object, read off its outcome. */
        record Errors() implements Read {}
    }

    /**
     * One occurrence: its coordinate, the type and field it is of, whether the field is a non-null
     * list, what it reads and the connection the store states for it, empty where it states none.
     */
    public record Occurrence(String coordinate, String typeName, String fieldName, boolean nonNullList,
                             Read read, Optional<ConnectionQuery.Row> connection) {
        public Occurrence {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(read, "read");
            Objects.requireNonNull(connection, "connection");
        }
    }

    /** Every occurrence, in coordinate order, and the types whose projection reads the session. */
    public record Rows(List<Occurrence> occurrences, Set<String> sessionProjections) {
        public Rows {
            occurrences = List.copyOf(occurrences);
            sessionProjections = Set.copyOf(sessionProjections);
        }

        /** No rows: a graph with no such object, or a run with no store. */
        public static Rows empty() {
            return new Rows(List.of(), Set.of());
        }

        /**
         * The types the occurrences are of, each with its fields in name order, and each field with its
         * occurrences in coordinate order.
         */
        public Map<String, Map<String, List<Occurrence>>> byType() {
            var out = new TreeMap<String, Map<String, List<Occurrence>>>();
            occurrences.forEach(o -> out.computeIfAbsent(o.typeName(), k -> new TreeMap<>())
                .computeIfAbsent(o.fieldName(), k -> new ArrayList<>()).add(o));
            return out;
        }

        /** The types the occurrences are of, each with its fields in name order. */
        public Map<String, List<String>> fields() {
            var out = new LinkedHashMap<String, List<String>>();
            byType().forEach((type, fields) -> out.put(type, List.copyOf(fields.keySet())));
            return out;
        }

        /** Whether {@code typeName}'s projection reads the session, so a lift onto it hands over the connection. */
        public boolean projectsWithSession(String typeName) {
            return sessionProjections.contains(typeName);
        }
    }

    /** One occurrence as the statement states it, before its lift, node and connection are paired in. */
    private record Field(String coordinate, String typeName, String fieldName, boolean list,
                         boolean nonNullList, boolean lifted, String nodeType, boolean errors) {}

    /** Reads every occurrence of the graph. */
    public static Rows read(StoreHandle store) {
        var fields = fields(store);
        if (fields.isEmpty()) {
            return Rows.empty();
        }
        var lifts = new HashMap<String, LiftQuery.Row>();
        LiftQuery.children(store).forEach(l -> lifts.put(l.coordinate(), l));
        var nodes = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(n -> nodes.put(n.typeName(), n));
        var connections = ConnectionQuery.read(store);
        var out = new ArrayList<Occurrence>();
        for (var f : fields) {
            Read read;
            if (f.errors()) {
                read = new Read.Errors();
            } else if (f.lifted()) {
                var lift = lifts.get(f.coordinate());
                if (lift == null) {
                    throw new IllegalStateException("Graphitron generator bug (handed child): the store states "
                        + f.coordinate() + " a lift off the records its producer handed, which LiftQuery does"
                        + " not read; the two statements have drifted");
                }
                read = new Read.Lift(lift);
            } else {
                var node = nodes.get(f.nodeType());
                if (node == null) {
                    throw new IllegalStateException("Graphitron generator bug (handed child): " + f.coordinate()
                        + " encodes the node id of " + f.nodeType() + ", whose encoder the store states no inputs for");
                }
                read = new Read.Id(node, f.list());
            }
            out.add(new Occurrence(f.coordinate(), f.typeName(), f.fieldName(), f.nonNullList(), read,
                Optional.ofNullable(connections.get(f.coordinate()))));
        }
        return new Rows(out, ProjectionSessionQuery.read(store));
    }

    /**
     * The occurrence grain: each field under a root producer of {@link #KINDS} on a type bound to no
     * table, which a lift reads, a node id is encoded for, or the producer's errors are claimed into.
     */
    private static List<Field> fields(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var pp = GRAPHITRON_OCCURRENCE_PRODUCER;
        var f = GRAPHITRON_FIELD;
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
        var e = GRAPHITRON_ERRORS_FIELD;
        var dt = GRAPHITRON_TABLE_SHAPED_TYPE;
        var lifted = org.jooq.impl.DSL.exists(org.jooq.impl.DSL.selectOne().from(kr)
            .where(kr.GRAPH_NAME.eq(o.GRAPH_NAME), kr.COORDINATE.eq(o.COORDINATE), kr.READ.eq("COLUMNS")));
        return store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.IS_LIST, f.NON_NULL, org.jooq.impl.DSL.field(lifted),
                n.NODE_TYPE_NAME, e.FIELD_NAME)
            .from(o)
            .join(pp).on(pp.GRAPH_NAME.eq(o.GRAPH_NAME), pp.COORDINATE.eq(o.PARENT_COORDINATE),
                pp.START.eq("ROOT"), pp.KIND.in(KINDS))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(n).on(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE))
            .leftJoin(e).on(e.GRAPH_NAME.eq(f.GRAPH_NAME), e.TYPE_NAME.eq(f.TYPE_NAME), e.FIELD_NAME.eq(f.FIELD_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"),
                org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(dt)
                    .where(dt.GRAPH_NAME.eq(f.GRAPH_NAME), dt.TYPE_NAME.eq(f.TYPE_NAME))),
                lifted.or(n.NODE_TYPE_NAME.isNotNull()).or(e.FIELD_NAME.isNotNull()))
            .orderBy(o.COORDINATE)
            .fetch(r -> new Field(r.value1(), r.value2(), r.value3(), Boolean.TRUE.equals(r.value4()),
                Boolean.TRUE.equals(r.value4()) && Boolean.TRUE.equals(r.value5()), Boolean.TRUE.equals(r.value6()),
                r.value7(), r.value8() != null));
    }
}

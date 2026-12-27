package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Record1;

import java.util.ArrayList;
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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLE_SHAPED_TYPE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link HandedChildEmitter}'s query: every field of an object a producer hands its value to, where
 * the object's type binds no table, that reads what it was handed without a query: the node id of
 * each record ({@code graphitron_occurrence_node_id_type}), or the errors the producer claimed
 * ({@code graphitron_errors_field}). One row per occurrence: a type several producers return has a row
 * for each, and the field's fetcher picks the one it is reached through. A field of such an object
 * reading rows by the records' keys is a child load ({@link ChildLoadQuery}), whatever producer
 * handed the records.
 */
public final class HandedChildQuery {

    private HandedChildQuery() {}

    /** What one occurrence of a handed field reads. */
    public sealed interface Read {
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
     * list, and what it reads.
     */
    public record Occurrence(String coordinate, String typeName, String fieldName, boolean nonNullList,
                             Read read) {
        public Occurrence {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(read, "read");
        }
    }

    /** Every occurrence, in coordinate order. */
    public record Rows(List<Occurrence> occurrences) {
        public Rows {
            occurrences = List.copyOf(occurrences);
        }

        /** No rows: a graph with no such object, or a run with no store. */
        public static Rows empty() {
            return new Rows(List.of());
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

        /** The occurrences of {@code typeName}'s field {@code fieldName}, in coordinate order; empty where none. */
        public List<Occurrence> at(String typeName, String fieldName) {
            return byType().getOrDefault(typeName, Map.of()).getOrDefault(fieldName, List.of());
        }

        /** The types the occurrences are of, each with its fields in name order. */
        public Map<String, List<String>> fields() {
            var out = new LinkedHashMap<String, List<String>>();
            byType().forEach((type, fields) -> out.put(type, List.copyOf(fields.keySet())));
            return out;
        }
    }

    /** One occurrence as the statement states it, before its node is paired in. */
    private record Field(String coordinate, String typeName, String fieldName, boolean list,
                         boolean nonNullList, List<String> nodeTypes, boolean errors) {}

    /** Reads every occurrence of the graph. */
    public static Rows read(StoreHandle store) {
        var fields = fields(store);
        if (fields.isEmpty()) {
            return Rows.empty();
        }
        var nodes = new java.util.HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(n -> nodes.put(n.typeName(), n));
        var out = new ArrayList<Occurrence>();
        for (var f : fields) {
            Read read;
            if (f.errors()) {
                read = new Read.Errors();
            } else {
                // An id of several nodes is a container's, which an output field has nothing to encode
                // from: the store refuses it as NODE_ID_CONTAINER_NOT_AT_A_SLOT at the @nodeId.
                if (f.nodeTypes().size() != 1) {
                    throw new IllegalStateException("Graphitron generator bug (handed child): " + f.coordinate()
                        + " encodes the node id of " + f.nodeTypes() + ", not of one node, and no defect stopped it");
                }
                var nodeType = f.nodeTypes().get(0);
                var node = nodes.get(nodeType);
                if (node == null) {
                    throw new IllegalStateException("Graphitron generator bug (handed child): " + f.coordinate()
                        + " encodes the node id of " + nodeType + ", whose encoder the store states no inputs for");
                }
                read = new Read.Id(node, f.list());
            }
            out.add(new Occurrence(f.coordinate(), f.typeName(), f.fieldName(), f.nonNullList(), read));
        }
        return new Rows(out);
    }

    /**
     * The occurrence grain: each field of a producer's value on a type bound to no table, which the
     * producer's errors are claimed into, or which encodes the node id of the records it was handed,
     * with the nodes the id occurrence's own decisions name ({@code graphitron_occurrence_node_id_type_over_table}).
     * An id is the records' own where a node it names is over the records' table; one over another
     * table is no read of what was handed.
     */
    private static List<Field> fields(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var pp = GRAPHITRON_OCCURRENCE_PRODUCER;
        var f = GRAPHITRON_FIELD;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var e = GRAPHITRON_ERRORS_FIELD;
        var dt = GRAPHITRON_TABLE_SHAPED_TYPE;
        var nodeTypes = multiset(select(n.NODE_TYPE_NAME).from(n)
                .where(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE))
                .orderBy(n.NODE_TYPE_NAME))
            .convertFrom(r -> r.map(Record1::value1));
        return store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.IS_LIST, f.NON_NULL, nodeTypes, e.FIELD_NAME)
            .from(o)
            // The object is a producer's value: its parent occurrence is the producer.
            .join(pp).on(pp.GRAPH_NAME.eq(o.GRAPH_NAME), pp.COORDINATE.eq(o.PARENT_COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(e).on(e.GRAPH_NAME.eq(f.GRAPH_NAME), e.TYPE_NAME.eq(f.TYPE_NAME), e.FIELD_NAME.eq(f.FIELD_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"),
                notExists(selectOne().from(dt)
                    .where(dt.GRAPH_NAME.eq(f.GRAPH_NAME), dt.TYPE_NAME.eq(f.TYPE_NAME))),
                exists(selectOne().from(n).join(st).on(st.GRAPH_NAME.eq(n.GRAPH_NAME), st.COORDINATE.eq(n.COORDINATE),
                        st.TABLE_SOURCE_NAME.eq(n.TABLE_SOURCE_NAME), st.TABLE_SCHEMA.eq(n.TABLE_SCHEMA),
                        st.TABLE_NAME.eq(n.TABLE_NAME))
                    .where(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE)))
                    .or(e.FIELD_NAME.isNotNull()))
            .orderBy(o.COORDINATE)
            .fetch(r -> new Field(r.value1(), r.value2(), r.value3(), Boolean.TRUE.equals(r.value4()),
                Boolean.TRUE.equals(r.value4()) && Boolean.TRUE.equals(r.value5()), r.value6(), r.value7() != null));
    }
}

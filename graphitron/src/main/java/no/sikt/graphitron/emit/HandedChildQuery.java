package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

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
                         boolean nonNullList, String nodeType, boolean errors) {}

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
                var node = nodes.get(f.nodeType());
                if (node == null) {
                    throw new IllegalStateException("Graphitron generator bug (handed child): " + f.coordinate()
                        + " encodes the node id of " + f.nodeType() + ", whose encoder the store states no inputs for");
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
     * the node being the one the records' table is the table of, where that table is one node's.
     */
    private static List<Field> fields(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var pp = GRAPHITRON_OCCURRENCE_PRODUCER;
        var f = GRAPHITRON_FIELD;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var other = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE.as("other_node_type");
        var e = GRAPHITRON_ERRORS_FIELD;
        var dt = GRAPHITRON_TABLE_SHAPED_TYPE;
        return store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.IS_LIST, f.NON_NULL, n.NODE_TYPE_NAME, e.FIELD_NAME)
            .from(o)
            // The object is a producer's value: its parent occurrence is the producer.
            .join(pp).on(pp.GRAPH_NAME.eq(o.GRAPH_NAME), pp.COORDINATE.eq(o.PARENT_COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            // The records the field reads are rows of a table, the node being the one that table is of.
            .leftJoin(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE))
            .leftJoin(n).on(n.GRAPH_NAME.eq(st.GRAPH_NAME), n.COORDINATE.eq(st.COORDINATE),
                n.TABLE_SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), n.TABLE_SCHEMA.eq(st.TABLE_SCHEMA),
                n.TABLE_NAME.eq(st.TABLE_NAME),
                // A table several of the id's nodes share tells no record's node by itself.
                org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(other)
                    .where(other.GRAPH_NAME.eq(n.GRAPH_NAME), other.COORDINATE.eq(n.COORDINATE),
                        other.TABLE_SOURCE_NAME.eq(n.TABLE_SOURCE_NAME), other.TABLE_SCHEMA.eq(n.TABLE_SCHEMA),
                        other.TABLE_NAME.eq(n.TABLE_NAME), other.NODE_TYPE_NAME.ne(n.NODE_TYPE_NAME))))
            .leftJoin(e).on(e.GRAPH_NAME.eq(f.GRAPH_NAME), e.TYPE_NAME.eq(f.TYPE_NAME), e.FIELD_NAME.eq(f.FIELD_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"),
                org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(dt)
                    .where(dt.GRAPH_NAME.eq(f.GRAPH_NAME), dt.TYPE_NAME.eq(f.TYPE_NAME))),
                n.NODE_TYPE_NAME.isNotNull().or(e.FIELD_NAME.isNotNull()))
            .orderBy(o.COORDINATE)
            .fetch(r -> new Field(r.value1(), r.value2(), r.value3(), Boolean.TRUE.equals(r.value4()),
                Boolean.TRUE.equals(r.value4()) && Boolean.TRUE.equals(r.value5()), r.value6(), r.value7() != null));
    }
}

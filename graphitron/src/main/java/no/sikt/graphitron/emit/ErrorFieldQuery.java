package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link ErrorTypeEmitter}'s query: every {@code @error} type's fields, but those a {@code @construct} builds, with where each one's value comes from. {@code path} and
 * {@code message} are the emitter's own to answer. Any other field is a property of the matched error,
 * by the name the field reads by ({@code graphitron_field.bound_name}), its value a node's key where
 * the field claims a node id ({@code graphitron_binding_claim}); that every handler's class has a
 * getter fitting it is {@code ERROR_FIELD_UNREADABLE}'s to judge.
 *
 * <p>Cost: one statement, one row per field, and the node encoders'.
 */
public final class ErrorFieldQuery {

    private ErrorFieldQuery() {}

    /** Where a field's value comes from. */
    public sealed interface Value {
        /** Answered by the emitter itself: the field is {@code path} or {@code message}. */
        record Synthesised() implements Value {}

        /** The error's property {@code name}. */
        record Property(String name) implements Value {
            public Property {
                Objects.requireNonNull(name, "name");
            }
        }

        /** The id of {@code node} whose one key column the error's property {@code name} holds. */
        record Id(String name, NodeIdEncoderQuery.Node node) implements Value {
            public Id {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(node, "node");
            }
        }
    }

    /** One field of an {@code @error} type. */
    public record Field(String fieldName, Value value) {
        public Field {
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(value, "value");
        }
    }

    /** {@code @error} types by name, each with its fields in declaration order. */
    public record Rows(SortedMap<String, List<Field>> byType) {
        public Rows {
            var copy = new TreeMap<String, List<Field>>();
            byType.forEach((type, fields) -> copy.put(type, List.copyOf(fields)));
            byType = Collections.unmodifiableSortedMap(copy);
        }

        /** The rows of {@code types}: those the run writes a fetchers class for. */
        public Rows of(Set<String> types) {
            var kept = new TreeMap<>(byType);
            kept.keySet().retainAll(types);
            return new Rows(kept);
        }

        public static Rows none() {
            return new Rows(new TreeMap<>());
        }
    }

    /** Reads every {@code @error} type of the graph. */
    public static Rows read(StoreHandle store) {
        var da = GRAPHQL_DIRECTIVE_APPLICATION;
        var f = GRAPHITRON_FIELD;
        var id = GRAPHITRON_BINDING_CLAIM.as("id");
        var construct = GRAPHITRON_BINDING_CLAIM.as("construct");
        var nodes = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(node -> nodes.put(node.typeName(), node));
        var byType = new TreeMap<String, List<Field>>();
        store.dsl()
            .select(f.TYPE_NAME, f.FIELD_NAME, f.BOUND_NAME, id.NAMED)
            .from(da)
            .join(f).on(f.GRAPH_NAME.eq(da.GRAPH_NAME), f.TYPE_NAME.eq(da.COORDINATE))
            .leftJoin(id).on(id.GRAPH_NAME.eq(f.GRAPH_NAME), id.COORDINATE.eq(f.COORDINATE), id.KIND.eq("NODE_ID"))
            .where(da.GRAPH_NAME.eq(store.graphName()), da.DIRECTIVE_NAME.eq("error"),
                notExists(selectOne().from(construct)
                    .where(construct.GRAPH_NAME.eq(f.GRAPH_NAME), construct.COORDINATE.eq(f.COORDINATE),
                        construct.KIND.eq("CONSTRUCT"))))
            .orderBy(f.TYPE_NAME, f.ORDINAL)
            .forEach(r -> byType.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new Field(r.value2(), value(r.value1(), r.value2(), r.value3(), r.value4(), nodes))));
        return new Rows(byType);
    }

    private static Value value(String typeName, String fieldName, String boundName, String nodeType,
                               Map<String, NodeIdEncoderQuery.Node> nodes) {
        if (fieldName.equals("path") || fieldName.equals("message")) {
            return new Value.Synthesised();
        }
        if (nodeType == null) {
            return new Value.Property(boundName);
        }
        return new Value.Id(boundName, Objects.requireNonNull(nodes.get(nodeType), () -> typeName + "." + fieldName
            + " encodes the node id of " + nodeType + ", whose encoder the store states no inputs for"));
    }
}

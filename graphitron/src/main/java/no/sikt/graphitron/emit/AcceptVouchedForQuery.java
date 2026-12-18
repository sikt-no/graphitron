package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ACCEPT_SHAPE;

/**
 * The shape each of a graph's {@code @accept} types vouches for: each vouched-for field by name, with the
 * Java type of the column it reads at its type's table, in the type's own {@code vouchesFor} order, as
 * {@code graphitron_accept_shape} states it. Empty in a graph that accepts nothing.
 *
 * <p>Rows are in store terms: the field's name and the column's binding type as the catalog states it;
 * {@link ConnectionKeyShape#read} maps them to the components of each accepting type's arm of the
 * generated {@code ConnectionKey}.
 */
public final class AcceptVouchedForQuery {

    private AcceptVouchedForQuery() {}

    /** One vouched-for field: its name and the fully qualified Java type of the column it reads. */
    public record Field(String fieldName, String bindingType) {
        public Field {
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(bindingType, "bindingType");
        }
    }

    /**
     * Each accepting type's vouched-for fields in its own {@code vouchesFor} order, by type name in name
     * order, or none where the graph accepts nothing. A graph reaching an emitter has no vouched-for field
     * reading no column, which is refused upstream, so a {@code null} binding type fails {@link Field}'s
     * check loudly rather than dropping the field.
     */
    public static Map<String, List<Field>> read(StoreHandle store) {
        var s = GRAPHITRON_ACCEPT_SHAPE;
        var out = new LinkedHashMap<String, List<Field>>();
        store.dsl()
            .select(s.TYPE_NAME, s.FIELD_NAME, s.BINDING_TYPE)
            .from(s)
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .orderBy(s.TYPE_NAME, s.POSITION)
            .forEach(r -> out.computeIfAbsent(r.value1(), t -> new java.util.ArrayList<>())
                .add(new Field(r.value2(), r.value3())));
        out.replaceAll((type, fields) -> List.copyOf(fields));
        return out;
    }
}

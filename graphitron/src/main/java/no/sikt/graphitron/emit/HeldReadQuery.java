package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_READER;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link HeldReadEmitter}'s query: every field read off the object its parent holds, by the member
 * {@code graphitron_occurrence_binding_value} states, or the object itself where it passes through.
 * One row per occurrence.
 *
 * <p>A field of a type also held as a row has none here, {@code graphitron_reader} stating one read
 * for a type of one shape, and nor has one with arguments: a getter may take them, which is no read
 * slot, so the no-argument member the store states may not be the one it reads. A {@code @construct}
 * field has none, its value built off the object by {@link ConstructEmission}'s emitters. A field
 * reading records by their keys is a child load ({@link ChildLoadQuery}) and one reading the records
 * themselves a handed child
 * ({@link HandedChildQuery}).
 */
public final class HeldReadQuery {

    private HeldReadQuery() {}

    /** What an occurrence's value is of the object its parent holds. */
    public sealed interface Value {
        /** What the method {@code method} of the class {@code className} returns. */
        record Member(String className, String method) implements Value {
            public Member {
                Objects.requireNonNull(className, "className");
                Objects.requireNonNull(method, "method");
            }
        }

        /** The object itself. */
        record Itself() implements Value {}
    }

    /**
     * One occurrence: its coordinate, the type and field it is of, its value, whether its parent is an
     * outcome, the object a success of it, and whether the field is a non-null list, which answers empty
     * rather than null where there is no object.
     */
    public record Occurrence(String coordinate, String typeName, String fieldName, Value value,
                             boolean outcome, boolean nonNullList) {
        public Occurrence {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(value, "value");
        }
    }

    /** Every occurrence, by its type and then its field, each field's in coordinate order. */
    public record Rows(Map<String, Map<String, List<Occurrence>>> byType) {
        public Rows {
            byType = Map.copyOf(byType);
        }

        /** No rows: a graph with no such field, or a run with no store. */
        public static Rows none() {
            return new Rows(Map.of());
        }

        /** The occurrences of {@code typeName}'s field {@code fieldName}, empty where the store states none. */
        public List<Occurrence> at(String typeName, String fieldName) {
            return byType.getOrDefault(typeName, Map.of()).getOrDefault(fieldName, List.of());
        }
    }

    /** Reads every occurrence of the graph. */
    public static Rows read(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var rd = GRAPHITRON_READER;
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        var a = GRAPHITRON_ARGUMENT;
        var claim = GRAPHITRON_BINDING_CLAIM;
        var parent = GRAPHITRON_OCCURRENCE.as("parent");
        var pf = GRAPHITRON_FIELD.as("pf");
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        var out = new TreeMap<String, Map<String, List<Occurrence>>>();
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, v.SOURCE_CLASS, v.SLOT_METHOD_NAME,
                // The object is a producer's outcome where the parent occurrence is that producer's.
                field(exists(selectOne().from(parent)
                    .join(pf).on(pf.GRAPH_NAME.eq(parent.GRAPH_NAME), pf.COORDINATE.eq(parent.ELEMENT_COORDINATE))
                    .join(po).on(po.GRAPH_NAME.eq(pf.GRAPH_NAME), po.TYPE_NAME.eq(pf.TYPE_NAME),
                        po.FIELD_NAME.eq(pf.FIELD_NAME))
                    .where(parent.GRAPH_NAME.eq(o.GRAPH_NAME), parent.COORDINATE.eq(o.PARENT_COORDINATE)))),
                f.IS_LIST, f.NON_NULL)
            .from(o)
            .join(v).on(v.GRAPH_NAME.eq(o.GRAPH_NAME), v.COORDINATE.eq(o.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(rd).on(rd.GRAPH_NAME.eq(f.GRAPH_NAME), rd.TYPE_NAME.eq(f.TYPE_NAME),
                rd.FIELD_NAME.eq(f.FIELD_NAME), rd.READS.eq("ACCESSOR"))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"),
                // A getter taking the arguments is no member the store states, so it states none for the field.
                notExists(selectOne().from(a)
                    .where(a.GRAPH_NAME.eq(f.GRAPH_NAME), a.TYPE_NAME.eq(f.TYPE_NAME),
                        a.FIELD_NAME.eq(f.FIELD_NAME))),
                // The object passes through to a @construct too, which builds the field's value off it.
                notExists(selectOne().from(claim)
                    .where(claim.GRAPH_NAME.eq(o.GRAPH_NAME), claim.COORDINATE.eq(o.ELEMENT_COORDINATE),
                        claim.KIND.eq("CONSTRUCT"))))
            .orderBy(o.COORDINATE)
            .forEach(r -> out.computeIfAbsent(r.value2(), k -> new TreeMap<>())
                .computeIfAbsent(r.value3(), k -> new ArrayList<>())
                .add(new Occurrence(r.value1(), r.value2(), r.value3(),
                    r.value5() == null ? new Value.Itself() : new Value.Member(r.value4(), r.value5()),
                    Boolean.TRUE.equals(r.value6()),
                    Boolean.TRUE.equals(r.value7()) && Boolean.TRUE.equals(r.value8()))));
        return new Rows(out);
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_COMPONENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;

/**
 * What the store emits for {@code @construct}: the construct fields, the type each builds, the
 * components of that type's record and how each of the type's fields reads them. A construct field
 * stays a nesting field whose fetcher builds the record; the fields of a type a construct builds are
 * the store's whole, under every parent reaching the type.
 *
 * <p>Cost: the population is the graph's construct fields and the types they return, small by
 * construction, read in three queries.
 */
public final class ConstructEmission {

    /** One value of a constructed type's record: the slot its fields read it under, its place, its Java type. */
    public record Component(String slot, int position, String javaType) {
        public Component {
            Objects.requireNonNull(slot, "slot");
            Objects.requireNonNull(javaType, "javaType");
        }
    }

    /** How one field of a constructed type reads the record. */
    public sealed interface FieldRead permits ComponentRead, ForeignNodeIdRead {
        /** The field's name on the type. */
        String field();
    }

    /** A column field, which returns the component its slot names. */
    public record ComponentRead(String field, String slot) implements FieldRead {
        public ComponentRead {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(slot, "slot");
        }
    }

    /** A foreign node id field, which encodes the components its key slots name, in key order, as {@code typeId}'s id. */
    public record ForeignNodeIdRead(String field, String typeId, List<String> slots) implements FieldRead {
        public ForeignNodeIdRead {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(typeId, "typeId");
            slots = List.copyOf(slots);
        }
    }

    /** A type a {@code @construct} builds: its record's components in order, and its fields' reads in declared order. */
    public record Type(String name, List<Component> components, List<FieldRead> fields) {
        public Type {
            Objects.requireNonNull(name, "name");
            components = List.copyOf(components);
            fields = List.copyOf(fields);
        }

        /** The component its fields read under {@code slot}. */
        public Component component(String slot) {
            return components.stream().filter(c -> c.slot().equals(slot)).findFirst()
                .orElseThrow(() -> new IllegalStateException("The store states no component " + slot + " of " + name));
        }
    }

    private static final ConstructEmission NONE = new ConstructEmission(Map.of(), Map.of(), Map.of());

    private final Map<String, String> constructs;
    private final Map<String, String> declaringTypes;
    private final Map<String, Type> types;

    private ConstructEmission(Map<String, String> constructs, Map<String, String> declaringTypes,
                              Map<String, Type> types) {
        this.constructs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(constructs));
        this.declaringTypes = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(declaringTypes));
        this.types = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(types));
    }

    /** No construct, for a plan that reads no store. */
    public static ConstructEmission none() {
        return NONE;
    }

    /** The construct fields by coordinate, each with the type it builds, in coordinate order. */
    public Map<String, String> constructs() {
        return constructs;
    }

    /** The type declaring each construct field, by the field's coordinate. */
    public Map<String, String> declaringTypes() {
        return declaringTypes;
    }

    /** The types a construct builds, by name. */
    public Map<String, Type> types() {
        return types;
    }

    /** The type the construct field {@code coordinate} builds, or empty where it is no construct field. */
    public Optional<Type> constructOf(String coordinate) {
        return Optional.ofNullable(constructs.get(coordinate)).map(types::get);
    }

    /** Whether the field {@code coordinate} is a field of a type a construct builds, whose fetcher the store emits. */
    public boolean owns(String coordinate) {
        int dot = coordinate.indexOf('.');
        return dot > 0 && types.containsKey(coordinate.substring(0, dot));
    }

    /** The graph's construct fields and the types they build, as the store states them. */
    public static ConstructEmission read(StoreHandle store) {
        var bc = GRAPHITRON_BINDING_CLAIM;
        var f = GRAPHITRON_FIELD;
        var constructs = new LinkedHashMap<String, String>();
        var declaringTypes = new LinkedHashMap<String, String>();
        store.dsl()
            .select(f.COORDINATE, f.NAMED_TYPE, f.TYPE_NAME)
            .from(bc)
            .join(f).on(f.GRAPH_NAME.eq(bc.GRAPH_NAME), f.COORDINATE.eq(bc.COORDINATE))
            .where(bc.GRAPH_NAME.eq(store.graphName()), bc.KIND.eq("CONSTRUCT"))
            .orderBy(f.COORDINATE)
            .forEach(r -> {
                constructs.put(r.value1(), r.value2());
                declaringTypes.put(r.value1(), r.value3());
            });
        if (constructs.isEmpty()) {
            return NONE;
        }
        var built = List.copyOf(new java.util.LinkedHashSet<>(constructs.values()));

        var cc = GRAPHITRON_CONSTRUCT_COMPONENT;
        var components = new LinkedHashMap<String, List<Component>>();
        store.dsl()
            .select(cc.TYPE_NAME, cc.SLOT, cc.POSITION, cc.JAVA_TYPE)
            .from(cc)
            .where(cc.GRAPH_NAME.eq(store.graphName()), cc.TYPE_NAME.in(built))
            .orderBy(cc.TYPE_NAME, cc.POSITION)
            .forEach(r -> components.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new Component(r.value2(), r.value3(), r.value4())));

        // Each field of a built type with the slots it reads, in key order, and its foreign owner's
        // typeId where it is a foreign node id.
        var s = GRAPHITRON_ELEMENT_SLOT;
        var fn = GRAPHITRON_BINDING_CLAIM.as("foreign");
        record Slotted(String type, String field, int ordinal, String typeId, List<String> slots) {}
        var slotted = new LinkedHashMap<String, Slotted>();
        store.dsl()
            .select(f.TYPE_NAME, f.FIELD_NAME, f.ORDINAL, fn.NAMED, s.SPELLING)
            .from(f)
            .join(s).on(s.GRAPH_NAME.eq(f.GRAPH_NAME), s.COORDINATE.eq(f.COORDINATE))
            .leftJoin(fn).on(fn.GRAPH_NAME.eq(f.GRAPH_NAME), fn.COORDINATE.eq(f.COORDINATE),
                fn.KIND.eq("FOREIGN_NODE_ID"))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(built))
            .orderBy(f.TYPE_NAME, f.ORDINAL, s.POSITION)
            .forEach(r -> slotted.computeIfAbsent(r.value1() + "." + r.value2(),
                    k -> new Slotted(r.value1(), r.value2(), r.value3(), r.value4(), new ArrayList<>()))
                .slots().add(r.value5()));

        var types = new LinkedHashMap<String, Type>();
        for (String type : built) {
            var reads = new ArrayList<FieldRead>();
            slotted.values().stream()
                .filter(sl -> sl.type().equals(type))
                .sorted(java.util.Comparator.comparingInt(Slotted::ordinal))
                .forEach(sl -> reads.add(sl.typeId() != null
                    ? new ForeignNodeIdRead(sl.field(), sl.typeId(), sl.slots())
                    : new ComponentRead(sl.field(), sl.slots().getFirst())));
            types.put(type, new Type(type, components.getOrDefault(type, List.of()), reads));
        }
        return new ConstructEmission(constructs, declaringTypes, types);
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGMAPPING_PAIR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ARGMAPPING_LITERAL_ENTRY;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_COMPONENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_PARENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SCALAR_ENUM_LITERAL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * What the store emits for {@code @construct}: the construct fields, the type each builds, the
 * components of that type's record and how each of the type's fields reads them. A construct field
 * stays a nesting field whose fetcher builds the record; the fields of a type a construct builds are
 * the store's whole, under every parent reaching the type.
 *
 * <p>A construct whose every slot a text fills is a constant: it reads nothing from its parent, so its
 * value is one record instance whatever parent it is read under, which is what lets a field of an
 * {@code @error} type carry one.
 *
 * <p>A construct field under a service's object is the store's whole, its fetcher reading the parent
 * object's accessors ({@link ObjectConstruct}); one under a table row stays a nesting field whose
 * fetcher reads the row its unit selects. The parent's kind is the occurrence's source; a field
 * reached under both is refused by the store, so each construct field has one kind.
 *
 * <p>Cost: the population is the graph's construct fields and the types they return, small by
 * construction, read in six queries.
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

    /**
     * A column field, which returns the component its slot names: as the value the database stores
     * where {@code literal}, the field's scalar reading the component's generated enum class that way
     * ({@code graphitron_scalar_enum_literal}).
     */
    public record ComponentRead(String field, String slot, boolean literal) implements FieldRead {
        public ComponentRead {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(slot, "slot");
        }
    }

    /**
     * A node id field, which encodes the components its key slots name, in key order, as {@code typeId}'s
     * id: a foreign {@code @nodeId(typeId:)} under the typeId written, or a constructed node's own id
     * under the node's type id.
     */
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

    /**
     * A construct field whose every slot a text fills: the field's name on its declaring type, the type
     * it builds, and the texts in the order of the type's record components.
     */
    public record Constant(String field, Type type, List<String> texts) {
        public Constant {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(type, "type");
            texts = List.copyOf(texts);
        }
    }


    /** One member call of an accessor chain: the method, and the type it declares it returns. */
    public record Step(String method, String declaredType) {
        public Step {
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(declaredType, "declaredType");
        }
    }

    /** What fills one slot under a service's object: the chain of members read off the parent object. */
    public record ValueSlot(String slot, List<Step> chain) {
        public ValueSlot {
            Objects.requireNonNull(slot, "slot");
            chain = List.copyOf(chain);
            if (chain.isEmpty()) {
                throw new IllegalStateException("Graphitron model bug (construct): the store fills the slot " + slot
                    + " off an object with an accessor landing that calls no member");
            }
        }
    }

    /**
     * A construct field under a service's object: its coordinate and its name on the declaring type,
     * the type it builds, the parent object's class,
     * whether the parent is a producer's outcome holding that object, each slot's accessor chain, and
     * the stated absence: {@code mode} ANY or ALL, or null where the construct is never absent, and the
     * members taking part, each by the slots whose values prove it absent.
     */
    public record ObjectConstruct(String field, String fieldName, String type, String parentClass,
                                  boolean parentOutcome, String mode, List<ValueSlot> slots,
                                  List<List<String>> members) {
        public ObjectConstruct {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(parentClass, "parentClass");
            slots = List.copyOf(slots);
            members = members.stream().map(List::copyOf).toList();
        }

        /** The chain filling {@code slot}. */
        public ValueSlot slot(String slot) {
            return slots.stream().filter(v -> v.slot().equals(slot)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Graphitron model bug (construct): the store states "
                    + "no value filling the slot " + slot + " of " + type + " under " + field));
        }
    }

    private static final ConstructEmission NONE = new ConstructEmission(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
        Map.of(), java.util.Set.of(), java.util.Set.of(), java.util.Set.of());

    private final Map<String, String> constructs;
    private final Map<String, String> declaringTypes;
    private final Map<String, String> fieldNames;
    private final Map<String, Type> types;
    private final Map<String, List<String>> constants;
    private final Map<String, ObjectConstruct> objectConstructs;
    private final java.util.Set<String> ownedFields;
    private final java.util.Set<String> rows;
    private final java.util.Set<String> constructedNodes;

    private ConstructEmission(Map<String, String> constructs, Map<String, String> declaringTypes,
                              Map<String, String> fieldNames, Map<String, Type> types,
                              Map<String, List<String>> constants, Map<String, ObjectConstruct> objectConstructs,
                              java.util.Set<String> ownedFields, java.util.Set<String> rows,
                              java.util.Set<String> constructedNodes) {
        this.constructs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(constructs));
        this.declaringTypes = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(declaringTypes));
        this.fieldNames = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fieldNames));
        this.types = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(types));
        this.constants = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(constants));
        this.objectConstructs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(objectConstructs));
        this.ownedFields = java.util.Set.copyOf(ownedFields);
        this.rows = java.util.Set.copyOf(rows);
        this.constructedNodes = java.util.Set.copyOf(constructedNodes);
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

    /**
     * The texts the construct field {@code coordinate} fills its type's record with, in component order,
     * where the store states it a constant, every pair of its mapping a text; empty for any other field.
     */
    public List<String> constantOf(String coordinate) {
        return constants.getOrDefault(coordinate, List.of());
    }

    /** The constant construct fields {@code declaringType} declares, in coordinate order. */
    public List<Constant> constantsOn(String declaringType) {
        var out = new ArrayList<Constant>();
        constants.forEach((coordinate, texts) -> {
            if (declaringType.equals(declaringTypes.get(coordinate))) {
                out.add(new Constant(fieldNames.get(coordinate), types.get(constructs.get(coordinate)), texts));
            }
        });
        return out;
    }

    /**
     * Whether the construct field {@code coordinate} builds its record from its parent's row, as
     * {@code graphitron_construct_parent} states it with kind {@code ROW}.
     */
    public boolean readsRow(String coordinate) {
        return rows.contains(coordinate);
    }

    /**
     * The nodes a {@code @construct} builds, by type name, as {@code graphitron_node_constructed} states
     * them: an id naming one binds no table, and the store hands it to developer code or defers it.
     */
    public java.util.Set<String> constructedNodes() {
        return constructedNodes;
    }

    /** The construct fields under a service's object, by coordinate, whose fetchers the store emits whole. */
    public Map<String, ObjectConstruct> objectConstructs() {
        return objectConstructs;
    }

    /**
     * Each type a construct builds with the names of its fields, whose fetchers class and registrations
     * the store renders whatever the type's parents.
     */
    public Map<String, List<String>> typeFields() {
        var fields = new LinkedHashMap<String, List<String>>();
        types.forEach((name, type) -> fields.put(name, type.fields().stream().map(FieldRead::field).toList()));
        return fields;
    }

    /** Whether the field {@code coordinate} is a field of a type a construct builds, whose fetcher the store emits. */
    public boolean owns(String coordinate) {
        return ownedFields.contains(coordinate);
    }

    /**
     * Throws where a construct field building its record from its parent's row ({@link #readsRow}) is
     * reached by no occurrence of any of {@code units}, as {@link ProjectionQuery#read} states them, at
     * any depth, and its declaring type has no unit: the record is built from slot columns only a unit
     * reaching the field selects, so the model admitting such a construct is a bug in the model, not a
     * refusal the generator owns. A constant reads nothing of its parent and a construct under a
     * service's object reads its accessors, so neither needs a unit.
     */
    public void requireEveryRowConstructReached(Map<String, ProjectionQuery.Unit> units) {
        var reached = new java.util.HashSet<String>();
        units.values().forEach(unit -> collectReached(unit.arms(), reached));
        var unreached = new ArrayList<String>();
        declaringTypes.forEach((coordinate, type) -> {
            if (readsRow(coordinate) && !reached.contains(coordinate) && !units.containsKey(type)) {
                unreached.add(coordinate + " reaches " + constructs.get(coordinate) + " from " + type
                    + ", which no projection unit reaches");
            }
        });
        if (!unreached.isEmpty()) {
            throw new IllegalStateException("Graphitron model bug (construct): the store admits a @construct whose "
                + "parent's query it does not emit: " + String.join("; ", unreached));
        }
    }

    /** The field of each arm among {@code arms} and of every arm beneath it, by the coordinate of its declaration. */
    private static void collectReached(List<ProjectionQuery.Arm> arms, java.util.Set<String> reached) {
        for (var arm : arms) {
            reached.add(arm.declaringType() + "." + arm.field());
            collectReached(arm.nested(), reached);
        }
    }

    /** The graph's construct fields and the types they build, as the store states them. */
    public static ConstructEmission read(StoreHandle store) {
        var bc = GRAPHITRON_BINDING_CLAIM;
        var f = GRAPHITRON_FIELD;
        var constructs = new LinkedHashMap<String, String>();
        var declaringTypes = new LinkedHashMap<String, String>();
        var fieldNames = new LinkedHashMap<String, String>();
        store.dsl()
            .select(f.COORDINATE, f.NAMED_TYPE, f.TYPE_NAME, f.FIELD_NAME)
            .from(bc)
            .join(f).on(f.GRAPH_NAME.eq(bc.GRAPH_NAME), f.COORDINATE.eq(bc.COORDINATE))
            .where(bc.GRAPH_NAME.eq(store.graphName()), bc.KIND.eq("CONSTRUCT"))
            .orderBy(f.COORDINATE)
            .forEach(r -> {
                constructs.put(r.value1(), r.value2());
                declaringTypes.put(r.value1(), r.value3());
                fieldNames.put(r.value1(), r.value4());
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

        // Each field of a built type with the slots it reads, in key order, and the typeId it encodes
        // under where it is a node id, as graphitron_constructed_id_type_id states it.
        var s = GRAPHITRON_ELEMENT_SLOT;
        var ti = GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
        record Slotted(String type, String field, int ordinal, String typeId, String scalar, List<String> slots) {}
        var slotted = new LinkedHashMap<String, Slotted>();
        store.dsl()
            .select(f.TYPE_NAME, f.FIELD_NAME, f.ORDINAL, ti.TYPE_ID, s.SPELLING, f.NAMED_TYPE)
            .from(f)
            .join(s).on(s.GRAPH_NAME.eq(f.GRAPH_NAME), s.COORDINATE.eq(f.COORDINATE))
            .leftJoin(ti).on(ti.GRAPH_NAME.eq(f.GRAPH_NAME), ti.COORDINATE.eq(f.COORDINATE))
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(built))
            .orderBy(f.TYPE_NAME, f.ORDINAL, s.POSITION)
            .forEach(r -> slotted.computeIfAbsent(r.value1() + "." + r.value2(),
                    k -> new Slotted(r.value1(), r.value2(), r.value3(), r.value4(), r.value6(), new ArrayList<>()))
                .slots().add(r.value5()));

        // The scalars that read a generated enum class as its database literal, with the class.
        var el = GRAPHITRON_SCALAR_ENUM_LITERAL;
        var literals = store.dsl()
            .selectDistinct(el.TYPE_NAME, el.CLASS_FQN)
            .from(el)
            .where(el.GRAPH_NAME.eq(store.graphName()))
            .fetchSet(r -> r.value1() + " " + r.value2());

        var types = new LinkedHashMap<String, Type>();
        for (String type : built) {
            var reads = new ArrayList<FieldRead>();
            slotted.values().stream()
                .filter(sl -> sl.type().equals(type))
                .sorted(java.util.Comparator.comparingInt(Slotted::ordinal))
                .forEach(sl -> reads.add(sl.typeId() != null
                    ? new ForeignNodeIdRead(sl.field(), sl.typeId(), sl.slots())
                    : new ComponentRead(sl.field(), sl.slots().getFirst(), components.getOrDefault(type, List.of())
                        .stream().filter(c -> c.slot().equals(sl.slots().getFirst()))
                        .anyMatch(c -> literals.contains(sl.scalar() + " " + c.javaType())))));
            types.put(type, new Type(type, components.getOrDefault(type, List.of()), reads));
        }
        var constants = constants(store, constructs);
        var objectConstructs = objectConstructs(store);
        // Every field of a built type, by the coordinate the store states it at.
        var ownedFields = new java.util.LinkedHashSet<>(store.dsl()
            .select(f.COORDINATE)
            .from(f)
            .where(f.GRAPH_NAME.eq(store.graphName()), f.TYPE_NAME.in(built))
            .fetch(f.COORDINATE));
        // Each construct field the store states builds from its parent's row.
        var cp = GRAPHITRON_CONSTRUCT_PARENT;
        var rows = store.dsl()
            .select(cp.COORDINATE)
            .from(cp)
            .where(cp.GRAPH_NAME.eq(store.graphName()), cp.PARENT_KIND.eq("ROW"))
            .fetchSet(cp.COORDINATE);
        var nc = GRAPHITRON_NODE_CONSTRUCTED;
        var constructedNodes = store.dsl()
            .select(nc.TYPE_NAME)
            .from(nc)
            .where(nc.GRAPH_NAME.eq(store.graphName()))
            .fetchSet(nc.TYPE_NAME);
        return new ConstructEmission(constructs, declaringTypes, fieldNames, types, constants, objectConstructs,
            ownedFields, rows, constructedNodes);
    }

    /**
     * The texts of each construct field the store states a constant, {@code graphitron_construct_parent}
     * of kind {@code CONSTANT}, by component position: each slot pair of the construct whose right-hand
     * side is a text, through the slot's spelling to the component of the built type it fills.
     */
    private static Map<String, List<String>> constants(StoreHandle store, Map<String, String> constructs) {
        var cs = GRAPHITRON_CONSTRUCT_SLOT;
        var p = GRAPHITRON_ARGMAPPING_PAIR;
        var le = GRAPHITRON_AST_ARGMAPPING_LITERAL_ENTRY;
        var s = GRAPHITRON_ELEMENT_SLOT;
        var ef = GRAPHITRON_FIELD;
        var cc = GRAPHITRON_CONSTRUCT_COMPONENT;
        var cp = GRAPHITRON_CONSTRUCT_PARENT;
        var texts = new LinkedHashMap<String, java.util.TreeMap<Integer, String>>();
        store.dsl()
            .select(cs.COORDINATE, cc.POSITION, le.TEXT)
            .from(cs)
            .join(p).on(p.GRAPH_NAME.eq(cs.GRAPH_NAME), p.COORDINATE.eq(cs.COORDINATE),
                p.DIRECTIVE_NAME.eq(cs.DIRECTIVE_NAME), p.ORDINAL.eq(cs.ORDINAL), p.OWNER.eq(cs.OWNER),
                p.TARGET_KIND.eq(cs.TARGET_KIND), p.TARGET_NAME.eq(cs.TARGET_NAME))
            .join(le).on(le.GRAPH_NAME.eq(p.GRAPH_NAME), le.SOURCE_NAME.eq(p.SOURCE_NAME),
                le.SOURCE_LINE.eq(p.SOURCE_LINE), le.SOURCE_COLUMN.eq(p.SOURCE_COLUMN), le.POSITION.eq(p.POSITION))
            .join(s).on(s.GRAPH_NAME.eq(cs.GRAPH_NAME), s.COORDINATE.eq(cs.ELEMENT_COORDINATE),
                s.POSITION.eq(cs.POSITION))
            .join(ef).on(ef.GRAPH_NAME.eq(cs.GRAPH_NAME), ef.COORDINATE.eq(cs.ELEMENT_COORDINATE))
            .join(cc).on(cc.GRAPH_NAME.eq(ef.GRAPH_NAME), cc.TYPE_NAME.eq(ef.TYPE_NAME), cc.SLOT.eq(s.SPELLING))
            .join(cp).on(cp.GRAPH_NAME.eq(cs.GRAPH_NAME), cp.COORDINATE.eq(cs.COORDINATE),
                cp.PARENT_KIND.eq("CONSTANT"))
            .where(cs.GRAPH_NAME.eq(store.graphName()), cs.COORDINATE.in(constructs.keySet()),
                p.CONTEXT.eq("LITERAL"))
            .orderBy(cs.COORDINATE, cc.POSITION)
            .forEach(r -> texts.computeIfAbsent(r.value1(), k -> new java.util.TreeMap<>())
                .put(r.value2(), r.value3()));
        var constants = new LinkedHashMap<String, List<String>>();
        texts.forEach((coordinate, byPosition) -> constants.put(coordinate, List.copyOf(byPosition.values())));
        return constants;
    }

    /**
     * Each construct field the store states builds from a service's object,
     * {@code graphitron_construct_parent} of kind {@code OBJECT}, with what its fetcher reads off that
     * object, read at its first occurrence by coordinate: why any one occurrence stands for them all is
     * stated on {@code graphitron_construct_parent.parent_kind}.
     */
    private static Map<String, ObjectConstruct> objectConstructs(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var bc = GRAPHITRON_BINDING_CLAIM;
        var so = GRAPHITRON_OCCURRENCE_SOURCE_OBJECT;
        var cp = GRAPHITRON_CONSTRUCT_PARENT;
        var first = GRAPHITRON_OCCURRENCE.as("first_occurrence");
        var na = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        var m = GRAPHITRON_OCCURRENCE.as("member_occurrence");
        var mf = GRAPHITRON_FIELD.as("member_field");
        var v = GRAPHITRON_OCCURRENCE_SLOT_FILL;
        var es = GRAPHITRON_ELEMENT_SLOT;
        var cs = GRAPHITRON_CONSTRUCT_SLOT.as("value_slot");
        var la = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR;
        var st = GRAPHITRON_ARGMAPPING_LANDING_ACCESSOR_STEP;
        var rs = CODE_READ_SLOT;
        var pm = GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
        var av = GRAPHITRON_OCCURRENCE_ABSENCE_VALUE;
        var es2 = GRAPHITRON_ELEMENT_SLOT.as("member_slot");
        // The parent is a producer's outcome where the type declaring the construct field is one.
        var parentOutcome = field(exists(selectOne().from(po)
            .where(po.GRAPH_NAME.eq(f.GRAPH_NAME), po.OUTCOME_TYPE_NAME.eq(f.TYPE_NAME))));
        // The chain the pair's accessor landing under this occurrence holds: its steps up to the last.
        var steps = multiset(select(st.SLOT_METHOD_NAME, rs.SLOT_TYPE)
                .from(la)
                .join(st).on(st.GRAPH_NAME.eq(la.GRAPH_NAME), st.COORDINATE.eq(la.COORDINATE),
                    st.DIRECTIVE_NAME.eq(la.DIRECTIVE_NAME), st.ORDINAL.eq(la.ORDINAL), st.OWNER.eq(la.OWNER),
                    st.TARGET_KIND.eq(la.TARGET_KIND), st.TARGET_NAME.eq(la.TARGET_NAME),
                    st.CALL_COORDINATE.eq(la.CALL_COORDINATE), st.POSITION.le(la.LAST_POSITION))
                .join(rs).on(rs.SOURCE_NAME.eq(st.SLOT_SOURCE_NAME), rs.CLASS_NAME.eq(st.SLOT_CLASS_NAME),
                    rs.METHOD_NAME.eq(st.SLOT_METHOD_NAME), rs.DESCRIPTOR.eq(st.SLOT_DESCRIPTOR))
                .where(la.GRAPH_NAME.eq(cs.GRAPH_NAME), la.COORDINATE.eq(cs.COORDINATE),
                    la.DIRECTIVE_NAME.eq(cs.DIRECTIVE_NAME), la.ORDINAL.eq(cs.ORDINAL), la.OWNER.eq(cs.OWNER),
                    la.TARGET_KIND.eq(cs.TARGET_KIND), la.TARGET_NAME.eq(cs.TARGET_NAME),
                    la.CALL_COORDINATE.eq(o.COORDINATE))
                .orderBy(st.POSITION))
            .convertFrom(r -> r.map(org.jooq.Records.mapping(Step::new)));
        // Each slot a field under the construct reads, by its spelling, and the chain filling it: the
        // accessor landing, under this occurrence, of the pair the construct fills the slot with.
        var fills = multiset(select(es.SPELLING, steps)
                .from(m)
                .join(v).on(v.GRAPH_NAME.eq(m.GRAPH_NAME), v.COORDINATE.eq(m.COORDINATE), v.KIND.eq("VALUE"))
                .join(es).on(es.GRAPH_NAME.eq(m.GRAPH_NAME), es.COORDINATE.eq(m.ELEMENT_COORDINATE),
                    es.POSITION.eq(v.POSITION))
                .join(cs).on(cs.GRAPH_NAME.eq(m.GRAPH_NAME), cs.COORDINATE.eq(o.ELEMENT_COORDINATE),
                    cs.ELEMENT_COORDINATE.eq(m.ELEMENT_COORDINATE), cs.POSITION.eq(v.POSITION))
                .where(m.GRAPH_NAME.eq(o.GRAPH_NAME), m.PARENT_COORDINATE.eq(o.COORDINATE))
                .orderBy(m.COORDINATE, v.POSITION))
            .convertFrom(r -> r.map(org.jooq.Records.mapping(ValueSlot::new)));
        // The members taking part in the absence, each slot whose value proves one absent: every
        // member under ALL, a non-null field's under ANY, as the mode rule states it.
        var members = multiset(select(pm.COORDINATE, es2.SPELLING)
                .from(pm)
                .join(av).on(av.GRAPH_NAME.eq(pm.GRAPH_NAME), av.COORDINATE.eq(pm.COORDINATE))
                .join(m).on(m.GRAPH_NAME.eq(pm.GRAPH_NAME), m.COORDINATE.eq(pm.COORDINATE))
                .join(mf).on(mf.GRAPH_NAME.eq(m.GRAPH_NAME), mf.COORDINATE.eq(m.ELEMENT_COORDINATE))
                .join(es2).on(es2.GRAPH_NAME.eq(m.GRAPH_NAME), es2.COORDINATE.eq(m.ELEMENT_COORDINATE),
                    es2.POSITION.eq(av.POSITION))
                .where(pm.GRAPH_NAME.eq(o.GRAPH_NAME), pm.NESTING_COORDINATE.eq(o.COORDINATE),
                    pm.PROOF.eq("VALUES"), na.MODE.eq("ALL").or(mf.NON_NULL))
                .orderBy(pm.COORDINATE, av.POSITION));
        var result = new LinkedHashMap<String, ObjectConstruct>();
        store.dsl()
            .select(o.ELEMENT_COORDINATE, f.FIELD_NAME, f.NAMED_TYPE, so.CLASS_NAME, parentOutcome, na.MODE, fills,
                members)
            .from(o)
            .join(bc).on(bc.GRAPH_NAME.eq(o.GRAPH_NAME), bc.COORDINATE.eq(o.ELEMENT_COORDINATE), bc.KIND.eq("CONSTRUCT"))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(cp).on(cp.GRAPH_NAME.eq(o.GRAPH_NAME), cp.COORDINATE.eq(o.ELEMENT_COORDINATE),
                cp.PARENT_KIND.eq("OBJECT"))
            .join(so).on(so.GRAPH_NAME.eq(o.GRAPH_NAME), so.COORDINATE.eq(o.COORDINATE))
            .leftJoin(na).on(na.GRAPH_NAME.eq(o.GRAPH_NAME), na.COORDINATE.eq(o.COORDINATE))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.eq(field(select(min(first.COORDINATE))
                .from(first)
                .where(first.GRAPH_NAME.eq(o.GRAPH_NAME), first.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE)))))
            .orderBy(o.ELEMENT_COORDINATE, o.COORDINATE)
            .forEach(r -> {
                var bySlot = new LinkedHashMap<String, ValueSlot>();
                r.value7().forEach(slot -> bySlot.putIfAbsent(slot.slot(), slot));
                var byMember = new LinkedHashMap<String, List<String>>();
                r.value8().forEach(member -> byMember.computeIfAbsent(member.value1(), k -> new ArrayList<>())
                    .add(member.value2()));
                result.put(r.value1(), new ObjectConstruct(r.value1(), r.value2(), r.value3(), r.value4(),
                    Boolean.TRUE.equals(r.value5()), r.value6(), List.copyOf(bySlot.values()),
                    List.copyOf(byMember.values())));
            });
        return result;
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.CODE_METHOD;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_HELD_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link HeldReadEmitter}'s query: every field read off what its parent holds, an object, a jOOQ record
 * handed over or everything a producer hands over, reading no table, one row per occurrence. What answers each is the store's
 * ({@code graphitron_occurrence_held_read}): off an object the member
 * {@code graphitron_occurrence_binding_value} states, the getter taking the field's arguments
 * {@code graphitron_occurrence_call_method} states, or the object itself where it passes through, or,
 * the object being a jOOQ record of no table of the graph's, the value it holds under the field's name; off a
 * record of a table its column, answered as {@code graphitron_occurrence_column_read} states, the record's own node
 * id or that of the node its foreign key names, or the record itself for a nested object; off a
 * producer's whole value the node id of each record handed over, or the errors in its place. A member or a
 * getter under a {@code @nodeId} answers the id encoding what it returns.
 *
 * <p>A type a producer returns may be held by another object too, so one field's occurrences may be read
 * in different ways, and its one fetcher serves them all.
 *
 * <p>A type handed over in one place may be nested in a row graphitron selects in another, and one
 * fetcher serves its field in both, so a field read here carries its occurrences under such rows too,
 * each as the unit projecting it states it ({@link ProjectionQuery.Arm}).
 *
 * <p>A {@code @construct} field has none, its value built off the object by {@link ConstructEmission}'s
 * emitters. A field reading records by their keys is a child load ({@link ChildLoadQuery}), whatever
 * producer handed the records.
 */
public final class HeldReadQuery {

    private HeldReadQuery() {}

    /** What an occurrence's value is of what its parent holds. */
    public sealed interface Value {
        /** What the method {@code method} of the class {@code className} returns, encoded as {@code id} says where it is a node's key. */
        record Member(String className, String method, Optional<Key> id) implements Value {
            public Member {
                Objects.requireNonNull(className, "className");
                Objects.requireNonNull(method, "method");
                Objects.requireNonNull(id, "id");
            }
        }

        /**
         * What the getter {@code method} of the class {@code className} returns, called with the field's
         * arguments, encoded as {@code id} says where it is a node's key; {@code descriptor} tells its
         * overloads apart.
         */
        record Getter(String className, String method, String descriptor, Optional<Key> id) implements Value {
            public Getter {
                Objects.requireNonNull(className, "className");
                Objects.requireNonNull(method, "method");
                Objects.requireNonNull(descriptor, "descriptor");
                Objects.requireNonNull(id, "id");
            }
        }

        /** The object or record itself. */
        record Itself() implements Value {}

        /**
         * The column {@code column} of the record, {@code sqlName} in the database, a row of the table
         * {@code tableField} of the {@code Tables} class {@code tablesClass}, answered as {@code answer} says.
         */
        record Column(String tablesClass, String tableField, String column, String sqlName, Answer answer)
                implements Value {
            public Column {
                Objects.requireNonNull(tablesClass, "tablesClass");
                Objects.requireNonNull(tableField, "tableField");
                Objects.requireNonNull(column, "column");
                Objects.requireNonNull(sqlName, "sqlName");
                Objects.requireNonNull(answer, "answer");
            }
        }

        /**
         * The value the record holds under {@code name}, a pivot's slot or what a record of no table of the
         * graph's holds, answered as {@code answer} says.
         */
        record Slot(String name, Answer answer) implements Value {
            public Slot {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(answer, "answer");
            }
        }

        /** The value a record of no table of the graph's holds under {@code name}, encoded as {@code id} says. */
        record SlotId(String name, Key id) implements Value {
            public SlotId {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(id, "id");
            }
        }

        /**
         * The id the encoder's {@code helper} packs from the record's {@code columns}, in key order, of the
         * table {@code tableField} of the {@code Tables} class {@code tablesClass}.
         */
        record Id(String helper, String tablesClass, String tableField, List<String> columns) implements Value {
            public Id {
                Objects.requireNonNull(helper, "helper");
                Objects.requireNonNull(tablesClass, "tablesClass");
                Objects.requireNonNull(tableField, "tableField");
                columns = List.copyOf(columns);
            }
        }

        /**
         * The id {@code id} packs from each record a producer hands over, a list of them where {@code list}
         * and otherwise the first's.
         */
        record HandedId(Id id, boolean list) implements Value {
            public HandedId {
                Objects.requireNonNull(id, "id");
            }
        }

        /** The errors a producer's catch puts in the place of what it returns. */
        record Errors() implements Value {}

        /**
         * The value the record's unit selects under the field's result key, after {@code prefix} and the
         * result keys of the nesting fields between, answered as {@code answer} says.
         */
        record Selected(String prefix, Answer answer) implements Value {
            public Selected {
                Objects.requireNonNull(prefix, "prefix");
                Objects.requireNonNull(answer, "answer");
            }
        }

        /** The object nested in the record at {@code occurrence}, absent or built as its unit states. */
        record Nested(NestingFetchers.Occurrence occurrence) implements Value {
            public Nested {
                Objects.requireNonNull(occurrence, "occurrence");
            }
        }
    }

    /**
     * How a node's one key value, or each of a list of them, is encoded as its id: the encoder's helper,
     * the Java type it takes, whether the value is a list of keys, and whether that is an array.
     */
    public record Key(String helper, String type, boolean list, boolean array) {
        public Key {
            Objects.requireNonNull(helper, "helper");
            Objects.requireNonNull(type, "type");
        }
    }

    /** What a column's value is answered as. */
    public sealed interface Answer {
        /** The value read. */
        record Direct() implements Answer {}

        /** A generated enum's constant as the value the database stores. */
        record DatabaseLiteral() implements Answer {}

        /** The value where it names a value of the GraphQL enum {@code enumType}, else null. */
        record KnownName(String enumType) implements Answer {
            public KnownName {
                Objects.requireNonNull(enumType, "enumType");
            }
        }
    }

    /** What fills the parameters of a getter's call, and how each input object or node id among them is made. */
    public record Fills(FillQuery.Row row, Map<Integer, BuildQuery.Result> builds) {
        public Fills {
            Objects.requireNonNull(row, "row");
            builds = Map.copyOf(builds);
        }
    }

    /**
     * One occurrence: its coordinate, the type and field it is of, its value, what fills its getter's call
     * where the value is one, whether it is under a row graphitron selected rather than what was handed
     * over, whether its parent is an outcome, what it holds a success of it, and whether the field is a
     * non-null list, which answers empty rather than null where there is none.
     */
    public record Occurrence(String coordinate, String typeName, String fieldName, Value value,
                             Optional<Fills> fills, boolean row, boolean outcome, boolean nonNullList) {
        public Occurrence {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(fieldName, "fieldName");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(fills, "fills");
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

    /**
     * Reads the occurrences off what is handed over alone, leaving out those of the same fields under rows
     * graphitron selects: which fields are read, for a caller rendering none.
     */
    public static Rows read(StoreHandle store) {
        return read(store, List.of(), ConstructEmission.none());
    }

    /**
     * Reads every occurrence of the graph. {@code units} are the projection units the run writes
     * ({@link ProjectionQuery#read}), for the occurrences under rows graphitron selects, and
     * {@code constructs} the types a construct builds, whose fields it renders itself.
     */
    public static Rows read(StoreHandle store, Collection<ProjectionQuery.Unit> units, ConstructEmission constructs) {
        var out = new ArrayList<Occurrence>();
        offObjects(store, out);
        offRecords(store, out);
        errors(store, out);
        var byType = new TreeMap<String, Map<String, List<Occurrence>>>();
        out.forEach(occurrence -> byType.computeIfAbsent(occurrence.typeName(), k -> new TreeMap<>())
            .computeIfAbsent(occurrence.fieldName(), k -> new ArrayList<>()).add(occurrence));
        offRows(store, units, constructs, byType);
        byType.values().forEach(fields -> fields.values().forEach(occurrences ->
            occurrences.sort(Comparator.comparing(Occurrence::coordinate))));
        return new Rows(byType);
    }

    /** The occurrences off an object: a member of it, a getter of it, the value it holds under a name, or the object itself. */
    private static void offObjects(StoreHandle store, List<Occurrence> out) {
        var h = GRAPHITRON_OCCURRENCE_HELD_READ;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var v = GRAPHITRON_OCCURRENCE_BINDING_VALUE;
        var s = CODE_READ_SLOT;
        var cm = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        var m = CODE_METHOD;
        var claim = GRAPHITRON_BINDING_CLAIM;
        var keys = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(node -> keys.put(node.typeName(), node));
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome(o), f.IS_LIST, f.NON_NULL, h.ANSWERED_BY,
                v.SOURCE_CLASS, v.SLOT_METHOD_NAME, s.SLOT_TYPE, claim.NAMED)
            .from(h)
            .join(o).on(o.GRAPH_NAME.eq(h.GRAPH_NAME), o.COORDINATE.eq(h.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(v).on(v.GRAPH_NAME.eq(o.GRAPH_NAME), v.COORDINATE.eq(o.COORDINATE))
            .leftJoin(s).on(s.SOURCE_NAME.eq(v.SLOT_SOURCE_NAME), s.CLASS_NAME.eq(v.SLOT_CLASS_NAME),
                s.METHOD_NAME.eq(v.SLOT_METHOD_NAME), s.DESCRIPTOR.eq(v.SLOT_DESCRIPTOR))
            .leftJoin(claim).on(claim.GRAPH_NAME.eq(f.GRAPH_NAME), claim.COORDINATE.eq(f.COORDINATE),
                claim.KIND.eq("NODE_ID"))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.in("MEMBER", "OBJECT"))
            .forEach(r -> out.add(held(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                "OBJECT".equals(r.value7()) ? new Value.Itself()
                    : new Value.Member(r.value8(), r.value9(), key(r.value11(), keys, r.value5(), r.value10())),
                Optional.empty())));
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome(o), f.IS_LIST, f.NON_NULL, h.NAME_ANSWERS,
                f.NAMED_TYPE, f.BOUND_NAME, claim.NAMED)
            .from(h)
            .join(o).on(o.GRAPH_NAME.eq(h.GRAPH_NAME), o.COORDINATE.eq(h.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(claim).on(claim.GRAPH_NAME.eq(f.GRAPH_NAME), claim.COORDINATE.eq(f.COORDINATE),
                claim.KIND.eq("NODE_ID"))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.eq("NAME"))
            .forEach(r -> out.add(held(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                key(r.value10(), keys, r.value5(), null).<Value>map(id -> new Value.SlotId(r.value9(), id))
                    .orElseGet(() -> new Value.Slot(r.value9(), answer(r.value1(), r.value7(), r.value8()))),
                Optional.empty())));
        var fills = new HashMap<String, FillQuery.Row>();
        FillQuery.getters(store).forEach(row -> fills.put(row.coordinate(), row));
        if (fills.isEmpty()) {
            return;
        }
        var builds = new HashMap<String, Map<Integer, BuildQuery.Result>>();
        BuildQuery.read(store).forEach((root, result) ->
            builds.computeIfAbsent(root.callCoordinate(), k -> new HashMap<>()).put(root.position(), result));
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome(o), f.IS_LIST, f.NON_NULL,
                cm.METHOD_CLASS_NAME, cm.METHOD_NAME, cm.METHOD_DESCRIPTOR, m.RESULT_TYPE, claim.NAMED)
            .from(h)
            .join(o).on(o.GRAPH_NAME.eq(h.GRAPH_NAME), o.COORDINATE.eq(h.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(cm).on(cm.GRAPH_NAME.eq(o.GRAPH_NAME), cm.COORDINATE.eq(o.COORDINATE), cm.CALL_KIND.eq("GETTER"))
            .join(m).on(m.SOURCE_NAME.eq(cm.METHOD_SOURCE_NAME), m.CLASS_NAME.eq(cm.METHOD_CLASS_NAME),
                m.METHOD_NAME.eq(cm.METHOD_NAME), m.DESCRIPTOR.eq(cm.METHOD_DESCRIPTOR))
            .leftJoin(claim).on(claim.GRAPH_NAME.eq(f.GRAPH_NAME), claim.COORDINATE.eq(f.COORDINATE),
                claim.KIND.eq("NODE_ID"))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.eq("GETTER"))
            .forEach(r -> out.add(held(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                new Value.Getter(r.value7(), r.value8(), r.value9(), key(r.value11(), keys, r.value5(), r.value10())),
                Optional.of(new Fills(fills.get(r.value1()), builds.getOrDefault(r.value1(), Map.of()))))));
    }

    /** How what a member or a getter returns is encoded as the id of {@code nodeType}, empty where no id is asked for. */
    private static Optional<Key> key(String nodeType, Map<String, NodeIdEncoderQuery.Node> nodes, Boolean list,
                                     String returns) {
        return Optional.ofNullable(nodeType).map(nodes::get).map(node -> new Key(NodeIdHelperNames.encode(node.typeName()),
            node.keyColumns().getFirst().columnClass(), Boolean.TRUE.equals(list), returns != null && returns.endsWith("[]")));
    }

    /** The occurrences of the errors in the place of what a producer returns. */
    private static void errors(StoreHandle store, List<Occurrence> out) {
        var h = GRAPHITRON_OCCURRENCE_HELD_READ;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome(o), f.IS_LIST, f.NON_NULL)
            .from(h)
            .join(o).on(o.GRAPH_NAME.eq(h.GRAPH_NAME), o.COORDINATE.eq(h.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.eq("ERRORS"))
            .forEach(r -> out.add(held(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                new Value.Errors(), Optional.empty())));
    }

    /**
     * The occurrences off the records handed over: a column of one, its node id or the id of the node its
     * foreign key names, or the record itself, or the node id of each where a producer hands them over.
     */
    private static void offRecords(StoreHandle store, List<Occurrence> out) {
        var h = GRAPHITRON_OCCURRENCE_HELD_READ;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var cr = GRAPHITRON_OCCURRENCE_COLUMN_READ;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var t = SQL_TABLE;
        var sc = SQL_SCHEMA;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var nodes = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(node -> nodes.put(node.typeName(), node));
        var foreign = foreignKeys(store);
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome(o), f.IS_LIST, f.NON_NULL, h.ANSWERED_BY,
                sc.TABLES_CLASS_FQN, t.JOOQ_NAME, c.JOOQ_NAME, cr.ANSWERS, f.NAMED_TYPE, n.NODE_TYPE_NAME,
                c.COLUMN_NAME)
            .from(h)
            .join(o).on(o.GRAPH_NAME.eq(h.GRAPH_NAME), o.COORDINATE.eq(h.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE))
            .join(t).on(t.SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(st.TABLE_SCHEMA),
                t.TABLE_NAME.eq(st.TABLE_NAME))
            .join(sc).on(sc.SOURCE_NAME.eq(t.SOURCE_NAME), sc.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .leftJoin(oc).on(oc.GRAPH_NAME.eq(o.GRAPH_NAME), oc.COORDINATE.eq(o.COORDINATE),
                h.ANSWERED_BY.eq("COLUMN"))
            .leftJoin(cr).on(cr.GRAPH_NAME.eq(oc.GRAPH_NAME), cr.COORDINATE.eq(oc.COORDINATE), cr.BOUND.eq(oc.BOUND))
            .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .leftJoin(n).on(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE),
                n.TABLE_SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), n.TABLE_SCHEMA.eq(st.TABLE_SCHEMA),
                n.TABLE_NAME.eq(st.TABLE_NAME), h.ANSWERED_BY.in("NODE_ID", "HANDED_NODE_ID"))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.in("COLUMN", "NODE_ID", "HANDED_NODE_ID", "RECORD"))
            .forEach(r -> out.add(held(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                switch (r.value7()) {
                    case "COLUMN" -> new Value.Column(r.value8(), r.value9(), r.value10(), r.value14(),
                        answer(r.value1(), r.value11(), r.value12()));
                    case "NODE_ID" -> foreign.containsKey(r.value1())
                        ? new Value.Id(NodeIdHelperNames.encode(foreign.get(r.value1()).nodeType()), r.value8(),
                            r.value9(), foreign.get(r.value1()).columns())
                        : ownId(r.value1(), r.value13(), nodes);
                    case "HANDED_NODE_ID" -> new Value.HandedId(ownId(r.value1(), r.value13(), nodes),
                        Boolean.TRUE.equals(r.value5()));
                    default -> new Value.Itself();
                }, Optional.empty())));
    }

    /** The id of a record that is itself a row of the node {@code nodeType}'s table. */
    private static Value.Id ownId(String coordinate, String nodeType, Map<String, NodeIdEncoderQuery.Node> nodes) {
        var node = Objects.requireNonNull(nodes.get(nodeType), () -> coordinate
            + " encodes the node id of " + nodeType + ", whose encoder the store states no inputs for");
        return new Value.Id(NodeIdHelperNames.encode(node.typeName()), node.tablesClass(), node.tableField(),
            node.keyColumns().stream().map(ColumnRef::javaName).toList());
    }

    /** A node a foreign key names: its type, and the key's own columns in the order of the node's. */
    private record ForeignKey(String nodeType, List<String> columns) {}

    /** The node ids whose every key column the table their path departs holds, by occurrence. */
    private static Map<String, ForeignKey> foreignKeys(StoreHandle store) {
        var h = GRAPHITRON_OCCURRENCE_HELD_READ;
        var nc = GRAPHITRON_OCCURRENCE_NODE_ID_CARRIED;
        var c = SQL_COLUMN;
        var out = new HashMap<String, ForeignKey>();
        store.dsl()
            .select(nc.COORDINATE, nc.NODE_TYPE_NAME, c.JOOQ_NAME)
            .from(h)
            .join(nc).on(nc.GRAPH_NAME.eq(h.GRAPH_NAME), nc.COORDINATE.eq(h.COORDINATE))
            .join(c).on(c.SOURCE_NAME.eq(nc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(nc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(nc.TABLE_NAME), c.COLUMN_NAME.eq(nc.COLUMN_NAME))
            .where(h.GRAPH_NAME.eq(store.graphName()), h.ANSWERED_BY.eq("NODE_ID"))
            .orderBy(nc.COORDINATE, nc.POSITION)
            .fetchGroups(nc.COORDINATE)
            .forEach((coordinate, rows) ->
                out.put(coordinate, new ForeignKey(rows.getFirst().value2(), rows.getValues(c.JOOQ_NAME))));
        return out;
    }

    /**
     * Adds to each field of {@code byType} its occurrences under the rows {@code units} select, read as
     * each unit projects it: a column of the unit's table or a pivot's slot by its name, an id of the
     * columns packed, what the unit selects under the field's result key, or the nested object.
     */
    private static void offRows(StoreHandle store, Collection<ProjectionQuery.Unit> units, ConstructEmission constructs,
                                Map<String, Map<String, List<Occurrence>>> byType) {
        var rows = new ArrayList<Row>();
        for (var unit : units) {
            collect(unit, null, unit.arms(), rows);
        }
        rows.removeIf(row -> constructs.typeFields().containsKey(row.arm().declaringType())
            || !byType.getOrDefault(row.arm().declaringType(), Map.of()).containsKey(row.arm().field()));
        if (rows.isEmpty()) {
            return;
        }
        var cr = GRAPHITRON_OCCURRENCE_COLUMN_READ;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var answers = new HashMap<String, Answer>();
        store.dsl().select(cr.COORDINATE, cr.ANSWERS, f.NAMED_TYPE)
            .from(cr)
            .join(o).on(o.GRAPH_NAME.eq(cr.GRAPH_NAME), o.COORDINATE.eq(cr.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .where(cr.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> answers.put(r.value1(), answer(r.value1(), r.value2(), r.value3())));
        var encoders = new HashMap<String, String>();
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        store.dsl().select(n.COORDINATE, n.NODE_TYPE_NAME).from(n).where(n.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> encoders.put(r.value1(), NodeIdHelperNames.encode(r.value2())));
        var fn = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
        store.dsl().select(fn.COORDINATE, fn.TYPE_ID).from(fn).where(fn.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> encoders.put(r.value1(), NodeIdHelperNames.encodeForeign(r.value2())));
        for (var row : rows) {
            var arm = row.arm();
            var coordinate = row.unit().type() + "." + String.join(".", arm.chain());
            byType.get(arm.declaringType()).get(arm.field()).add(new Occurrence(coordinate, arm.declaringType(),
                arm.field(), value(row, constructs, answers.getOrDefault(arm.coordinate(), new Answer.Direct()),
                    encoders.get(arm.coordinate())),
                Optional.empty(), true, false, arm.nonNull() && arm.listDepth() > 0));
        }
    }

    /** One arm of a unit, and the pivot whose slot it is, null for any other. */
    private record Row(ProjectionQuery.Unit unit, PivotQuery.Pivot pivot, ProjectionQuery.Arm arm) {}

    private static void collect(ProjectionQuery.Unit unit, PivotQuery.Pivot pivot, List<ProjectionQuery.Arm> arms,
                                List<Row> rows) {
        for (var arm : arms) {
            rows.add(new Row(unit, pivot, arm));
            // What is under any other arm is held by what it hands over, not by the unit's row.
            if (arm.nesting() || arm.pivoted()) {
                collect(unit, arm.pivoted() ? arm.pivot() : null, arm.nested(), rows);
            }
        }
    }

    private static Value value(Row row, ConstructEmission constructs, Answer answer, String encoder) {
        var arm = row.arm();
        var table = row.unit().table();
        if (row.pivot() != null) {
            return new Value.Slot(row.pivot().slots().stream().filter(slot -> slot.field().equals(arm.field()))
                .findFirst().orElseThrow(() -> new IllegalStateException("Graphitron generator bug (held read): "
                    + arm.coordinate() + " is a field of a pivot that states no slot for it")).readName(), answer);
        }
        if (arm.nesting()) {
            var nested = NestingFetchers.occurrence(row.unit().type(), arm, constructs);
            return nested.absent() || nested.builds().isPresent() ? new Value.Nested(nested) : new Value.Itself();
        }
        if (!arm.nodeKeys().isEmpty()) {
            return new Value.Id(Objects.requireNonNull(encoder, () -> arm.coordinate()
                    + " packs a node's key columns, and the store states no node it is the id of"),
                table.constantsClassName(), table.javaFieldName(), arm.nodeKeys().stream().map(ProjectionQuery.Column::javaName).toList());
        }
        if ("COLUMN".equals(arm.reads()) && arm.pathOrigins().equals(List.of("EMPTY")) && arm.columns().size() == 1) {
            return new Value.Column(table.constantsClassName(), table.javaFieldName(), arm.columns().getFirst().javaName(),
                arm.columns().getFirst().sqlName(), answer);
        }
        return new Value.Selected(ProjectionEmitter.aliasPrefix(arm.aliasOwner()), answer);
    }

    private static Answer answer(String coordinate, String answers, String namedType) {
        return switch (answers) {
            case "VALUE" -> new Answer.Direct();
            case "DATABASE_LITERAL" -> new Answer.DatabaseLiteral();
            case "KNOWN_NAME" -> new Answer.KnownName(namedType);
            default -> throw new IllegalStateException("Graphitron generator bug (held read): " + coordinate
                + " answers its column as " + answers + ", which no arm renders");
        };
    }

    /** Whether what the occurrence {@code o} is read off is a producer's outcome: its parent occurrence is that producer's. */
    private static org.jooq.Field<Boolean> outcome(no.sikt.graphitron.model.tables.GraphitronOccurrence o) {
        var parent = GRAPHITRON_OCCURRENCE.as("parent");
        var pf = GRAPHITRON_FIELD.as("pf");
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        return field(exists(selectOne().from(parent)
            .join(pf).on(pf.GRAPH_NAME.eq(parent.GRAPH_NAME), pf.COORDINATE.eq(parent.ELEMENT_COORDINATE))
            .join(po).on(po.GRAPH_NAME.eq(pf.GRAPH_NAME), po.TYPE_NAME.eq(pf.TYPE_NAME),
                po.FIELD_NAME.eq(pf.FIELD_NAME))
            .where(parent.GRAPH_NAME.eq(o.GRAPH_NAME), parent.COORDINATE.eq(o.PARENT_COORDINATE))));
    }

    private static Occurrence held(String coordinate, String typeName, String fieldName, Boolean outcome,
                                   Boolean list, Boolean nonNull, Value value, Optional<Fills> fills) {
        return new Occurrence(coordinate, typeName, fieldName, value, fills, false, Boolean.TRUE.equals(outcome),
            Boolean.TRUE.equals(list) && Boolean.TRUE.equals(nonNull));
    }
}

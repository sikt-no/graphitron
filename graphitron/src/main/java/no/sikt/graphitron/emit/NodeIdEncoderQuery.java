package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_CONSTRUCTED_KEYED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_WRITTEN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_COMPONENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;

/**
 * The node id encoder's query: one row per node type of the graph, each with what its
 * {@code encode<TypeName>} and {@code decode<TypeName>} helpers are made of, and, in
 * {@link #readForeign}, one per field encoding another subgraph's node id. A node answers to its
 * wire type id and is keyed by its key columns, in key order, on the table it is bound to; that is
 * the whole of what the helpers bake in, so it is the whole of what this reads.
 *
 * <p>Every node in {@code graphitron_node} draws a row, a federation stub included: a stub's id binds,
 * encodes and decodes like any node's, only {@code Query.node} passing it by. A node whose key resolved to no column is a defect the store states ({@code NODE_WITHOUT_KEY},
 * {@code NODE_KEY_COLUMN_UNRESOLVED}), so no graph that generates has one.
 */
public final class NodeIdEncoderQuery {

    /**
     * One node type: its name, the wire type id its ids carry, the {@code Tables} class and field its
     * table is reached through, and its key columns in key order.
     */
    public record Node(String typeName, String typeId, String tablesClass, String tableField,
                       List<ColumnRef> keyColumns) {
        public Node {
            keyColumns = List.copyOf(keyColumns);
        }
    }

    /**
     * One field encoding the id of a node another subgraph owns, from columns of its own row: the
     * field's declared coordinate, the typeId the owner encodes under, and the parent table's columns
     * in key order. Its helper is {@code encodeForeign<typeId>} over those columns' types, a
     * {@link ForeignShape} of its own.
     */
    public record Foreign(String coordinate, String typeId, List<ColumnRef> keyColumns) {
        public Foreign {
            keyColumns = List.copyOf(keyColumns);
        }
    }

    private NodeIdEncoderQuery() {}

    /** The graph's nodes, in type name order. */
    public static List<Node> read(StoreHandle store) {
        var n = GRAPHITRON_NODE;
        var tt = GRAPHITRON_TABLETYPE;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var k = GRAPHITRON_NODE_KEYCOLUMN;
        var c = SQL_COLUMN;
        return store.dsl()
            .select(n.TYPE_NAME, n.TYPE_ID, s.TABLES_CLASS_FQN, t.JOOQ_NAME,
                multiset(select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                    .from(k)
                    .join(c).on(c.SOURCE_NAME.eq(k.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                        c.TABLE_NAME.eq(k.TABLE_NAME), c.COLUMN_NAME.eq(k.COLUMN_NAME))
                    .where(k.GRAPH_NAME.eq(n.GRAPH_NAME), k.TYPE_NAME.eq(n.TYPE_NAME))
                    .orderBy(k.POSITION))
                    .convertFrom(r -> r.map(c4 -> new ColumnRef(c4.value1(), c4.value2(), c4.value3(), c4.value4()))))
            .from(n)
            .join(tt).on(tt.GRAPH_NAME.eq(n.GRAPH_NAME), tt.TYPE_NAME.eq(n.TYPE_NAME))
            .join(t).on(t.SOURCE_NAME.eq(tt.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA),
                t.TABLE_NAME.eq(tt.TABLE_NAME))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(n.GRAPH_NAME.eq(store.graphName()))
            .orderBy(n.TYPE_NAME)
            .fetch(r -> new Node(r.value1(), r.value2(), r.value3(), r.value4(), r.value5()));
    }

    /**
     * The fields encoding another subgraph's node id, one row per declared field in coordinate order,
     * for the walk to classify. Driven from the field's first occurrence: every occurrence of one
     * declaration reads the same parent table, so the store binds them alike.
     */
    public static List<Foreign> readForeign(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
        var o2 = GRAPHITRON_OCCURRENCE.as("o2");
        var f2 = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID.as("f2");
        var k = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        var c = SQL_COLUMN;
        return store.dsl()
            .select(o.ELEMENT_COORDINATE, f.TYPE_ID,
                multiset(select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                    .from(k)
                    .join(c).on(c.SOURCE_NAME.eq(k.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                        c.TABLE_NAME.eq(k.TABLE_NAME), c.COLUMN_NAME.eq(k.COLUMN_NAME))
                    .where(k.GRAPH_NAME.eq(f.GRAPH_NAME), k.COORDINATE.eq(f.COORDINATE), k.BOUND.eq(f.BOUND))
                    .orderBy(k.POSITION))
                    .convertFrom(r -> r.map(c4 -> new ColumnRef(c4.value1(), c4.value2(), c4.value3(), c4.value4()))))
            .from(f)
            .join(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.COORDINATE.eq(f.COORDINATE))
            .where(f.GRAPH_NAME.eq(store.graphName()),
                f.COORDINATE.eq(select(min(f2.COORDINATE)).from(f2)
                    .join(o2).on(o2.GRAPH_NAME.eq(f2.GRAPH_NAME), o2.COORDINATE.eq(f2.COORDINATE))
                    .where(f2.GRAPH_NAME.eq(f.GRAPH_NAME), o2.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE))))
            .orderBy(o.ELEMENT_COORDINATE)
            .fetch(r -> new Foreign(r.value1(), r.value2(), r.value3()));
    }

    /**
     * One interface or union a {@code @nodeId(typeName:)} names: its name and its member nodes, each
     * the typename a judgement answers and the wire type id that names it, in member name order.
     */
    public record Container(String name, List<Member> members) {
        public Container {
            members = List.copyOf(members);
        }
    }

    /** One member node of a {@link Container}: its typename and wire type id. */
    public record Member(String typeName, String typeId) {}

    /**
     * The interfaces and unions some {@code @nodeId(typeName:)} names, each with its member nodes, in
     * container name order: what each {@code memberOf<Container>} judgement accepts. A member that is
     * no node is the defect's to refuse, so it is not a candidate here.
     */
    public static List<Container> readContainers(StoreHandle store) {
        var k = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        var cl = GRAPHITRON_BINDING_CLAIM;
        var m = GRAPHITRON_TYPE_MEMBER;
        var n = GRAPHITRON_NODE;
        var ot = GRAPHITRON_NODE_OVER_TABLE;
        var named = selectDistinct(cl.GRAPH_NAME, cl.NAMED)
            .from(k)
            .join(cl).on(cl.GRAPH_NAME.eq(k.GRAPH_NAME), cl.COORDINATE.eq(k.COORDINATE), cl.KIND.eq(k.KIND),
                cl.CLAIMER.eq(k.CLAIMER))
            .where(k.GRAPH_NAME.eq(store.graphName()))
            .asTable("named");
        var graph = named.field(cl.GRAPH_NAME);
        var container = named.field(cl.NAMED);
        return store.dsl()
            .select(container,
                multiset(select(n.TYPE_NAME, n.TYPE_ID)
                    .from(m)
                    .join(n).on(n.GRAPH_NAME.eq(m.GRAPH_NAME), n.TYPE_NAME.eq(m.MEMBER_TYPE_NAME))
                    // A container's members are encoded off a bound row; a constructed node is no member.
                    .join(ot).on(ot.GRAPH_NAME.eq(n.GRAPH_NAME), ot.TYPE_NAME.eq(n.TYPE_NAME))
                    .where(m.GRAPH_NAME.eq(graph), m.CONTAINER_NAME.eq(container))
                    .orderBy(n.TYPE_NAME))
                    .convertFrom(r -> r.map(r2 -> new Member(r2.value1(), r2.value2()))))
            .from(named)
            .orderBy(container)
            .fetch(r -> new Container(r.value1(), r.value2()))
            .stream()
            .filter(c -> !c.members().isEmpty())
            .toList();
    }

    /**
     * One {@code encodeForeign<typeId>} helper: the typeId and the binding types of its key columns
     * in key order, the shape its overload takes.
     */
    public record ForeignShape(String typeId, List<String> bindingTypes) {
        public ForeignShape {
            bindingTypes = List.copyOf(bindingTypes);
        }
    }

    /**
     * The encoder's foreign helpers, one row per typeId and key shape however many fields encode
     * under it, in typeId and shape order: each binding's key spelt as its binding types in key
     * order, and each node id field of a type a {@code @construct} builds, a foreign one or a
     * constructed node's own, spelt as its key slots' component types, since it encodes the record's
     * components under any parent rather than a bound row's columns; the distinct pairs of those
     * taken.
     */
    public static List<ForeignShape> readForeignShapes(StoreHandle store) {
        var f = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID;
        var k = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        var c = SQL_COLUMN;
        var shape = org.jooq.impl.DSL.field("group_concat({0}, ' ' order by {1})", String.class, c.BINDING_TYPE, k.POSITION)
            .as("shape");
        var perBinding = select(f.TYPE_ID, shape)
            .from(f)
            .join(k).on(k.GRAPH_NAME.eq(f.GRAPH_NAME), k.COORDINATE.eq(f.COORDINATE), k.BOUND.eq(f.BOUND))
            .join(c).on(c.SOURCE_NAME.eq(k.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                c.TABLE_NAME.eq(k.TABLE_NAME), c.COLUMN_NAME.eq(k.COLUMN_NAME))
            .where(f.GRAPH_NAME.eq(store.graphName()))
            .groupBy(f.COORDINATE, f.BOUND, f.TYPE_ID)
            .asTable("per_binding");
        var typeId = perBinding.field(f.TYPE_ID);
        var types = perBinding.field(shape);
        var fd = GRAPHITRON_FIELD;
        var sl = GRAPHITRON_ELEMENT_SLOT;
        var cc = GRAPHITRON_CONSTRUCT_COMPONENT;
        var ti = GRAPHITRON_CONSTRUCTED_ID_TYPE_ID;
        var builtTypeId = ti.TYPE_ID.as("type_id");
        var builtShape = org.jooq.impl.DSL.field("group_concat({0}, ' ' order by {1})", String.class, cc.JAVA_TYPE, sl.POSITION)
            .as("shape");
        var perBuilt = select(builtTypeId, builtShape)
            .from(ti)
            .join(fd).on(fd.GRAPH_NAME.eq(ti.GRAPH_NAME), fd.COORDINATE.eq(ti.COORDINATE))
            .join(sl).on(sl.GRAPH_NAME.eq(fd.GRAPH_NAME), sl.COORDINATE.eq(fd.COORDINATE))
            .join(cc).on(cc.GRAPH_NAME.eq(fd.GRAPH_NAME), cc.TYPE_NAME.eq(fd.TYPE_NAME), cc.SLOT.eq(sl.SPELLING))
            .where(ti.GRAPH_NAME.eq(store.graphName()))
            .groupBy(ti.COORDINATE, ti.TYPE_ID)
            .asTable("per_built");
        var builtId = perBuilt.field(builtTypeId.getName(), String.class);
        var builtTypes = perBuilt.field(builtShape.getName(), String.class);
        var shapes = new java.util.TreeSet<ForeignShape>(java.util.Comparator.comparing(ForeignShape::typeId)
            .thenComparing(sh -> String.join(" ", sh.bindingTypes())));
        store.dsl()
            .selectDistinct(typeId, types)
            .from(perBinding)
            .fetch(r -> new ForeignShape(r.value1(), List.of(r.value2().split(" "))))
            .forEach(shapes::add);
        store.dsl()
            .selectDistinct(builtId, builtTypes)
            .from(perBuilt)
            .fetch(r -> new ForeignShape(r.value1(), List.of(r.value2().split(" "))))
            .forEach(shapes::add);
        return List.copyOf(shapes);
    }

    /**
     * A node a {@code @construct} builds, as its ids decode: its type name and type id, and its key
     * slots in key order, each with the Java type its component holds.
     */
    public record ConstructedNode(String typeName, String typeId, List<KeySlot> slots) {
        public ConstructedNode {
            slots = List.copyOf(slots);
        }
    }

    /** One key slot of a {@link ConstructedNode}: its name and its component's Java type. */
    public record KeySlot(String name, String javaType) {}

    /**
     * The nodes a {@code @construct} builds whose every key slot a construct fills, as
     * {@code graphitron_node_constructed_keyed} states them, in type order, so the encoder can decode an
     * id of one into its key slots' values: a node with an unfilled slot is {@code NODE_KEY_SLOT_UNFILLED}'s
     * and decodes nowhere.
     */
    public static List<ConstructedNode> readConstructed(StoreHandle store) {
        var k = GRAPHITRON_NODE_CONSTRUCTED_KEYED;
        var g = GRAPHITRON_NODE;
        var w = GRAPHITRON_NODE_KEY_WRITTEN;
        var cc = GRAPHITRON_CONSTRUCT_COMPONENT;
        var slots = new java.util.LinkedHashMap<String, java.util.List<KeySlot>>();
        var typeIds = new java.util.HashMap<String, String>();
        store.dsl()
            .select(k.TYPE_NAME, g.TYPE_ID, w.SPELLING, cc.JAVA_TYPE)
            .from(k)
            .join(g).on(g.GRAPH_NAME.eq(k.GRAPH_NAME), g.TYPE_NAME.eq(k.TYPE_NAME))
            .join(w).on(w.GRAPH_NAME.eq(k.GRAPH_NAME), w.TYPE_NAME.eq(k.TYPE_NAME))
            .join(cc).on(cc.GRAPH_NAME.eq(w.GRAPH_NAME), cc.TYPE_NAME.eq(w.TYPE_NAME), cc.SLOT.eq(w.SPELLING))
            .where(k.GRAPH_NAME.eq(store.graphName()))
            .orderBy(k.TYPE_NAME, w.POSITION)
            .forEach(r -> {
                typeIds.put(r.value1(), r.value2());
                slots.computeIfAbsent(r.value1(), t -> new java.util.ArrayList<>()).add(new KeySlot(r.value3(), r.value4()));
            });
        var out = new java.util.ArrayList<ConstructedNode>();
        slots.forEach((type, keySlots) -> out.add(new ConstructedNode(type, typeIds.get(type), keySlots)));
        return List.copyOf(out);
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_READER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * {@link HeldReadEmitter}'s query: every field read off what its parent holds, an object or a jOOQ record
 * handed over, reading no table. Off an object it is the member
 * {@code graphitron_occurrence_binding_value} states, or the object itself where it passes through; off a
 * record its column, answered as {@code graphitron_occurrence_column_read} states, the record's own node
 * id, or the record itself for a nested object. One row per occurrence.
 *
 * <p>A field of a type also read as a statement's own row has none here, {@code graphitron_reader} stating
 * one read for a type of one shape, and nor has one with arguments: a getter may take them, which is no
 * read slot, so the no-argument member the store states may not be the one it reads. A
 * {@code @construct} field has none, its value built off the object by {@link ConstructEmission}'s
 * emitters. A field reading records by their keys is a child load ({@link ChildLoadQuery}), and one a
 * producer's own records are read for, their node ids or the errors in their place, a handed child
 * ({@link HandedChildQuery}).
 */
public final class HeldReadQuery {

    private HeldReadQuery() {}

    /** What an occurrence's value is of what its parent holds. */
    public sealed interface Value {
        /** What the method {@code method} of the class {@code className} returns. */
        record Member(String className, String method) implements Value {
            public Member {
                Objects.requireNonNull(className, "className");
                Objects.requireNonNull(method, "method");
            }
        }

        /** The object or record itself. */
        record Itself() implements Value {}

        /**
         * The column {@code column} of the record, a row of the table {@code tableField} of the
         * {@code Tables} class {@code tablesClass}, answered as {@code answer} says.
         */
        record Column(String tablesClass, String tableField, String column, Answer answer) implements Value {
            public Column {
                Objects.requireNonNull(tablesClass, "tablesClass");
                Objects.requireNonNull(tableField, "tableField");
                Objects.requireNonNull(column, "column");
                Objects.requireNonNull(answer, "answer");
            }
        }

        /** The record's own id as {@code node}, packed from its key columns. */
        record Id(NodeIdEncoderQuery.Node node) implements Value {
            public Id {
                Objects.requireNonNull(node, "node");
            }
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

    /**
     * One occurrence: its coordinate, the type and field it is of, its value, whether its parent is an
     * outcome, what it holds a success of it, and whether the field is a non-null list, which answers empty
     * rather than null where there is none.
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

        /**
         * Whether every occurrence of {@code typeName}'s field {@code fieldName} has one value, so the
         * parent's value alone answers it; false where the store states none for the field.
         */
        public boolean readsAlike(String typeName, String fieldName) {
            return at(typeName, fieldName).stream().map(Occurrence::value).distinct().count() == 1;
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
        var ns = GRAPHITRON_OCCURRENCE_NESTING;
        var st = GRAPHITRON_OCCURRENCE_SOURCE_TABLE;
        var s = GRAPHITRON_OCCURRENCE_SOURCE;
        var cr = GRAPHITRON_OCCURRENCE_COLUMN_READ;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var t = SQL_TABLE;
        var sc = SQL_SCHEMA;
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE_OVER_TABLE;
        var a = GRAPHITRON_ARGUMENT;
        var path = GRAPHITRON_PATH;
        var claim = GRAPHITRON_BINDING_CLAIM;
        var pp = GRAPHITRON_OCCURRENCE_PRODUCER;
        var parent = GRAPHITRON_OCCURRENCE.as("parent");
        var pf = GRAPHITRON_FIELD.as("pf");
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        // The object is a producer's outcome where the parent occurrence is that producer's.
        var outcome = field(exists(selectOne().from(parent)
            .join(pf).on(pf.GRAPH_NAME.eq(parent.GRAPH_NAME), pf.COORDINATE.eq(parent.ELEMENT_COORDINATE))
            .join(po).on(po.GRAPH_NAME.eq(pf.GRAPH_NAME), po.TYPE_NAME.eq(pf.TYPE_NAME),
                po.FIELD_NAME.eq(pf.FIELD_NAME))
            .where(parent.GRAPH_NAME.eq(o.GRAPH_NAME), parent.COORDINATE.eq(o.PARENT_COORDINATE))));
        // A getter taking the arguments is no member the store states, so it states none for the field.
        var noArguments = notExists(selectOne().from(a)
            .where(a.GRAPH_NAME.eq(f.GRAPH_NAME), a.TYPE_NAME.eq(f.TYPE_NAME), a.FIELD_NAME.eq(f.FIELD_NAME)));
        // What is held passes through to a @construct too, which builds the field's value off it.
        var noConstruct = notExists(selectOne().from(claim)
            .where(claim.GRAPH_NAME.eq(o.GRAPH_NAME), claim.COORDINATE.eq(o.ELEMENT_COORDINATE),
                claim.KIND.eq("CONSTRUCT")));
        var held = o.GRAPH_NAME.eq(store.graphName()).and(o.KIND.eq("FIELD")).and(noArguments).and(noConstruct);
        var out = new ArrayList<Occurrence>();
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome, f.IS_LIST, f.NON_NULL,
                v.SOURCE_CLASS, v.SLOT_METHOD_NAME)
            .from(o)
            .join(v).on(v.GRAPH_NAME.eq(o.GRAPH_NAME), v.COORDINATE.eq(o.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(rd).on(rd.GRAPH_NAME.eq(f.GRAPH_NAME), rd.TYPE_NAME.eq(f.TYPE_NAME),
                rd.FIELD_NAME.eq(f.FIELD_NAME), rd.READS.eq("ACCESSOR"))
            .where(held)
            .forEach(r -> out.add(occurrence(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                r.value8() == null ? new Value.Itself() : new Value.Member(r.value7(), r.value8()))));
        var nodes = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(node -> nodes.put(node.typeName(), node));
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, outcome, f.IS_LIST, f.NON_NULL,
                sc.TABLES_CLASS_FQN, t.JOOQ_NAME, c.JOOQ_NAME, cr.ANSWERS, f.NAMED_TYPE, n.NODE_TYPE_NAME)
            .from(o)
            .join(s).on(s.GRAPH_NAME.eq(o.GRAPH_NAME), s.COORDINATE.eq(o.COORDINATE), s.TABLES.eq("ONE"))
            .join(st).on(st.GRAPH_NAME.eq(o.GRAPH_NAME), st.COORDINATE.eq(o.COORDINATE), st.BASIS.eq("HANDED"))
            .join(t).on(t.SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(st.TABLE_SCHEMA),
                t.TABLE_NAME.eq(st.TABLE_NAME))
            .join(sc).on(sc.SOURCE_NAME.eq(t.SOURCE_NAME), sc.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(rd).on(rd.GRAPH_NAME.eq(f.GRAPH_NAME), rd.TYPE_NAME.eq(f.TYPE_NAME),
                rd.FIELD_NAME.eq(f.FIELD_NAME), rd.READS.eq("ACCESSOR"))
            .leftJoin(ns).on(ns.GRAPH_NAME.eq(o.GRAPH_NAME), ns.COORDINATE.eq(o.COORDINATE))
            .leftJoin(oc).on(oc.GRAPH_NAME.eq(o.GRAPH_NAME), oc.COORDINATE.eq(o.COORDINATE))
            .leftJoin(cr).on(cr.GRAPH_NAME.eq(oc.GRAPH_NAME), cr.COORDINATE.eq(oc.COORDINATE), cr.BOUND.eq(oc.BOUND))
            .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .leftJoin(n).on(n.GRAPH_NAME.eq(o.GRAPH_NAME), n.COORDINATE.eq(o.COORDINATE),
                n.TABLE_SOURCE_NAME.eq(st.TABLE_SOURCE_NAME), n.TABLE_SCHEMA.eq(st.TABLE_SCHEMA),
                n.TABLE_NAME.eq(st.TABLE_NAME),
                // Of the records a producer hands its own payload the id is a handed child's.
                notExists(selectOne().from(pp)
                    .where(pp.GRAPH_NAME.eq(o.GRAPH_NAME), pp.COORDINATE.eq(o.PARENT_COORDINATE))))
            .where(held,
                // The record's own column, id or nested object: what a path reaches is another row's.
                exists(selectOne().from(path)
                    .where(path.GRAPH_NAME.eq(o.GRAPH_NAME), path.COORDINATE.eq(o.COORDINATE),
                        path.ORIGIN.eq("EMPTY"))),
                ns.COORDINATE.isNotNull().or(cr.COORDINATE.isNotNull()).or(n.COORDINATE.isNotNull()))
            .forEach(r -> {
                Value value;
                if (r.value10() != null) {
                    value = new Value.Column(r.value7(), r.value8(), r.value9(), switch (r.value10()) {
                        case "VALUE" -> new Answer.Direct();
                        case "DATABASE_LITERAL" -> new Answer.DatabaseLiteral();
                        case "KNOWN_NAME" -> new Answer.KnownName(r.value11());
                        default -> throw new IllegalStateException("Graphitron generator bug (held read): "
                            + r.value1() + " answers its column as " + r.value10() + ", which no arm renders");
                    });
                } else if (r.value12() != null) {
                    value = new Value.Id(Objects.requireNonNull(nodes.get(r.value12()), () -> r.value1()
                        + " encodes the node id of " + r.value12() + ", whose encoder the store states no inputs for"));
                } else {
                    value = new Value.Itself();
                }
                out.add(occurrence(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(), value));
            });
        var byType = new TreeMap<String, Map<String, List<Occurrence>>>();
        out.stream().sorted(Comparator.comparing(Occurrence::coordinate)).forEach(occurrence ->
            byType.computeIfAbsent(occurrence.typeName(), k -> new TreeMap<>())
                .computeIfAbsent(occurrence.fieldName(), k -> new ArrayList<>()).add(occurrence));
        return new Rows(byType);
    }

    private static Occurrence occurrence(String coordinate, String typeName, String fieldName, Boolean outcome,
                                         Boolean list, Boolean nonNull, Value value) {
        return new Occurrence(coordinate, typeName, fieldName, value, Boolean.TRUE.equals(outcome),
            Boolean.TRUE.equals(list) && Boolean.TRUE.equals(nonNull));
    }
}

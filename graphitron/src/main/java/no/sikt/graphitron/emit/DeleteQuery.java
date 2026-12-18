package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BUILT_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CARDINALITY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

/**
 * {@link DeleteEmitter}'s query: every {@code @mutation(typeName: DELETE)} field, with the argument it
 * builds into the written table's jOOQ record, the columns it matches rows by and what it hands back.
 * The store states the write ({@code graphitron_occurrence_producer_write}, kind {@code DELETE}), the
 * record the argument is built into ({@code graphitron_occurrence_built_class}, read through
 * {@link BuildQuery#writes}), the key its input covers ({@code graphitron_occurrence_identifying_write_key}),
 * the columns its statement matches on ({@code graphitron_occurrence_identifying_write_clause}'s
 * {@code WHERE} rows), the columns several inputs bind, which must agree
 * ({@code graphitron_occurrence_identifying_write_overlap}), what a key matching no row reads as
 * ({@code graphitron_occurrence_identifying_write}), how many rows it answers, at most one or a list
 * ({@code graphitron_occurrence_producer_cardinality}), the columns its RETURNING carries
 * ({@code graphitron_occurrence_producer_write_returning}), and the answer: the node ids of the rows
 * deleted ({@code graphitron_occurrence_node_id_type}), or a payload of them and its errors fields.
 *
 * <p>Admission is those facts being present. Whether the schema is valid is the build's question,
 * answered by the store's defects before anything is emitted; this query reads no defect. A delete
 * whose input covers a key and the store states no reading of a miss for is one the store refuses, and
 * states no row here.
 */
public final class DeleteQuery {

    private DeleteQuery() {}

    /**
     * One delete: its coordinate and field, the argument built into the written table's record and
     * whether it is a list, how the record is built, the written table, the columns its statement
     * matches rows by, the key among them, the columns its RETURNING carries, what a key matching no
     * row reads as, and the answer.
     *
     * @param match   the columns the statement's {@code WHERE} compares, the key's and the filter's, each
     *                once, in the written table's column order
     * @param key     the columns of the key the input covers, in the written table's column order; empty
     *                where it covers none, and the delete removes every row its filter matches
     * @param agree   the columns several input fields bind, each checked to agree before anything is
     *                deleted, in the written table's column order
     * @param onMiss  what a key matching no row reads as; empty where the input covers no key
     * @param many    whether the delete answers a list, {@code MANY} in
     *                {@code graphitron_occurrence_producer_cardinality}, rather than at most one row;
     *                {@code argumentList} is the input's shape, which need not agree
     */
    public record Row(String coordinate, String typeName, String fieldName, String argumentName,
                      boolean argumentList, BuildQuery.Result.Columns build, LiftQuery.Table table,
                      List<LiftQuery.KeyColumn> match, List<LiftQuery.KeyColumn> key,
                      List<LiftQuery.KeyColumn> agree, List<LiftQuery.KeyColumn> returning,
                      Optional<OnMiss> onMiss, boolean many, Answer answer) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(argumentName, "argumentName");
            Objects.requireNonNull(build, "build");
            Objects.requireNonNull(table, "table");
            match = List.copyOf(match);
            key = List.copyOf(key);
            agree = List.copyOf(agree);
            returning = List.copyOf(returning);
            Objects.requireNonNull(onMiss, "onMiss");
            Objects.requireNonNull(answer, "answer");
        }

        /** The method name the delete's own parts are emitted under. */
        public String name() {
            return fieldName;
        }

        /**
         * The name of the delete's body, the method its frame calls: the field's name and {@code Call},
         * so it stands apart from the fetcher named after the field.
         */
        public String bodyName() {
            return fieldName + "Call";
        }

        /** Whether the delete removes every row its filter matches: its input covers no key. */
        public boolean broadcast() {
            return key.isEmpty();
        }

    }

    /** What a key the input names that matches no row reads as. */
    public enum OnMiss {
        /** The key is answered as the input sent it: the row is taken as already deleted. */
        ANSWER_INPUT_KEY,
        /** The call fails and the transaction rolls back. */
        FAIL
    }

    /** What a delete hands back. */
    public sealed interface Answer {

        /** The node ids of the rows deleted, one or a list. */
        record Ids(NodeIdEncoderQuery.Node node, boolean list) implements Answer {}

        /**
         * A payload, holding the rows deleted: its fields encoding their node ids, and its errors
         * fields, each by name in declaration order.
         */
        record Payload(String typeName, List<IdField> ids, List<String> errors) implements Answer {
            public Payload {
                ids = List.copyOf(ids);
                errors = List.copyOf(errors);
            }

            /** Every field of the payload by name: the id fields, then the errors fields. */
            public List<String> fieldNames() {
                var out = new ArrayList<String>();
                ids.forEach(i -> out.add(i.fieldName()));
                out.addAll(errors);
                return List.copyOf(out);
            }
        }
    }

    /** A payload field encoding the node ids of the rows deleted, one or a list. */
    public record IdField(String fieldName, NodeIdEncoderQuery.Node node, boolean list) {}

    private record Delete(String coordinate, String typeName, String fieldName, String namedType, boolean list,
                          String shape, String argumentCoordinate, String argumentName, boolean argumentList,
                          boolean many, LiftQuery.Table table) {}

    /**
     * Every delete with what its fetchers are rendered from beside it: the frames, the connections the
     * store states and the tenant column's Java type. {@code fields} is every delete's field by its
     * coordinate, those the store refuses among them, which state no row.
     */
    public record Rows(List<Row> rows, Set<String> fields, Map<String, FrameQuery.Row> frames,
                       Map<String, ConnectionQuery.Row> connections, Optional<String> tenantType) {
        public Rows {
            rows = List.copyOf(rows);
            fields = Set.copyOf(fields);
            frames = Map.copyOf(frames);
            connections = Map.copyOf(connections);
            Objects.requireNonNull(tenantType, "tenantType");
        }

        /** No delete, for a caller with no store. */
        public static Rows empty() {
            return new Rows(List.of(), Set.of(), Map.of(), Map.of(), Optional.empty());
        }

        /** The connection the store states for the occurrence at {@code coordinate}, where it states one. */
        public Optional<ConnectionQuery.Row> connectionFor(String coordinate) {
            return Optional.ofNullable(connections.get(coordinate));
        }

        /** The delete at {@code typeName.fieldName}, where there is one. */
        public Optional<Row> at(String typeName, String fieldName) {
            return rows.stream().filter(r -> r.typeName().equals(typeName) && r.fieldName().equals(fieldName))
                .findFirst();
        }

        /** The frame of {@code row}, which every delete at a root has. */
        public FrameQuery.Row frameFor(Row row) {
            var frame = frames.get(row.coordinate());
            if (frame == null) {
                throw new IllegalStateException("Graphitron generator bug (delete): the store states no frame for "
                    + row.coordinate());
            }
            return frame;
        }

        /**
         * The payload types whose fields the store renders, each with its fields in declaration order,
         * read off the first delete returning each.
         */
        public Map<String, List<String>> payloadFields() {
            var out = new java.util.TreeMap<String, List<String>>();
            for (var row : rows) {
                if (row.answer() instanceof Answer.Payload payload) {
                    out.computeIfAbsent(payload.typeName(), k -> payload.fieldNames());
                }
            }
            return out;
        }

        /** The first delete returning the payload {@code typeName}. */
        public Optional<Row> payloadRenderedBy(String typeName) {
            return rows.stream()
                .filter(r -> r.answer() instanceof Answer.Payload p && p.typeName().equals(typeName))
                .findFirst();
        }
    }

    /** Every delete, with what its fetchers are rendered from. */
    public static Rows framed(StoreHandle store) {
        var frames = new HashMap<String, FrameQuery.Row>();
        FrameQuery.read(store).forEach(f -> frames.put(f.coordinate(), f));
        var fields = new java.util.HashSet<String>();
        deletes(store).forEach(d -> fields.add(d.coordinate()));
        return new Rows(read(store), fields, frames, ConnectionQuery.read(store), ConnectionQuery.tenantType(store));
    }

    /**
     * Every delete the store states whole, in coordinate order. A delete the store stops short of, its
     * argument not built, a covered key's miss unread, or its answer not read off the rows deleted,
     * states no row: the store refuses it, by the defect of the stage owning the relation it lacks,
     * before anything is emitted.
     */
    public static List<Row> read(StoreHandle store) {
        var builds = BuildQuery.writes(store);
        var nodesByName = new HashMap<String, NodeIdEncoderQuery.Node>();
        NodeIdEncoderQuery.read(store).forEach(n -> nodesByName.put(n.typeName(), n));
        var nodes = InsertQuery.nodeTypes(store);
        var fields = InsertQuery.payloadFields(store, "DELETE");
        var returning = InsertQuery.returning(store, "DELETE");
        var matches = clauses(store);
        var keys = keys(store);
        var agreements = agreements(store);
        var misses = misses(store);
        var out = new ArrayList<Row>();
        for (var delete : deletes(store)) {
            var build = builds.get(delete.argumentCoordinate());
            var returned = returning.get(delete.coordinate());
            if (!(build instanceof BuildQuery.Result.Columns columns) || returned == null) {
                continue;
            }
            var match = matches.getOrDefault(delete.coordinate(), List.of());
            var key = keys.getOrDefault(delete.coordinate(), List.of());
            var onMiss = Optional.ofNullable(misses.get(delete.coordinate())).map(OnMiss::valueOf);
            if (!key.isEmpty() && onMiss.isEmpty() || match.isEmpty()) {
                continue;
            }
            Answer answer = switch (delete.shape()) {
                case "SCALAR" -> nodes.containsKey(delete.coordinate())
                    ? new Answer.Ids(InsertQuery.node(nodes, nodesByName, delete.coordinate()), delete.list())
                    : null;
                case "OBJECT" -> {
                    var ids = new ArrayList<IdField>();
                    var errors = new ArrayList<String>();
                    boolean unread = false;
                    for (var field : fields.getOrDefault(delete.coordinate(), List.of())) {
                        if (field.errors()) {
                            errors.add(field.fieldName());
                        } else if (nodes.containsKey(field.coordinate())) {
                            ids.add(new IdField(field.fieldName(),
                                InsertQuery.node(nodes, nodesByName, field.coordinate()), field.list()));
                        } else {
                            unread = true;
                        }
                    }
                    yield unread ? null : new Answer.Payload(delete.namedType(), ids, errors);
                }
                default -> null;
            };
            if (answer == null) {
                continue;
            }
            out.add(new Row(delete.coordinate(), delete.typeName(), delete.fieldName(), delete.argumentName(),
                delete.argumentList(), columns, delete.table(), match, key,
                agreements.getOrDefault(delete.coordinate(), List.of()), returned, onMiss, delete.many(),
                answer));
        }
        return List.copyOf(out);
    }

    /** The delete grain: each delete with its field, result, argument and table. */
    private static List<Delete> deletes(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var pc = GRAPHITRON_OCCURRENCE_PRODUCER_CARDINALITY;
        var a = GRAPHITRON_OCCURRENCE.as("argument");
        var ga = GRAPHITRON_ARGUMENT;
        var bc = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        return store.dsl()
            .select(w.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.NAMED_TYPE, f.IS_LIST,
                InsertQuery.answerShape(r.SHAPE, f.GRAPH_NAME, f.NAMED_TYPE), a.COORDINATE,
                a.NAME, ga.IS_LIST, pc.CARDINALITY, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, t.JOOQ_NAME,
                t.RECORD_CLASS_FQN)
            .from(w)
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(r).on(r.GRAPH_NAME.eq(w.GRAPH_NAME), r.COORDINATE.eq(w.COORDINATE))
            .join(pc).on(pc.GRAPH_NAME.eq(w.GRAPH_NAME), pc.COORDINATE.eq(w.COORDINATE))
            // The argument built into the written table's record.
            .join(a).on(a.GRAPH_NAME.eq(w.GRAPH_NAME), a.PARENT_COORDINATE.eq(w.COORDINATE),
                a.KIND.eq("FIELD_ARGUMENT"))
            .join(bc).on(bc.GRAPH_NAME.eq(a.GRAPH_NAME), bc.COORDINATE.eq(a.COORDINATE),
                bc.RECORD_SOURCE_NAME.eq(w.TABLE_SOURCE_NAME), bc.RECORD_SCHEMA.eq(w.TABLE_SCHEMA),
                bc.RECORD_TABLE.eq(w.TABLE_NAME))
            .join(ga).on(ga.GRAPH_NAME.eq(a.GRAPH_NAME), ga.COORDINATE.eq(a.ELEMENT_COORDINATE))
            .join(t).on(t.SOURCE_NAME.eq(w.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(w.TABLE_SCHEMA),
                t.TABLE_NAME.eq(w.TABLE_NAME))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq("DELETE"))
            .orderBy(w.COORDINATE)
            .fetch(rec -> new Delete(rec.value1(), rec.value2(), rec.value3(), rec.value4(), rec.value5(),
                rec.value6(), rec.value7(), rec.value8(), rec.value9(), "MANY".equals(rec.value10()),
                new LiftQuery.Table(rec.value11(), rec.value12(), rec.value13(), rec.value14(), rec.value15())));
    }

    /**
     * The columns each delete's statement matches on, its {@code WHERE} clauses, by the delete, each
     * once in the written table's column order.
     */
    private static Map<String, List<LiftQuery.KeyColumn>> clauses(StoreHandle store) {
        var cl = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
        var c = SQL_COLUMN;
        return grouped(store.dsl()
            .select(cl.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(cl)
            .join(c).on(c.SOURCE_NAME.eq(cl.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(cl.TABLE_SCHEMA),
                c.TABLE_NAME.eq(cl.TABLE_NAME), c.COLUMN_NAME.eq(cl.COLUMN_NAME))
            .where(cl.GRAPH_NAME.eq(store.graphName()), cl.KIND.eq("DELETE"), cl.CLAUSE.eq("WHERE"))
            .orderBy(cl.COORDINATE, c.ORDINAL)
            .fetch());
    }

    /** The columns of the key each delete's input covers, by the delete, in the written table's column order. */
    private static Map<String, List<LiftQuery.KeyColumn>> keys(StoreHandle store) {
        var ik = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_KEY;
        var kc = SQL_CONSTRAINT_COLUMN;
        var c = SQL_COLUMN;
        return grouped(store.dsl()
            .select(ik.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(ik)
            .join(kc).on(kc.SOURCE_NAME.eq(ik.TABLE_SOURCE_NAME), kc.TABLE_SCHEMA.eq(ik.TABLE_SCHEMA),
                kc.TABLE_NAME.eq(ik.TABLE_NAME), kc.CONSTRAINT_NAME.eq(ik.KEY_CONSTRAINT))
            .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(ik.GRAPH_NAME.eq(store.graphName()), ik.KIND.eq("DELETE"))
            .orderBy(ik.COORDINATE, c.ORDINAL)
            .fetch());
    }

    /**
     * The columns several input fields of each delete bind, which the store reads as agreeing, by the
     * delete, in the written table's column order.
     */
    private static Map<String, List<LiftQuery.KeyColumn>> agreements(StoreHandle store) {
        var ov = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
        var c = SQL_COLUMN;
        return grouped(store.dsl()
            .select(ov.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(ov)
            .join(c).on(c.SOURCE_NAME.eq(ov.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ov.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ov.TABLE_NAME), c.COLUMN_NAME.eq(ov.COLUMN_NAME))
            .where(ov.GRAPH_NAME.eq(store.graphName()), ov.KIND.eq("DELETE"), ov.READING.eq("AGREE"))
            .orderBy(ov.COORDINATE, c.ORDINAL)
            .fetch());
    }

    /** Rows of a delete's coordinate and a column's catalog facts, grouped by the delete in order. */
    private static Map<String, List<LiftQuery.KeyColumn>> grouped(
            org.jooq.Result<org.jooq.Record5<String, String, String, String, String>> rows) {
        var out = new LinkedHashMap<String, List<LiftQuery.KeyColumn>>();
        rows.forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>())
            .add(new LiftQuery.KeyColumn(r.value2(), r.value3(), r.value4(), r.value5())));
        return out;
    }

    /** What a key matching no row reads as, by the delete. */
    private static Map<String, String> misses(StoreHandle store) {
        var iw = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
        var out = new HashMap<String, String>();
        store.dsl().select(iw.COORDINATE, iw.ON_MISS)
            .from(iw)
            .where(iw.GRAPH_NAME.eq(store.graphName()), iw.KIND.eq("DELETE"))
            .forEach(r -> out.put(r.value1(), r.value2()));
        return out;
    }
}

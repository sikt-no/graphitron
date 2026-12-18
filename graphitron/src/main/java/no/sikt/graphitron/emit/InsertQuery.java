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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ERRORS_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BUILT_CLASS;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CARDINALITY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

/**
 * {@link InsertEmitter}'s query: every {@code @mutation(typeName: INSERT)} field, with the argument it
 * builds into the written table's jOOQ record and what it hands back. The store states the write
 * ({@code graphitron_occurrence_producer_write}, kind {@code INSERT}), the record the argument is built
 * into ({@code graphitron_occurrence_built_class}, read through {@link BuildQuery#writes}), and the answer:
 * the rows written, lifted by their keys ({@code graphitron_occurrence_lift}, read through
 * {@link LiftQuery#writes}); their node ids ({@code graphitron_occurrence_node_id_type}); or a payload,
 * whose fields each read the rows by the keys handed down ({@link LiftQuery#writePayloads}), encode
 * their node ids, or carry the errors ({@code graphitron_errors_field}).
 *
 * <p>Admission is those facts being present. Whether the schema is valid is the build's question,
 * answered by the store's defects before anything is emitted; this query reads no defect.
 *
 * <p>Three statements at their grains: the insert grain, each write with its table, its key and the
 * argument it builds; the node grain, each occurrence whose id names a node, with the node's encoder
 * inputs ({@link NodeIdEncoderQuery}); and the payload field grain, each field of a payload an insert
 * returns.
 */
public final class InsertQuery {

    private InsertQuery() {}

    /**
     * One insert: its coordinate and field, the argument built into the written table's record and
     * whether it is a list, how the record is built, the written table and its primary key, the
     * columns its RETURNING carries ({@code graphitron_occurrence_producer_write_returning}), whether it
     * answers a list ({@code graphitron_occurrence_producer_cardinality}), and the answer.
     */
    public record Row(String coordinate, String typeName, String fieldName, String argumentName,
                      boolean argumentList, BuildQuery.Result.Columns build, LiftQuery.Table table,
                      List<LiftQuery.KeyColumn> key, List<LiftQuery.KeyColumn> returning, boolean many,
                      Answer answer, List<Length> lengths, boolean validates) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(argumentName, "argumentName");
            Objects.requireNonNull(build, "build");
            Objects.requireNonNull(table, "table");
            key = List.copyOf(key);
            returning = List.copyOf(returning);
            Objects.requireNonNull(answer, "answer");
            lengths = List.copyOf(lengths);
        }

        /** The method name the insert's own parts are emitted under. */
        public String name() {
            return fieldName;
        }

        /**
         * The name of the insert's body, the method its frame calls: the field's name and {@code Call},
         * so it stands apart from the fetcher named after the field.
         */
        public String bodyName() {
            return fieldName + "Call";
        }
    }

    /**
     * A column of the written table holding text of a declared length, which a value written into it is
     * checked against before the statement: its generated name and the length.
     */
    public record Length(String columnJavaName, int declaredLength) {}

    /** What an insert hands back. */
    public sealed interface Answer {

        /**
         * The rows written, lifted onto the field's table-bound type, one or a list; where that type is an
         * interface whose participants a column of the written table tells apart, each row lifted onto
         * the participant it names.
         */
        record Records(LiftQuery.Row lift, Optional<DiscriminatedQuery.Row> discriminated) implements Answer {
            public Records {
                Objects.requireNonNull(lift, "lift");
                Objects.requireNonNull(discriminated, "discriminated");
            }
        }

        /** The node ids of the rows written, one or a list. */
        record Ids(NodeIdEncoderQuery.Node node, boolean list) implements Answer {}

        /**
         * A payload, holding the rows written: its fields reading the rows by their keys, its fields
         * encoding their node ids, and its errors fields, each by name in declaration order.
         * {@code keysOnly} says the payload type is also returned by a field the store does not render,
         * whose fetchers read the parent as the primary key's record: the insert then holds the
         * written rows' keys as those records, and those fetchers read the payload's fields.
         */
        record Payload(String typeName, List<DataField> data, List<IdField> ids, List<String> errors,
                       boolean keysOnly)
                implements Answer {
            public Payload {
                data = List.copyOf(data);
                ids = List.copyOf(ids);
                errors = List.copyOf(errors);
            }

            /** Every field of the payload by name: the data fields, the id fields, then the errors fields. */
            public List<String> fieldNames() {
                var out = new ArrayList<String>();
                data.forEach(d -> out.add(d.fieldName()));
                ids.forEach(i -> out.add(i.fieldName()));
                out.addAll(errors);
                return List.copyOf(out);
            }
        }
    }

    /** A payload field reading the rows written by their keys. */
    public record DataField(String fieldName, LiftQuery.Row lift) {}

    /** A payload field encoding the node ids of the rows written, one or a list. */
    public record IdField(String fieldName, NodeIdEncoderQuery.Node node, boolean list) {}

    private record Insert(String coordinate, String typeName, String fieldName, String namedType, boolean list,
                          String shape, String argumentCoordinate, String argumentName, boolean argumentList,
                          boolean many, LiftQuery.Table table, List<LiftQuery.KeyColumn> key,
                          String typeKind) {}

    record PayloadField(String parent, String coordinate, String fieldName, boolean list, int ordinal,
                                boolean errors) {}

    /**
     * Every insert with what its fetchers are rendered from beside it: the frames, the connections
     * the store states, the tenant column's Java type, and the types whose projection reads the session.
     * {@code fields} is every insert's field by its coordinate, those the store refuses among them, which
     * state no row: whatever the store states about an insert, its field is the store's to judge.
     */
    public record Rows(List<Row> rows, Set<String> fields, Map<String, FrameQuery.Row> frames,
                       Map<String, ConnectionQuery.Row> connections, Optional<String> tenantType,
                       Set<String> sessionProjections) {
        public Rows {
            rows = List.copyOf(rows);
            fields = Set.copyOf(fields);
            frames = Map.copyOf(frames);
            connections = Map.copyOf(connections);
            Objects.requireNonNull(tenantType, "tenantType");
            sessionProjections = Set.copyOf(sessionProjections);
        }

        /** No insert, for a caller with no store. */
        public static Rows empty() {
            return new Rows(List.of(), Set.of(), Map.of(), Map.of(), Optional.empty(), Set.of());
        }

        /** The insert at {@code typeName.fieldName}, where there is one. */
        public Optional<Row> at(String typeName, String fieldName) {
            return rows.stream().filter(r -> r.typeName().equals(typeName) && r.fieldName().equals(fieldName))
                .findFirst();
        }

        /** The frame of {@code row}, which every insert at a root has. */
        public FrameQuery.Row frameFor(Row row) {
            var frame = frames.get(row.coordinate());
            if (frame == null) {
                throw new IllegalStateException("Graphitron generator bug (insert): the store states no frame for "
                    + row.coordinate());
            }
            return frame;
        }

        /** The connection the store states for the occurrence at {@code coordinate}, where it states one. */
        public Optional<ConnectionQuery.Row> connectionFor(String coordinate) {
            return Optional.ofNullable(connections.get(coordinate));
        }

        /**
         * The payload types whose fields the store renders, each with its fields in declaration order: the
         * payloads only inserts return, read off the first insert returning each.
         */
        public Map<String, List<String>> payloadFields() {
            var out = new java.util.TreeMap<String, List<String>>();
            for (var row : rows) {
                if (row.answer() instanceof Answer.Payload payload && !payload.keysOnly()) {
                    out.computeIfAbsent(payload.typeName(), k -> payload.fieldNames());
                }
            }
            return out;
        }

        /** The first insert returning the payload {@code typeName} whose fields the store renders. */
        public Optional<Row> payloadRenderedBy(String typeName) {
            return rows.stream()
                .filter(r -> r.answer() instanceof Answer.Payload p && !p.keysOnly() && p.typeName().equals(typeName))
                .findFirst();
        }
    }

    /** Every insert, with what its fetchers are rendered from. */
    public static Rows framed(StoreHandle store) {
        var frames = new HashMap<String, FrameQuery.Row>();
        FrameQuery.read(store).forEach(f -> frames.put(f.coordinate(), f));
        var fields = new java.util.HashSet<String>();
        inserts(store).forEach(i -> fields.add(i.coordinate()));
        return new Rows(read(store), fields, frames, ConnectionQuery.read(store), ConnectionQuery.tenantType(store),
            ProjectionSessionQuery.read(store));
    }

    /**
     * Every insert the store states whole, in coordinate order: its argument built into the written
     * table's record, the columns its RETURNING carries and its answer. An insert the store stops short
     * of, its argument not built or its answer not read off the rows written, states no row: the store
     * refuses it, by the defect of the stage owning the relation it lacks, before anything is emitted.
     */
    public static List<Row> read(StoreHandle store) {
        var builds = BuildQuery.writes(store);
        var answers = Answers.read(store, "INSERT");
        var lengths = lengths(store, "INSERT");
        var validating = validating(store, "INSERT");
        var returning = returning(store, "INSERT");
        var out = new ArrayList<Row>();
        for (var insert : inserts(store)) {
            var build = builds.get(insert.argumentCoordinate());
            if (build == null) {
                throw new IllegalStateException("Graphitron generator bug (insert): " + insert.coordinate()
                    + " builds its argument " + insert.argumentName() + " into a record the build reader does not state");
            }
            var returned = returning.get(insert.coordinate());
            if (!(build instanceof BuildQuery.Result.Columns columns) || returned == null) {
                continue;
            }
            var answer = answers.answer(insert.coordinate(), insert.shape(), insert.typeKind(), insert.namedType(),
                insert.list());
            if (answer.isEmpty()) {
                continue;
            }
            out.add(new Row(insert.coordinate(), insert.typeName(), insert.fieldName(), insert.argumentName(),
                insert.argumentList(), columns, insert.table(), insert.key(), returned, insert.many(),
                answer.get(), lengths.getOrDefault(insert.coordinate(), List.of()),
                validating.contains(insert.coordinate())));
        }
        return List.copyOf(out);
    }

    /**
     * What the writes of one kind on the mutation root hand back, read once for every write of the
     * kind: an insert's and an update's answers take one shape, the rows written lifted, their node
     * ids, or a payload reading them, so a payload an insert and an update share reads alike under both.
     */
    static final class Answers {
        private final Map<String, LiftQuery.Row> lifts;
        private final Map<String, LiftQuery.Row> payloadLifts;
        private final Map<String, NodeIdEncoderQuery.Node> nodesByName;
        private final Map<String, String> nodes;
        private final Map<String, List<PayloadField>> fields;
        private final Set<String> sharedPayloads;
        private final Map<String, DiscriminatedQuery.Row> discriminated;
        private final String kind;

        private Answers(Map<String, LiftQuery.Row> lifts, Map<String, LiftQuery.Row> payloadLifts,
                        Map<String, NodeIdEncoderQuery.Node> nodesByName, Map<String, String> nodes,
                        Map<String, List<PayloadField>> fields, Set<String> sharedPayloads,
                        Map<String, DiscriminatedQuery.Row> discriminated, String kind) {
            this.lifts = lifts;
            this.payloadLifts = payloadLifts;
            this.nodesByName = nodesByName;
            this.nodes = nodes;
            this.fields = fields;
            this.sharedPayloads = sharedPayloads;
            this.discriminated = discriminated;
            this.kind = kind;
        }

        /** The answers of every write of {@code kind}, {@code INSERT} or {@code UPDATE}. */
        static Answers read(StoreHandle store, String kind) {
            var lifts = new HashMap<String, LiftQuery.Row>();
            LiftQuery.writes(store).forEach(l -> lifts.put(l.coordinate(), l));
            var payloadLifts = new HashMap<String, LiftQuery.Row>();
            LiftQuery.writePayloads(store).forEach(l -> payloadLifts.put(l.coordinate(), l));
            var nodesByName = new HashMap<String, NodeIdEncoderQuery.Node>();
            NodeIdEncoderQuery.read(store).forEach(n -> nodesByName.put(n.typeName(), n));
            var targets = new HashMap<String, String>();
            lifts.forEach((coordinate, lift) -> targets.put(coordinate, lift.targetType()));
            return new Answers(lifts, payloadLifts, nodesByName, nodeTypes(store), payloadFields(store, kind),
                sharedPayloads(store), DiscriminatedQuery.read(store, targets), kind);
        }

        /**
         * The answer of the write at {@code coordinate}, whose result has {@code shape}, whose field's
         * type is of {@code typeKind} and named {@code namedType}, and which is a list where
         * {@code list}; empty where the store does not read it off the rows written.
         */
        Optional<Answer> answer(String coordinate, String shape, String typeKind, String namedType, boolean list) {
            boolean polymorphic = typeKind.equals("INTERFACE") || typeKind.equals("UNION");
            Answer answer = switch (shape) {
                case "SINGLE_RECORD", "RECORD_LIST" -> !lifts.containsKey(coordinate)
                        || polymorphic && !discriminated.containsKey(coordinate)
                    ? null
                    : new Answer.Records(lifts.get(coordinate),
                        Optional.ofNullable(polymorphic ? discriminated.get(coordinate) : null));
                case "SCALAR" -> nodes.containsKey(coordinate)
                    ? new Answer.Ids(node(nodes, nodesByName, coordinate), list)
                    : null;
                case "OBJECT" -> {
                    var data = new ArrayList<DataField>();
                    var ids = new ArrayList<IdField>();
                    var errors = new ArrayList<String>();
                    boolean unread = false;
                    for (var field : fields.getOrDefault(coordinate, List.of())) {
                        if (field.errors()) {
                            errors.add(field.fieldName());
                        } else if (payloadLifts.containsKey(field.coordinate())) {
                            data.add(new DataField(field.fieldName(), payloadLifts.get(field.coordinate())));
                        } else if (nodes.containsKey(field.coordinate())) {
                            ids.add(new IdField(field.fieldName(), node(nodes, nodesByName, field.coordinate()),
                                field.list()));
                        } else {
                            unread = true;
                        }
                    }
                    yield unread ? null : new Answer.Payload(namedType, data, ids, errors,
                        sharedPayloads.contains(namedType));
                }
                default -> throw new IllegalStateException("Graphitron generator bug (" + kind.toLowerCase(java.util.Locale.ROOT)
                    + "): " + coordinate + " states the result " + shape + ", which a write does not hand back");
            };
            return Optional.ofNullable(answer);
        }
    }

    private static <V> V required(Map<String, V> byCoordinate, String coordinate, String what) {
        var value = byCoordinate.get(coordinate);
        if (value == null) {
            throw new IllegalStateException("Graphitron generator bug (insert): the store states no " + what
                + " for " + coordinate);
        }
        return value;
    }

    static NodeIdEncoderQuery.Node node(Map<String, String> nodes, Map<String, NodeIdEncoderQuery.Node> byName,
                                                String coordinate) {
        return required(byName, required(nodes, coordinate, "node type"), "node");
    }

    /** The insert grain: each insert with its field, result, argument, table and key. */
    private static List<Insert> inserts(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var pc = GRAPHITRON_OCCURRENCE_PRODUCER_CARDINALITY;
        var a = GRAPHITRON_OCCURRENCE.as("argument");
        var ga = GRAPHITRON_ARGUMENT;
        var bc = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        var nt = GRAPHITRON_TYPE;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        return store.dsl()
            .select(w.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.NAMED_TYPE, f.IS_LIST,
                answerShape(r.SHAPE, f.GRAPH_NAME, f.NAMED_TYPE), a.COORDINATE,
                a.NAME, ga.IS_LIST, pc.CARDINALITY, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, t.JOOQ_NAME,
                t.RECORD_CLASS_FQN, LiftQuery.key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME), nt.KIND)
            .from(w)
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(r).on(r.GRAPH_NAME.eq(w.GRAPH_NAME), r.COORDINATE.eq(w.COORDINATE))
            .join(pc).on(pc.GRAPH_NAME.eq(w.GRAPH_NAME), pc.COORDINATE.eq(w.COORDINATE))
            .join(nt).on(nt.GRAPH_NAME.eq(f.GRAPH_NAME), nt.TYPE_NAME.eq(f.NAMED_TYPE))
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
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq("INSERT"))
            .orderBy(w.COORDINATE)
            .fetch(rec -> new Insert(rec.value1(), rec.value2(), rec.value3(), rec.value4(), rec.value5(),
                rec.value6(), rec.value7(), rec.value8(), rec.value9(), "MANY".equals(rec.value10()),
                new LiftQuery.Table(rec.value11(), rec.value12(), rec.value13(), rec.value14(), rec.value15()),
                rec.value16(), rec.value17()));
    }

    /**
     * The columns each write of {@code kind}'s RETURNING carries, by the write, in the written table's column order:
     * the primary key, and the key of a node whose id is encoded off the written row.
     */
    static Map<String, List<LiftQuery.KeyColumn>> returning(StoreHandle store, String kind) {
        var wr = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var c = SQL_COLUMN;
        var out = new HashMap<String, List<LiftQuery.KeyColumn>>();
        store.dsl().select(wr.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(wr)
            .join(w).on(w.GRAPH_NAME.eq(wr.GRAPH_NAME), w.COORDINATE.eq(wr.COORDINATE), w.KIND.eq(kind))
            .join(c).on(c.SOURCE_NAME.eq(wr.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(wr.TABLE_SCHEMA),
                c.TABLE_NAME.eq(wr.TABLE_NAME), c.COLUMN_NAME.eq(wr.COLUMN_NAME))
            .where(wr.GRAPH_NAME.eq(store.graphName()))
            .orderBy(wr.COORDINATE, c.ORDINAL)
            .forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new LiftQuery.KeyColumn(r.value2(), r.value3(), r.value4(), r.value5())));
        return out;
    }

    /** The node grain: the node type each occurrence's id names, by coordinate. */
    static Map<String, String> nodeTypes(StoreHandle store) {
        var n = GRAPHITRON_OCCURRENCE_NODE_ID_TYPE;
        var out = new HashMap<String, String>();
        store.dsl().select(n.COORDINATE, n.NODE_TYPE_NAME)
            .from(n)
            .where(n.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> out.put(r.value1(), r.value2()));
        return out;
    }

    /**
     * The shape a write's answer is rendered by: its result's {@code shape}, except that the records a write
     * hands under {@code namedType} of {@code graph}, an object type bound to no table, are rendered as the
     * payload holding them, {@code OBJECT}.
     */
    static org.jooq.Field<String> answerShape(org.jooq.Field<String> shape, org.jooq.Field<String> graph,
                                              org.jooq.Field<String> namedType) {
        var pt = GRAPHITRON_TYPE.as("payload_type");
        var pb = GRAPHITRON_TABLETYPE.as("payload_table");
        return org.jooq.impl.DSL.when(shape.in("SINGLE_RECORD", "RECORD_LIST")
                .and(org.jooq.impl.DSL.exists(org.jooq.impl.DSL.selectOne().from(pt)
                    .where(pt.GRAPH_NAME.eq(graph), pt.TYPE_NAME.eq(namedType), pt.KIND.eq("OBJECT"))))
                .and(org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(pb)
                    .where(pb.GRAPH_NAME.eq(graph), pb.TYPE_NAME.eq(namedType)))),
                org.jooq.impl.DSL.inline("OBJECT"))
            .otherwise(shape);
    }

    /** The payload field grain: the fields of each payload a write of {@code kind} returns, by the write. */
    static Map<String, List<PayloadField>> payloadFields(StoreHandle store, String kind) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var wo = GRAPHITRON_OCCURRENCE.as("write_occurrence");
        var wf = GRAPHITRON_FIELD.as("write_field");
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var e = GRAPHITRON_ERRORS_FIELD;
        var out = new LinkedHashMap<String, List<PayloadField>>();
        store.dsl().select(w.COORDINATE, o.COORDINATE, f.FIELD_NAME, f.IS_LIST, f.ORDINAL, e.FIELD_NAME)
            .from(w)
            .join(r).on(r.GRAPH_NAME.eq(w.GRAPH_NAME), r.COORDINATE.eq(w.COORDINATE))
            .join(wo).on(wo.GRAPH_NAME.eq(w.GRAPH_NAME), wo.COORDINATE.eq(w.COORDINATE))
            .join(wf).on(wf.GRAPH_NAME.eq(wo.GRAPH_NAME), wf.COORDINATE.eq(wo.ELEMENT_COORDINATE),
                answerShape(r.SHAPE, wf.GRAPH_NAME, wf.NAMED_TYPE).eq("OBJECT"))
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.PARENT_COORDINATE.eq(w.COORDINATE), o.KIND.eq("FIELD"))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(e).on(e.GRAPH_NAME.eq(f.GRAPH_NAME), e.TYPE_NAME.eq(f.TYPE_NAME), e.FIELD_NAME.eq(f.FIELD_NAME))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq(kind))
            .orderBy(w.COORDINATE, f.ORDINAL)
            .forEach(rec -> out.computeIfAbsent(rec.value1(), k -> new ArrayList<>()).add(new PayloadField(
                rec.value1(), rec.value2(), rec.value3(), rec.value4(), rec.value5(), rec.value6() != null)));
        return out;
    }
    /**
     * The text columns of a declared length each write of {@code kind} writes, by the write: every such
     * column of the written table, which a string value written into it is checked against.
     */
    static Map<String, List<Length>> lengths(StoreHandle store, String kind) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var c = SQL_COLUMN;
        var out = new HashMap<String, List<Length>>();
        store.dsl().select(w.COORDINATE, c.JOOQ_NAME, c.DECLARED_LENGTH)
            .from(w)
            .join(c).on(c.SOURCE_NAME.eq(w.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(w.TABLE_SCHEMA),
                c.TABLE_NAME.eq(w.TABLE_NAME))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq(kind), c.DECLARED_LENGTH.isNotNull(),
                c.BINDING_TYPE.eq(String.class.getName()))
            .orderBy(w.COORDINATE, c.ORDINAL)
            .forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new Length(r.value2(), r.value3())));
        return out;
    }

    /**
     * The writes of {@code kind} whose outcome claims validation: a member of the errors field of the
     * payload they return is an {@code @error} with a {@code VALIDATION} handler, by coordinate.
     */
    static java.util.Set<String> validating(StoreHandle store, String kind) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        var ef = GRAPHITRON_ERRORS_FIELD;
        var m = GRAPHITRON_TYPE_MEMBER;
        var da = GRAPHQL_DIRECTIVE_APPLICATION;
        var eh = GRAPHITRON_AST_ERROR_HANDLER_ENTRY;
        return java.util.Set.copyOf(store.dsl().selectDistinct(w.COORDINATE)
            .from(w)
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(po).on(po.GRAPH_NAME.eq(f.GRAPH_NAME), po.TYPE_NAME.eq(f.TYPE_NAME), po.FIELD_NAME.eq(f.FIELD_NAME))
            .join(ef).on(ef.GRAPH_NAME.eq(po.GRAPH_NAME), ef.TYPE_NAME.eq(po.OUTCOME_TYPE_NAME),
                ef.FIELD_NAME.eq(po.ERRORS_FIELD_NAME))
            .join(m).on(m.GRAPH_NAME.eq(ef.GRAPH_NAME), m.CONTAINER_NAME.eq(ef.CONTAINER_NAME))
            .join(da).on(da.GRAPH_NAME.eq(m.GRAPH_NAME), da.COORDINATE.eq(m.MEMBER_TYPE_NAME),
                da.DIRECTIVE_NAME.eq("error"))
            .join(eh).on(eh.GRAPH_NAME.eq(da.GRAPH_NAME), eh.SOURCE_NAME.eq(da.SOURCE_NAME),
                eh.APPLICATION_LINE.eq(da.SOURCE_LINE), eh.APPLICATION_COLUMN.eq(da.SOURCE_COLUMN),
                eh.HANDLER.eq("VALIDATION"))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq(kind))
            .fetch(w.COORDINATE));
    }

    /**
     * The payload types an insert or an update returns that a field other than a write also returns, by
     * name: a field no occurrence of an insert, an update or a delete is of. A delete hands its payload
     * the rows it answered as an insert and an update do, so a payload it shares with them reads alike.
     */
    private static java.util.Set<String> sharedPayloads(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var other = GRAPHITRON_FIELD.as("other");
        var oo = GRAPHITRON_OCCURRENCE.as("other_occurrence");
        var ow = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE.as("other_write");
        return java.util.Set.copyOf(store.dsl().selectDistinct(f.NAMED_TYPE)
            .from(w)
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(other).on(other.GRAPH_NAME.eq(f.GRAPH_NAME), other.NAMED_TYPE.eq(f.NAMED_TYPE))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.in("INSERT", "UPDATE"),
                org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne().from(oo)
                    .join(ow).on(ow.GRAPH_NAME.eq(oo.GRAPH_NAME), ow.COORDINATE.eq(oo.COORDINATE),
                        ow.KIND.in("INSERT", "UPDATE", "DELETE"))
                    .where(oo.GRAPH_NAME.eq(other.GRAPH_NAME), oo.ELEMENT_COORDINATE.eq(other.COORDINATE))))
            .fetch(f.NAMED_TYPE));
    }
}

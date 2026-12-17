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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_MATCH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_NULL_CLEAR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;

/**
 * {@link UpdateEmitter}'s query: every {@code @mutation(typeName: UPDATE)} field, with the argument it
 * builds into the written table's jOOQ record, the columns it matches rows by and writes, and what it
 * hands back. The store states the write ({@code graphitron_occurrence_producer_write}, kind
 * {@code UPDATE}), the record the argument is built into ({@code graphitron_occurrence_built_class},
 * read through {@link BuildQuery#writes}), the key its input covers
 * ({@code graphitron_occurrence_identifying_write_key}), the one clause each column it binds lands in,
 * {@code WHERE} or {@code SET}, and whether a call may leave a column out
 * ({@code graphitron_occurrence_identifying_write_clause}), the columns several inputs bind, which must
 * agree ({@code graphitron_occurrence_identifying_write_overlap}), what an explicit null for a nullable
 * reference clears ({@code graphitron_occurrence_identifying_write_null_clear}), what a key matching no
 * row reads as ({@code graphitron_occurrence_identifying_write}), how many rows it hands
 * ({@code graphitron_occurrence_identifying_write_match}), the columns its RETURNING carries
 * ({@code graphitron_occurrence_producer_write_returning}), and the answer, read as an insert's is
 * ({@link InsertQuery.Answer}): the rows written lifted by their keys, their node ids, or a payload.
 *
 * <p>Admission is those facts being present. Whether the schema is valid is the build's question,
 * answered by the store's defects before anything is emitted; this query reads no defect. An update
 * the store stops short of states no row here.
 */
public final class UpdateQuery {

    private UpdateQuery() {}

    /**
     * One update: its coordinate and field, the argument built into the written table's record and
     * whether it is a list, how the record is built, the written table, the columns its statement
     * matches rows by and those it may write, the key among the matched ones, the columns several
     * inputs bind, what an explicit null clears, the columns its RETURNING carries, what a key matching
     * no row reads as, how many rows it hands, and the answer.
     *
     * @param match   the columns the statement's {@code WHERE} compares, each once, in the written
     *                table's column order
     * @param set     the columns the statement may write, each once, in the written table's column
     *                order: a call writes those of them its input set, an explicit null among them
     * @param key     the columns of the key the input covers, in the written table's column order,
     *                which the rows written are matched back to the inputs by
     * @param agree   the columns several input fields bind, each checked to agree before anything is
     *                written, in the written table's column order
     * @param clears  what an explicit null for each nullable reference does to the columns it carries
     * @param lengths the text columns of a declared length the write writes into, checked before it
     * @param validates whether the update's outcome claims validation
     */
    public record Row(String coordinate, String typeName, String fieldName, String argumentName,
                      boolean argumentList, BuildQuery.Result.Columns build, LiftQuery.Table table,
                      List<LiftQuery.KeyColumn> match, List<SetColumn> set, List<LiftQuery.KeyColumn> key,
                      List<LiftQuery.KeyColumn> agree, List<Clear> clears, List<LiftQuery.KeyColumn> returning,
                      OnMiss onMiss, boolean handsMany, InsertQuery.Answer answer,
                      List<InsertQuery.Length> lengths, boolean validates) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(argumentName, "argumentName");
            Objects.requireNonNull(build, "build");
            Objects.requireNonNull(table, "table");
            match = List.copyOf(match);
            set = List.copyOf(set);
            key = List.copyOf(key);
            agree = List.copyOf(agree);
            clears = List.copyOf(clears);
            returning = List.copyOf(returning);
            Objects.requireNonNull(onMiss, "onMiss");
            Objects.requireNonNull(answer, "answer");
            lengths = List.copyOf(lengths);
        }

        /** The method name the update's own parts are emitted under. */
        public String name() {
            return fieldName;
        }

        /**
         * The name of the update's body, the method its frame calls: the field's name and {@code Call},
         * so it stands apart from the fetcher named after the field.
         */
        public String bodyName() {
            return fieldName + "Call";
        }
    }

    /**
     * A column the update may write, and whether a call may leave it out: one that may is what lets
     * the rows of a list differ in which columns they write.
     */
    public record SetColumn(LiftQuery.KeyColumn column, boolean mayBeAbsent) {
        public SetColumn {
            Objects.requireNonNull(column, "column");
        }
    }

    /**
     * What an explicit null for the nullable reference read along {@code path} from the input object
     * does to one column it carries: {@code CLEARED} sets it null, {@code SHARED} sets it null where no
     * other input sets it, {@code KEPT} leaves it to the inputs that name the row or set it.
     */
    public record Clear(List<String> path, LiftQuery.KeyColumn column, String clears) {
        public Clear {
            path = List.copyOf(path);
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(clears, "clears");
        }
    }

    /** What a key the input names that matches no row reads as. */
    public enum OnMiss {
        /** One row handed: the answer is null. */
        ANSWER_NULL,
        /** Many rows handed into a payload: the call fails, counting every input that missed, and rolls back. */
        FAIL_COUNTING_MISSES,
        /** Many rows handed into a list of the table's type or of ids: the inputs that missed are left out. */
        LEAVE_OUT
    }

    private record Update(String coordinate, String typeName, String fieldName, String namedType, boolean list,
                          String shape, String argumentCoordinate, String argumentName, boolean argumentList,
                          boolean handsMany, LiftQuery.Table table, String typeKind) {}

    /**
     * Every update with what its fetchers are rendered from beside it: the frames, the connections the
     * store states, the tenant column's Java type, and the types whose projection reads the session.
     * {@code fields} is every update's field by its coordinate, those the store refuses among them,
     * which state no row.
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

        /** No update, for a caller with no store. */
        public static Rows empty() {
            return new Rows(List.of(), Set.of(), Map.of(), Map.of(), Optional.empty(), Set.of());
        }

        /** The update at {@code typeName.fieldName}, where there is one. */
        public Optional<Row> at(String typeName, String fieldName) {
            return rows.stream().filter(r -> r.typeName().equals(typeName) && r.fieldName().equals(fieldName))
                .findFirst();
        }

        /** The frame of {@code row}, which every update at a root has. */
        public FrameQuery.Row frameFor(Row row) {
            var frame = frames.get(row.coordinate());
            if (frame == null) {
                throw new IllegalStateException("Graphitron generator bug (update): the store states no frame for "
                    + row.coordinate());
            }
            return frame;
        }

        /** The connection the store states for the occurrence at {@code coordinate}, where it states one. */
        public Optional<ConnectionQuery.Row> connectionFor(String coordinate) {
            return Optional.ofNullable(connections.get(coordinate));
        }

        /**
         * The payload types whose fields the store renders off an update, each with its fields in
         * declaration order, read off the first update returning each; a payload returned by a field
         * other than an insert or an update is read by that field's fetchers instead.
         */
        public Map<String, List<String>> payloadFields() {
            var out = new java.util.TreeMap<String, List<String>>();
            for (var row : rows) {
                if (row.answer() instanceof InsertQuery.Answer.Payload payload && !payload.keysOnly()) {
                    out.computeIfAbsent(payload.typeName(), k -> payload.fieldNames());
                }
            }
            return out;
        }

        /** The first update returning the payload {@code typeName} whose fields the store renders. */
        public Optional<Row> payloadRenderedBy(String typeName) {
            return rows.stream()
                .filter(r -> r.answer() instanceof InsertQuery.Answer.Payload p && !p.keysOnly()
                    && p.typeName().equals(typeName))
                .findFirst();
        }
    }

    /** Every update, with what its fetchers are rendered from. */
    public static Rows framed(StoreHandle store) {
        var frames = new HashMap<String, FrameQuery.Row>();
        FrameQuery.read(store).forEach(f -> frames.put(f.coordinate(), f));
        var fields = new java.util.HashSet<String>();
        updates(store).forEach(u -> fields.add(u.coordinate()));
        return new Rows(read(store), fields, frames, ConnectionQuery.read(store), ConnectionQuery.tenantType(store),
            ProjectionSessionQuery.read(store));
    }

    /**
     * Every update the store states whole, in coordinate order. An update the store stops short of, its
     * argument not built, its key, its matched columns or its miss unread, or its answer not read off
     * the rows written, states no row: the store refuses it, by the defect of the stage owning the
     * relation it lacks, before anything is emitted.
     */
    public static List<Row> read(StoreHandle store) {
        var builds = BuildQuery.writes(store);
        var answers = InsertQuery.Answers.read(store, "UPDATE");
        var returning = InsertQuery.returning(store, "UPDATE");
        var lengths = InsertQuery.lengths(store, "UPDATE");
        var validating = InsertQuery.validating(store, "UPDATE");
        var matches = clauses(store, "WHERE");
        var sets = sets(store);
        var keys = keys(store);
        var agreements = agreements(store);
        var clears = clears(store);
        var misses = misses(store);
        var out = new ArrayList<Row>();
        for (var update : updates(store)) {
            var build = builds.get(update.argumentCoordinate());
            var returned = returning.get(update.coordinate());
            if (!(build instanceof BuildQuery.Result.Columns columns) || returned == null) {
                continue;
            }
            var match = matches.getOrDefault(update.coordinate(), List.of());
            var key = keys.getOrDefault(update.coordinate(), List.of());
            var onMiss = misses.get(update.coordinate());
            if (match.isEmpty() || key.isEmpty() || onMiss == null) {
                continue;
            }
            var answer = answers.answer(update.coordinate(), update.shape(), update.typeKind(), update.namedType(),
                update.list());
            if (answer.isEmpty()) {
                continue;
            }
            var argumentPrefix = update.argumentCoordinate();
            var clearsOf = clears.getOrDefault(update.coordinate(), List.<RawClear>of()).stream()
                .map(c -> new Clear(pathOf(argumentPrefix, c.inputCoordinate()), c.column(), c.clears()))
                .toList();
            out.add(new Row(update.coordinate(), update.typeName(), update.fieldName(), update.argumentName(),
                update.argumentList(), columns, update.table(), match,
                sets.getOrDefault(update.coordinate(), List.of()), key,
                agreements.getOrDefault(update.coordinate(), List.of()), clearsOf, returned,
                OnMiss.valueOf(onMiss), update.handsMany(), answer.get(),
                lengths.getOrDefault(update.coordinate(), List.of()), validating.contains(update.coordinate())));
        }
        return List.copyOf(out);
    }

    /**
     * The path of an input field occurrence below the argument occurrence {@code argument}, as its
     * fields are read from the argument's input map: {@code Mutation.f(in.parent:)} under
     * {@code Mutation.f(in:)} is {@code [parent]}.
     */
    static List<String> pathOf(String argument, String inputCoordinate) {
        // An argument occurrence reads Type.field(arg:), each input field below it Type.field(arg.a.b:).
        int open = argument.indexOf('(');
        var head = argument.substring(0, argument.length() - 2) + ".";
        if (open < 0 || !inputCoordinate.startsWith(head) || !inputCoordinate.endsWith(":)")) {
            throw new IllegalStateException("Graphitron generator bug (update): the input field occurrence "
                + inputCoordinate + " lies under no argument " + argument);
        }
        return List.of(inputCoordinate.substring(head.length(), inputCoordinate.length() - 2).split("\\."));
    }

    /** The update grain: each update with its field, result, argument and table. */
    private static List<Update> updates(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var r = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var a = GRAPHITRON_OCCURRENCE.as("argument");
        var ga = GRAPHITRON_ARGUMENT;
        var bc = GRAPHITRON_OCCURRENCE_BUILT_CLASS;
        var nt = GRAPHITRON_TYPE;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var m = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_MATCH;
        return store.dsl()
            .select(w.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, f.NAMED_TYPE, f.IS_LIST, r.SHAPE, a.COORDINATE,
                a.NAME, ga.IS_LIST, m.HANDS, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, t.JOOQ_NAME,
                t.RECORD_CLASS_FQN, nt.KIND)
            .from(w)
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            // How many rows the update hands, as the key its input covers decides it.
            .join(m).on(m.GRAPH_NAME.eq(w.GRAPH_NAME), m.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(r).on(r.GRAPH_NAME.eq(w.GRAPH_NAME), r.COORDINATE.eq(w.COORDINATE))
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
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq("UPDATE"))
            .orderBy(w.COORDINATE)
            .fetch(rec -> new Update(rec.value1(), rec.value2(), rec.value3(), rec.value4(), rec.value5(),
                rec.value6(), rec.value7(), rec.value8(), rec.value9(), "MANY".equals(rec.value10()),
                new LiftQuery.Table(rec.value11(), rec.value12(), rec.value13(), rec.value14(), rec.value15()),
                rec.value16()));
    }

    /** The columns each update's statement reads in {@code clause}, by the update, each once in column order. */
    private static Map<String, List<LiftQuery.KeyColumn>> clauses(StoreHandle store, String clause) {
        var cl = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
        var c = SQL_COLUMN;
        return grouped(store.dsl()
            .select(cl.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(cl)
            .join(c).on(c.SOURCE_NAME.eq(cl.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(cl.TABLE_SCHEMA),
                c.TABLE_NAME.eq(cl.TABLE_NAME), c.COLUMN_NAME.eq(cl.COLUMN_NAME))
            .where(cl.GRAPH_NAME.eq(store.graphName()), cl.KIND.eq("UPDATE"), cl.CLAUSE.eq(clause))
            .orderBy(cl.COORDINATE, c.ORDINAL)
            .fetch());
    }

    /** The columns each update may write, its {@code SET} clauses, by the update, in column order. */
    private static Map<String, List<SetColumn>> sets(StoreHandle store) {
        var cl = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
        var c = SQL_COLUMN;
        var out = new LinkedHashMap<String, List<SetColumn>>();
        store.dsl()
            .select(cl.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, cl.MAY_BE_ABSENT)
            .from(cl)
            .join(c).on(c.SOURCE_NAME.eq(cl.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(cl.TABLE_SCHEMA),
                c.TABLE_NAME.eq(cl.TABLE_NAME), c.COLUMN_NAME.eq(cl.COLUMN_NAME))
            .where(cl.GRAPH_NAME.eq(store.graphName()), cl.KIND.eq("UPDATE"), cl.CLAUSE.eq("SET"))
            .orderBy(cl.COORDINATE, c.ORDINAL)
            .forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(new SetColumn(
                new LiftQuery.KeyColumn(r.value2(), r.value3(), r.value4(), r.value5()), r.value6())));
        return out;
    }

    /** The columns of the key each update's input covers, by the update, in the written table's column order. */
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
            .where(ik.GRAPH_NAME.eq(store.graphName()), ik.KIND.eq("UPDATE"))
            .orderBy(ik.COORDINATE, c.ORDINAL)
            .fetch());
    }

    /** The columns several input fields of each update bind, which must agree, by the update, in column order. */
    private static Map<String, List<LiftQuery.KeyColumn>> agreements(StoreHandle store) {
        var ov = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
        var c = SQL_COLUMN;
        return grouped(store.dsl()
            .select(ov.COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(ov)
            .join(c).on(c.SOURCE_NAME.eq(ov.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ov.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ov.TABLE_NAME), c.COLUMN_NAME.eq(ov.COLUMN_NAME))
            .where(ov.GRAPH_NAME.eq(store.graphName()), ov.KIND.eq("UPDATE"), ov.READING.eq("AGREE"))
            .orderBy(ov.COORDINATE, c.ORDINAL)
            .fetch());
    }

    private record RawClear(String inputCoordinate, LiftQuery.KeyColumn column, String clears) {}

    /** What an explicit null for each nullable reference clears, by the update. */
    private static Map<String, List<RawClear>> clears(StoreHandle store) {
        var nc = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_NULL_CLEAR;
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var c = SQL_COLUMN;
        var out = new LinkedHashMap<String, List<RawClear>>();
        store.dsl()
            .select(nc.COORDINATE, nc.INPUT_COORDINATE, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                nc.CLEARS)
            .from(nc)
            .join(w).on(w.GRAPH_NAME.eq(nc.GRAPH_NAME), w.COORDINATE.eq(nc.COORDINATE))
            .join(c).on(c.SOURCE_NAME.eq(w.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(w.TABLE_SCHEMA),
                c.TABLE_NAME.eq(w.TABLE_NAME), c.COLUMN_NAME.eq(nc.COLUMN_NAME))
            .where(nc.GRAPH_NAME.eq(store.graphName()))
            .orderBy(nc.COORDINATE, nc.INPUT_COORDINATE, c.ORDINAL)
            .forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(new RawClear(r.value2(),
                new LiftQuery.KeyColumn(r.value3(), r.value4(), r.value5(), r.value6()), r.value7())));
        return out;
    }

    /** Rows of an update's coordinate and a column's catalog facts, grouped by the update in order. */
    private static Map<String, List<LiftQuery.KeyColumn>> grouped(
            org.jooq.Result<org.jooq.Record5<String, String, String, String, String>> rows) {
        var out = new LinkedHashMap<String, List<LiftQuery.KeyColumn>>();
        rows.forEach(r -> out.computeIfAbsent(r.value1(), k -> new ArrayList<>())
            .add(new LiftQuery.KeyColumn(r.value2(), r.value3(), r.value4(), r.value5())));
        return out;
    }

    /** What a key matching no row reads as, by the update. */
    private static Map<String, String> misses(StoreHandle store) {
        var iw = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
        var out = new HashMap<String, String>();
        store.dsl().select(iw.COORDINATE, iw.ON_MISS)
            .from(iw)
            .where(iw.GRAPH_NAME.eq(store.graphName()), iw.KIND.eq("UPDATE"))
            .forEach(r -> out.put(r.value1(), r.value2()));
        return out;
    }
}

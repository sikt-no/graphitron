package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;
import org.jooq.Records;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER_OUTCOME;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.when;

/**
 * The frame emitter's query: every producing occurrence's frame, what a fetcher does around its
 * call. Whether it starts at a root or under an object, the type declaring its field, the outcome
 * its errors are claimed into where it has one, and under an object the key it takes off its
 * parent: the table the declaring type binds, whose row the parent is, and that table's primary
 * key, in key order. The parent's table is the declaring type's and not the occurrence's source: a
 * service under an object reads off its own result, and its parent is what it was reached from.
 *
 * <p>Service producers, and routine, select, lookup, insert, update and delete producers at a root: a
 * routine write's fetcher is a frame around the body {@link RoutineWriteEmitter} renders, an insert's
 * around the body {@link InsertEmitter} renders, an update's around the body {@link UpdateEmitter}
 * renders, a delete's around the body {@link DeleteEmitter} renders, and a root read's around its launcher. Under an object whose declaring type binds
 * no table the parent holds an object, and the key is its fill's: the records of the table the
 * call's source parameter collects, read off the parent where it is such a record, or off what the
 * one member of its class returning one hands back. A producer with no fill has no frame here.
 *
 * <p>Where the declaring type is a producer's outcome, the parent is that outcome and not what it
 * holds: the key is read off the outcome's value, and on its error arm, or where the value is
 * nothing, the field answers what nothing produced answers, null, or the empty list for a non-null
 * list.
 */
public final class FrameQuery {

    private FrameQuery() {}

    /**
     * One column of the key a child takes off its parent, in key order: its names, the Java type it
     * binds to, and the type jOOQ exchanges with the database for it.
     */
    public record KeyColumn(String sqlName, String javaName, String bindingType, String databaseType) {
        public KeyColumn {
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }

        /** The column as the projection selects it. */
        public ColumnRef columnRef() {
            return new ColumnRef(sqlName, javaName, bindingType, databaseType);
        }
    }

    /** The parent's table, as the generated code reads it: its constants class and field. */
    public record ParentTable(String sqlName, String constantsClassName, String javaFieldName,
                              List<KeyColumn> key) {
        public ParentTable {
            Objects.requireNonNull(constantsClassName, "constantsClassName");
            Objects.requireNonNull(javaFieldName, "javaFieldName");
            key = List.copyOf(key);
        }
    }

    /**
     * The member of the parent's class whose record the key is read off, where the parent is no such
     * record itself: the parent's class, the member's method and the record class it returns.
     */
    public record Accessor(String parentClassName, String methodName, String recordClassName) {
        public Accessor {
            Objects.requireNonNull(parentClassName, "parentClassName");
            Objects.requireNonNull(methodName, "methodName");
            Objects.requireNonNull(recordClassName, "recordClassName");
        }
    }

    /**
     * How the frame calls its body and what connection it can run it on, whatever produces it: a
     * service call, on any connection the store states; a routine write, on the request's own or the
     * key with an empty tenant part; a read, a statement or a routine called as one, on the request's
     * own, the empty tenant part or the routed key; a write, a statement graphitron writes that inserts,
     * updates or deletes rows, on the same three a read runs on.
     */
    public enum BodyKind { SERVICE, ROUTINE_WRITE, READ, WRITE }

    /** The outcome a producer's errors are claimed into: its type, and the field they arrive at. */
    public record Outcome(String typeName, String errorsFieldName) {
        public Outcome {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(errorsFieldName, "errorsFieldName");
        }
    }

    /**
     * One frame: the producing occurrence, how its body is called, the type declaring its field, its
     * outcome if any, and
     * under an object the parent's table it takes its key off; at a root there is none. A parent row
     * is a row of the table the declaring type binds, which its projection selects; otherwise the
     * parent holds an object the key is read off. {@code parentOutcome} says the declaring type is a
     * producer's outcome, so the parent is the outcome and the key is read off its value, and
     * {@code nonNullList} that the field is a non-null list, which answers the empty list where the
     * outcome holds no value.
     */
    public record Row(String coordinate, BodyKind bodyKind, String declaringType, Optional<Outcome> outcome,
                      Optional<ParentTable> parent, Optional<Accessor> accessor, boolean parentRow,
                      boolean parentOutcome, boolean nonNullList) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(bodyKind, "bodyKind");
            Objects.requireNonNull(declaringType, "declaringType");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(parent, "parent");
            Objects.requireNonNull(accessor, "accessor");
        }

        public boolean root() {
            return parent.isEmpty();
        }
    }

    /** The graph's frames, by coordinate. */
    public static List<Row> read(StoreHandle store) {
        return read(store, java.util.Set.of());
    }

    /**
     * The graph's frames, by coordinate, and among them the frame of each child connection the store
     * loads, the occurrences in {@code childLoads} ({@link ChildLoadQuery}): a read under an object
     * whose parent's table and key are its lift's ({@code graphitron_occurrence_producer_lift_column}),
     * the table the lift reads the parent's columns off and those columns in key order, and not the
     * declaring table and its primary key.
     */
    public static List<Row> read(StoreHandle store, java.util.Set<String> childLoads) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var po = GRAPHITRON_PRODUCER_OUTCOME;
        var tt = GRAPHITRON_TABLETYPE;
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var ka = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_ACCESSOR;
        var lc = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN.as("frame_first_key_column");
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var pc = GRAPHITRON_PRODUCER_OUTCOME.as("pc");
        var ro = GRAPHQL_ROOT_OPERATION;
        // A routine on the mutation root writes; one anywhere else at a root is read as a statement is.
        var mutation = field(exists(selectOne().from(ro)
            .where(ro.GRAPH_NAME.eq(f.GRAPH_NAME), ro.TYPE_NAME.eq(f.TYPE_NAME), ro.OPERATION.eq("MUTATION"))));
        // The declaring type is a producer's outcome: the parent is the outcome holding the value.
        var parentOutcome = field(exists(selectOne().from(pc)
            .where(pc.GRAPH_NAME.eq(f.GRAPH_NAME), pc.OUTCOME_TYPE_NAME.eq(f.TYPE_NAME))));
        // A child connection the store loads: its parent is the row its lift reads the key off.
        var load = p.COORDINATE.in(childLoads);
        return store.dsl()
            .select(p.COORDINATE, f.TYPE_NAME, p.START, po.OUTCOME_TYPE_NAME, po.ERRORS_FIELD_NAME,
                t.TABLE_NAME, s.TABLES_CLASS_FQN, t.JOOQ_NAME,
                key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
                ka.SLOT_CLASS_NAME, ka.SLOT_METHOD_NAME, t.RECORD_CLASS_FQN, tt.TYPE_NAME,
                parentOutcome, field(f.NON_NULL.eq(true).and(f.IS_LIST.eq(true))), p.KIND, mutation,
                liftKey(p.GRAPH_NAME, p.COORDINATE))
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(po).on(po.GRAPH_NAME.eq(f.GRAPH_NAME), po.TYPE_NAME.eq(f.TYPE_NAME),
                po.FIELD_NAME.eq(f.FIELD_NAME))
            // Under an object, the parent is a row of the table the declaring type binds.
            .leftJoin(tt).on(tt.GRAPH_NAME.eq(f.GRAPH_NAME), tt.TYPE_NAME.eq(f.TYPE_NAME),
                p.START.eq("CHILD"))
            // Under an object holding a plain object, the table the producer's keys are filled from,
            // and the member they are read through where they are.
            .leftJoin(kr).on(kr.GRAPH_NAME.eq(p.GRAPH_NAME), kr.COORDINATE.eq(p.COORDINATE),
                tt.TYPE_NAME.isNull().or(load))
            .leftJoin(ka).on(ka.GRAPH_NAME.eq(kr.GRAPH_NAME), ka.COORDINATE.eq(kr.COORDINATE),
                ka.READ.eq(kr.READ))
            .leftJoin(lc).on(lc.GRAPH_NAME.eq(kr.GRAPH_NAME), lc.COORDINATE.eq(kr.COORDINATE), lc.KEY_POSITION.eq(0))
            .leftJoin(t).on(t.SOURCE_NAME.eq(when(load, lc.READ_SOURCE_NAME).else_(coalesce(tt.TABLE_SOURCE_NAME, kr.KEY_SOURCE_NAME))),
                t.TABLE_SCHEMA.eq(when(load, lc.READ_SCHEMA).else_(coalesce(tt.TABLE_SCHEMA, kr.KEY_SCHEMA))),
                t.TABLE_NAME.eq(when(load, lc.READ_TABLE).else_(coalesce(tt.TABLE_NAME, kr.KEY_TABLE))))
            .leftJoin(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(p.GRAPH_NAME.eq(store.graphName()),
                p.KIND.eq("SERVICE").or(p.START.eq("ROOT").and(p.KIND.in("ROUTINE", "SELECT", "LOOKUP", "INSERT", "UPDATE", "DELETE")))
                    .or(load),
                p.START.eq("ROOT").or(t.TABLE_NAME.isNotNull()))
            .orderBy(p.COORDINATE)
            .fetch(rec -> new Row(rec.value1(),
                "SERVICE".equals(rec.value16()) ? BodyKind.SERVICE
                    : "INSERT".equals(rec.value16()) || "UPDATE".equals(rec.value16()) || "DELETE".equals(rec.value16()) ? BodyKind.WRITE
                    : Boolean.TRUE.equals(rec.value17()) ? BodyKind.ROUTINE_WRITE : BodyKind.READ,
                rec.value2(),
                Optional.ofNullable(rec.value4()).map(type -> new Outcome(type, rec.value5())),
                "ROOT".equals(rec.value3())
                    ? Optional.empty()
                    : Optional.of(new ParentTable(rec.value6(), rec.value7(), rec.value8(),
                        childLoads.contains(rec.value1()) ? rec.value18() : rec.value9())),
                Optional.ofNullable(rec.value10()).map(cls -> new Accessor(cls, rec.value11(), rec.value12())),
                rec.value13() != null, Boolean.TRUE.equals(rec.value14()), Boolean.TRUE.equals(rec.value15())));
    }

    /** The table's primary key, in key order: the key a parent row is read by. */
    private static Field<List<KeyColumn>> key(Field<String> source, Field<String> schema, Field<String> table) {
        var k = SQL_CONSTRAINT;
        var kc = SQL_CONSTRAINT_COLUMN;
        var c = SQL_COLUMN;
        return multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(k)
                .join(kc).on(kc.SOURCE_NAME.eq(k.SOURCE_NAME), kc.TABLE_SCHEMA.eq(k.TABLE_SCHEMA),
                    kc.TABLE_NAME.eq(k.TABLE_NAME), kc.CONSTRAINT_NAME.eq(k.CONSTRAINT_NAME))
                .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .where(k.SOURCE_NAME.eq(source), k.TABLE_SCHEMA.eq(schema), k.TABLE_NAME.eq(table),
                    k.CONSTRAINT_TYPE.eq("PRIMARY KEY"))
                .orderBy(kc.POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(KeyColumn::new)));
    }

    /** The columns a producer's lift reads its key off the parent by, in key order. */
    private static Field<List<KeyColumn>> liftKey(Field<String> graph, Field<String> coordinate) {
        var lc = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
        var c = SQL_COLUMN;
        return multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(lc)
                .join(c).on(c.SOURCE_NAME.eq(lc.READ_SOURCE_NAME), c.TABLE_SCHEMA.eq(lc.READ_SCHEMA),
                    c.TABLE_NAME.eq(lc.READ_TABLE), c.COLUMN_NAME.eq(lc.READ_COLUMN))
                .where(lc.GRAPH_NAME.eq(graph), lc.COORDINATE.eq(coordinate))
                .orderBy(lc.KEY_POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(KeyColumn::new)));
    }
}

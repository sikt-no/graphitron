package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.jooq.ColumnRef;
import org.jooq.Field;
import org.jooq.Records;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.select;

/**
 * The lift emitter's query: every producing occurrence whose call hands back records of the table
 * its target binds, with that table and its primary key, the columns its keyed derived table holds.
 *
 * <p>A producer lifts what its call returns onto a table when the target type is bound to the table
 * the result's records belong to; the target then reads its rows off that table, keyed by what the
 * call returned. A result whose records go down to a payload's data field is no lift of this
 * producer's: the target binds no table, and the data field's own producer reads them. The key is
 * the table's primary key, in key order, nested as one {@code MULTISET} per row.
 *
 * <p>A service producer's path from the lifted table to the target is empty. A routine write on the
 * mutation root whose result is records lifts along the field's join path: its routine's result is
 * keyed onto the path's first table, the anchor, by the anchor's primary key matched by name, and the
 * steps after the anchor are the lift's hops, each with how it joins, the condition it filters by and
 * whether it reaches one row. The table the target is read off is the last hop's, or the anchor's
 * where there is none.
 *
 * <p>A child of a root producer's object, a write's payload field or a routine read's among them,
 * lifts off the records the producer handed the object as the store states that child's lift
 * ({@link #children}): from the table its key's records are of, along its path, as any lift after a
 * load reads.
 */
public final class LiftQuery {

    private LiftQuery() {}

    /** One column of the lifted table's primary key, in key order. */
    public record KeyColumn(String sqlName, String javaName, String bindingType, String databaseType) {
        public KeyColumn {
            Objects.requireNonNull(sqlName, "sqlName");
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }

        /** The column as a keyed derived table binds its cells and joins on it. */
        public ColumnRef columnRef() {
            return new ColumnRef(sqlName, javaName, bindingType, databaseType);
        }
    }

    /**
     * The lifted table: its generated class, the constants class and field it is read through, and
     * its record class.
     */
    public record Table(String sqlName, String tableClassName, String constantsClassName,
                        String javaFieldName, String recordClassName) {
        public Table {
            Objects.requireNonNull(tableClassName, "tableClassName");
            Objects.requireNonNull(constantsClassName, "constantsClassName");
            Objects.requireNonNull(javaFieldName, "javaFieldName");
        }
    }

    /** A column a hop joins on: its SQL name, its generated field name and its bound Java type. */
    public record Column(String sqlName, String javaName, String bindingType) {
        public Column {
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(bindingType, "bindingType");
        }
    }

    /** One cell of a hop's column pairing: the departing table's column and the arriving one's. */
    public record Pair(Column from, Column to) {}

    /** An authored two-argument condition method, {@code (from, to) -> Condition}, a hop filters by. */
    public record Condition(String className, String methodName) {}

    /**
     * One step of the lift's path after its anchor, in path order: the table it arrives at and that
     * table's primary key, its alias, its column pairs, which are how it joins, the condition it
     * filters by ({@code null} where it has none), and the routine it calls where it steps through
     * one ({@code null} where it does not), the table it arrives at then being the routine's result.
     */
    public record Hop(int position, String alias, Table table, List<KeyColumn> key, List<Pair> pairs, Condition filter,
                      RoutineStepQuery.Call routine) {
        public Hop {
            Objects.requireNonNull(alias, "alias");
            Objects.requireNonNull(table, "table");
            key = List.copyOf(key);
            pairs = List.copyOf(pairs);
        }

        /** A step joining by its column pairs and condition, calling no routine. */
        public Hop(int position, String alias, Table table, List<KeyColumn> key, List<Pair> pairs, Condition filter) {
            this(position, alias, table, key, pairs, filter, null);
        }
    }

    /**
     * How many rows a lift's path reaches per record, as {@code graphitron_join_path_reach} states it:
     * one, several by a key, or a number the catalog cannot judge, a condition's alone or a routine's.
     */
    public enum Reach { ONE, SEVERAL_BY_KEY, UNJUDGED }

    /**
     * The key each record hands a lift and where the lift binds it, in key order: the table whose key
     * the record holds, that key's columns, read off the record, and the columns of the table the
     * lift's statement starts at that each value is bound at. They are the same columns where the
     * statement starts at the record's own table; where it starts one step on, at the table the step
     * arrives at, the record's key is bound at the step's arriving columns.
     */
    public record Binding(Table table, List<KeyColumn> read, List<KeyColumn> bound) {
        public Binding {
            Objects.requireNonNull(table, "table");
            read = List.copyOf(read);
            bound = List.copyOf(bound);
            if (read.size() != bound.size()) {
                throw new IllegalArgumentException("a lift's key reads " + read.size() + " columns and binds "
                    + bound.size());
            }
        }
    }

    /**
     * One lifting occurrence: its coordinate, the type its rows are projected as, whether it lifts
     * one record or a list, whether it starts at a root or under an object, the table its statement
     * starts at and that table's primary key, the hops from that table to the one the target is read
     * off, empty for a service, its path's reach and whether a condition filters it, as the store
     * states them for the path, and how each record's key binds at the table it starts at.
     */
    public record Row(String coordinate, String targetType, boolean list, boolean root, Table table,
                      List<KeyColumn> key, List<Hop> hops, Reach reach, boolean filtered, Binding binding) {
        public Row {
            Objects.requireNonNull(coordinate, "coordinate");
            Objects.requireNonNull(targetType, "targetType");
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(reach, "reach");
            key = List.copyOf(key);
            hops = List.copyOf(hops);
            Objects.requireNonNull(binding, "binding");
        }

        /** A lift whose records are rows of the table it starts at, keyed by its primary key. */
        public Row(String coordinate, String targetType, boolean list, boolean root, Table table,
                   List<KeyColumn> key, List<Hop> hops, Reach reach, boolean filtered) {
            this(coordinate, targetType, list, root, table, key, hops, reach, filtered, new Binding(table, key, key));
        }

        /** A lift with no hops: the target is read off the lifted table itself, one row per record. */
        public Row(String coordinate, String targetType, boolean list, boolean root, Table table,
                   List<KeyColumn> key) {
            this(coordinate, targetType, list, root, table, key, List.of(), Reach.ONE, false);
        }

        /** The table the target is read off: the last hop's, or the lifted table's with none. */
        public Table terminal() {
            return hops.isEmpty() ? table : hops.getLast().table();
        }

        /** The primary key of {@link #terminal()}, in key order. */
        public List<KeyColumn> terminalKey() {
            return hops.isEmpty() ? key : hops.getLast().key();
        }

        /**
         * Whether the lift reads the records' own rows back: it starts at the table the records are of,
         * binds their key at that table's own key and takes no hop. Only then does a record answering
         * no row say its row is gone; along a path, no row is the answer where the read finds none.
         */
        public boolean rereads() {
            return hops.isEmpty() && binding.table().equals(table) && binding.read().equals(binding.bound());
        }

        /**
         * Whether the lift answers every record in a slot of its own, a null where no row is: its
         * path reaches one row, unfiltered. A filtered path, or one that may reach several rows,
         * answers the rows it finds instead, so a record whose row is gone after such a hop answers
         * nothing.
         */
        public boolean slotted() {
            return reach == Reach.ONE && !filtered;
        }
    }

    /**
     * The graph's lifting producers, by coordinate, as {@code graphitron_occurrence_lift} states
     * them: the services', then the routine writes'. Two statements, one per kind of producer, since a
     * routine write's row carries its path and a service's has none. The children lifted off what a
     * root producer hands its object are {@link #children}.
     */
    public static List<Row> read(StoreHandle store) {
        var rows = new ArrayList<Row>(services(store));
        rows.addAll(routineWrites(store));
        return List.copyOf(rows);
    }

    /**
     * The inserts and updates on the mutation root whose rows the store states lifted
     * ({@code graphitron_occurrence_lift}): the rows the write wrote, read off the written table by its
     * key, one or a list as the field returns them. Apart from {@link #read}, whose rows stay the
     * services' and the routine writes'.
     */
    public static List<Row> writes(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE;
        var l = GRAPHITRON_OCCURRENCE_LIFT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        return store.dsl()
            .select(w.COORDINATE, ft.TARGET_TYPE_NAME, l.SHAPE, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN,
                t.JOOQ_NAME, t.RECORD_CLASS_FQN, key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME))
            .from(w)
            .join(l).on(l.GRAPH_NAME.eq(w.GRAPH_NAME), l.COORDINATE.eq(w.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(w.GRAPH_NAME), o.COORDINATE.eq(w.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(t).on(t.SOURCE_NAME.eq(l.ANCHOR_SOURCE_NAME), t.TABLE_SCHEMA.eq(l.ANCHOR_SCHEMA),
                t.TABLE_NAME.eq(l.ANCHOR_TABLE))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.in("INSERT", "UPDATE"))
            .orderBy(w.COORDINATE)
            .fetch(rec -> new Row(rec.value1(), rec.value2(), "RECORD_LIST".equals(rec.value3()), true,
                new Table(rec.value4(), rec.value5(), rec.value6(), rec.value7(), rec.value8()),
                rec.value9()));
    }

    /**
     * The children a root producer's object lifts off the records the producer handed it, by
     * coordinate, as {@code graphitron_occurrence_producer_lift} states them: every child of a root
     * producer whose key is read off the records' columns and whose target binds a table, whatever
     * the producer is. A write's payload field reads after the write as any lift reads after a load,
     * and a routine read's payload field likewise.
     *
     * <p>Each row is the lift as stored. Its statement starts where the lift starts: at the table whose
     * key the records hold, or, where the lift starts at its path's first hop, at the table that hop
     * arrives at, the records' key bound at the hop's arriving columns
     * ({@code graphitron_occurrence_producer_lift_column}). The hops are the path's steps after that
     * start, toward the need the lift walks. Whether it lifts one record or a list is what the child
     * produces ({@code graphitron_occurrence_producer_result}), the many records a write taking a list
     * hands its payload being a list; its path's reach and whether a condition filters it are
     * {@code graphitron_join_path_reach}'s, so a path reaching one row unfiltered answers every record
     * in its slot and any other the rows it finds, in the records' order and then the terminal
     * table's key. Every such lift is batched: it runs once over all the records the producer handed,
     * whatever the root field's list-ness, and answers each in their order.
     */
    public static List<Row> children(StoreHandle store) {
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var o = GRAPHITRON_OCCURRENCE;
        var pp = GRAPHITRON_OCCURRENCE_PRODUCER;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var tt = GRAPHITRON_TABLETYPE;
        var res = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var lc0 = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN.as("lift_first_key_column");
        var kt = SQL_TABLE.as("lift_key_table");
        var ks = SQL_SCHEMA.as("lift_key_schema");
        var bt = SQL_TABLE.as("lift_start_table");
        var bs = SQL_SCHEMA.as("lift_start_schema");
        var r = GRAPHITRON_JOIN_PATH_REACH;
        return store.dsl()
            .select(o.COORDINATE, ft.TARGET_TYPE_NAME, res.SHAPE,
                row(bt.SOURCE_NAME, bt.TABLE_SCHEMA, bt.TABLE_NAME, bt.CLASS_FQN, bs.TABLES_CLASS_FQN, bt.JOOQ_NAME,
                    bt.RECORD_CLASS_FQN).mapping((source, schema, name, tableClass, constants, field, record) ->
                        new TableAt(source, schema, new Table(name, tableClass, constants, field, record))),
                key(bt.SOURCE_NAME, bt.TABLE_SCHEMA, bt.TABLE_NAME),
                row(kt.TABLE_NAME, kt.CLASS_FQN, ks.TABLES_CLASS_FQN, kt.JOOQ_NAME, kt.RECORD_CLASS_FQN)
                    .mapping(Table::new),
                binding(kr), hopsAfter(kr), r.REACH, r.FILTERED,
                tt.TABLE_SOURCE_NAME, tt.TABLE_SCHEMA, tt.TABLE_NAME)
            .from(kr)
            .join(o).on(o.GRAPH_NAME.eq(kr.GRAPH_NAME), o.COORDINATE.eq(kr.COORDINATE))
            // The parent is a root producer, the object it hands its records being its field's value.
            .join(pp).on(pp.GRAPH_NAME.eq(o.GRAPH_NAME), pp.COORDINATE.eq(o.PARENT_COORDINATE), pp.START.eq("ROOT"))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            // The target binds a table, which its rows are read off.
            .join(tt).on(tt.GRAPH_NAME.eq(ft.GRAPH_NAME), tt.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
            .join(res).on(res.GRAPH_NAME.eq(o.GRAPH_NAME), res.COORDINATE.eq(o.COORDINATE))
            .join(kt).on(kt.SOURCE_NAME.eq(kr.KEY_SOURCE_NAME), kt.TABLE_SCHEMA.eq(kr.KEY_SCHEMA),
                kt.TABLE_NAME.eq(kr.KEY_TABLE))
            .join(ks).on(ks.SOURCE_NAME.eq(kt.SOURCE_NAME), ks.TABLE_SCHEMA.eq(kt.TABLE_SCHEMA))
            // The table the statement starts at: where the key's first column is bound.
            .join(lc0).on(lc0.GRAPH_NAME.eq(kr.GRAPH_NAME), lc0.COORDINATE.eq(kr.COORDINATE), lc0.KEY_POSITION.eq(0))
            .join(bt).on(bt.SOURCE_NAME.eq(lc0.BOUND_SOURCE_NAME), bt.TABLE_SCHEMA.eq(lc0.BOUND_SCHEMA),
                bt.TABLE_NAME.eq(lc0.BOUND_TABLE))
            .join(bs).on(bs.SOURCE_NAME.eq(bt.SOURCE_NAME), bs.TABLE_SCHEMA.eq(bt.TABLE_SCHEMA))
            .leftJoin(r).on(r.GRAPH_NAME.eq(kr.GRAPH_NAME), r.COORDINATE.eq(kr.COORDINATE),
                r.TARGET_TYPE.eq(kr.PATH_TARGET_TYPE))
            .where(kr.GRAPH_NAME.eq(store.graphName()), kr.READ.eq("COLUMNS"))
            .orderBy(o.COORDINATE)
            .fetch(rec -> {
                String coordinate = rec.value1();
                if (rec.value9() == null) {
                    throw new IllegalStateException("Graphitron generator bug (lift): the store states " + coordinate
                        + " a lift along a path whose reach it does not state");
                }
                var start = rec.value4();
                var hops = rec.value8();
                // The path reaches the target's table: the last hop's, or the start's with none.
                var landing = hops.isEmpty() ? List.of(start.source(), start.schema(), start.table().sqlName())
                    : List.of(hops.getLast().source(), hops.getLast().schema(), hops.getLast().hop().table().sqlName());
                if (!landing.equals(List.of(rec.value11(), rec.value12(), rec.value13()))) {
                    throw new IllegalStateException("Graphitron generator bug (lift): the store states " + coordinate
                        + " a lift whose path does not reach the table its target binds");
                }
                var binding = rec.value7();
                // Batched whole: one statement over every record the producer handed.
                return new Row(coordinate, rec.value2(), "RECORD_LIST".equals(rec.value3()), true,
                    start.table(), rec.value5(), hops.stream().map(PathHop::hop).toList(),
                    Reach.valueOf(rec.value9()), rec.value10(),
                    new Binding(rec.value6(), binding.stream().map(BoundColumn::read).toList(),
                        binding.stream().map(BoundColumn::bound).toList()));
            });
    }

    /** A table with the catalog entry and schema it is in. */
    private record TableAt(String source, String schema, Table table) {}

    /** The service producers lifting what their call hands back, by coordinate. */
    private static List<Row> services(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var l = GRAPHITRON_OCCURRENCE_LIFT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        return store.dsl()
            .select(p.COORDINATE, ft.TARGET_TYPE_NAME, l.SHAPE, p.START, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN,
                t.JOOQ_NAME, t.RECORD_CLASS_FQN, key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME))
            .from(p)
            // The store states which producers lift and the table they lift from.
            .join(l).on(l.GRAPH_NAME.eq(p.GRAPH_NAME), l.COORDINATE.eq(p.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(t).on(t.SOURCE_NAME.eq(l.ANCHOR_SOURCE_NAME), t.TABLE_SCHEMA.eq(l.ANCHOR_SCHEMA),
                t.TABLE_NAME.eq(l.ANCHOR_TABLE))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("SERVICE"))
            .orderBy(p.COORDINATE)
            .fetch(rec -> new Row(rec.value1(), rec.value2(), "RECORD_LIST".equals(rec.value3()),
                "ROOT".equals(rec.value4()),
                new Table(rec.value5(), rec.value6(), rec.value7(), rec.value8(), rec.value9()),
                rec.value10()));
    }

    /**
     * The routine writes on the mutation root whose records the store states lifted
     * ({@code graphitron_occurrence_lift}): the anchor its path's first step reaches, the hops the
     * steps after it.
     */
    private static List<Row> routineWrites(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var l = GRAPHITRON_OCCURRENCE_LIFT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var first = GRAPHITRON_JOIN_PATH_STEP.as("anchor_step");
        var r = GRAPHITRON_JOIN_PATH_REACH;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        return store.dsl()
            .select(p.COORDINATE, ft.TARGET_TYPE_NAME, l.SHAPE, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN,
                t.JOOQ_NAME, t.RECORD_CLASS_FQN, key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME), hops(first),
                r.REACH, r.FILTERED)
            .from(p)
            // The store states which routine writes lift and the anchor they lift from.
            .join(l).on(l.GRAPH_NAME.eq(p.GRAPH_NAME), l.COORDINATE.eq(p.COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            // The path's first step, whose followers are the hops.
            .join(first).on(first.GRAPH_NAME.eq(p.GRAPH_NAME), first.COORDINATE.eq(p.COORDINATE),
                first.TARGET_TYPE.eq(ft.TARGET_TYPE_NAME), first.POSITION.eq(0))
            // The path's reach, its first step's included: that step arrives at the anchor by the key
            // the routine's result is matched to by name, so it reaches one row unfiltered, and the
            // path reaches what the hops after it do.
            .leftJoin(r).on(r.GRAPH_NAME.eq(first.GRAPH_NAME), r.COORDINATE.eq(first.COORDINATE),
                r.TARGET_TYPE.eq(first.TARGET_TYPE))
            .join(t).on(t.SOURCE_NAME.eq(l.ANCHOR_SOURCE_NAME), t.TABLE_SCHEMA.eq(l.ANCHOR_SCHEMA),
                t.TABLE_NAME.eq(l.ANCHOR_TABLE))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("ROUTINE"))
            .orderBy(p.COORDINATE)
            .fetch(rec -> {
                if (rec.value11() == null) {
                    throw new IllegalStateException("Graphitron generator bug (lift): the store states " + rec.value1()
                        + " a lift along a path whose reach it does not state");
                }
                return new Row(rec.value1(), rec.value2(), "RECORD_LIST".equals(rec.value3()), true,
                    new Table(rec.value4(), rec.value5(), rec.value6(), rec.value7(), rec.value8()),
                    rec.value9(), rec.value10(), Reach.valueOf(rec.value11()), rec.value12());
            });
    }

    /**
     * The steps of {@code anchor}'s path after it, in path order, each with its table and that
     * table's key, its column pairs as the store orients them and the condition method it filters by.
     */
    private static Field<List<Hop>> hops(no.sikt.graphitron.model.tables.GraphitronJoinPathStep anchor) {
        return stepsAfter(anchor.GRAPH_NAME, anchor.COORDINATE, anchor.TARGET_TYPE, anchor.POSITION, PathHop::hop);
    }

    /** A hop with the catalog entry and schema of the table it arrives at. */
    private record PathHop(String source, String schema, Hop hop) {}

    /**
     * The steps of a lift's path after the hop it starts at, else every step, toward the need it walks,
     * in path order.
     */
    private static Field<List<PathHop>> hopsAfter(no.sikt.graphitron.model.tables.GraphitronOccurrenceProducerLift lift) {
        return stepsAfter(lift.GRAPH_NAME, lift.COORDINATE, lift.PATH_TARGET_TYPE,
            coalesce(lift.START_POSITION, inline(-1)), java.util.function.Function.identity());
    }

    /**
     * The steps of the path of {@code coordinate} toward {@code targetType} after {@code after}, in path
     * order, each with its table and that table's key, its column pairs as the store orients them, the
     * condition method it filters by and the routine it calls ({@link RoutineStepQuery#at}), each
     * mapped by {@code as}.
     */
    private static <T> Field<List<T>> stepsAfter(Field<String> graph, Field<String> coordinate,
                                                 Field<String> targetType, Field<Integer> after,
                                                 java.util.function.Function<PathHop, T> as) {
        var s = GRAPHITRON_JOIN_PATH_STEP.as("hop_step");
        var m = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var t = SQL_TABLE.as("hop_table");
        var ts = SQL_SCHEMA.as("hop_table_schema");
        return multiset(
            select(s.POSITION, t.TABLE_NAME, t.CLASS_FQN, ts.TABLES_CLASS_FQN, t.JOOQ_NAME, t.RECORD_CLASS_FQN,
                key(t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME), pairs(s), m.METHOD_CLASS_NAME, m.METHOD_NAME,
                t.SOURCE_NAME, t.TABLE_SCHEMA, RoutineStepQuery.at(s.GRAPH_NAME, s.COORDINATE, s.TARGET_TYPE, s.POSITION))
                .from(s)
                .join(t).on(t.SOURCE_NAME.eq(s.TO_SOURCE_NAME), t.TABLE_SCHEMA.eq(s.TO_SCHEMA),
                    t.TABLE_NAME.eq(s.TO_TABLE))
                .join(ts).on(ts.SOURCE_NAME.eq(t.SOURCE_NAME), ts.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
                .leftJoin(m).on(m.GRAPH_NAME.eq(s.GRAPH_NAME), m.COORDINATE.eq(s.COORDINATE),
                    m.TARGET_TYPE.eq(s.TARGET_TYPE), m.POSITION.eq(s.POSITION))
                .where(s.GRAPH_NAME.eq(graph), s.COORDINATE.eq(coordinate), s.TARGET_TYPE.eq(targetType),
                    s.POSITION.gt(after))
                .orderBy(s.POSITION))
            .convertFrom(rs -> rs.map(h -> as.apply(new PathHop(h.value11(), h.value12(), new Hop(h.value1(),
                "hop" + h.value1(), new Table(h.value2(), h.value3(), h.value4(), h.value5(), h.value6()), h.value7(),
                h.value8(), h.value9() == null || h.value10() == null ? null : new Condition(h.value9(), h.value10()),
                h.value13().isEmpty() ? null : h.value13().getFirst())))));
    }

    /** One cell of a lift's key: the record's column it is read off and the start table's column it binds. */
    private record BoundColumn(KeyColumn read, KeyColumn bound) {}

    /**
     * The key {@code lift} reads off each record and where it binds it, in key order: the column of the
     * key's constraint at each position, and the column the lift's column states bound there.
     */
    private static Field<List<BoundColumn>> binding(no.sikt.graphitron.model.tables.GraphitronOccurrenceProducerLift lift) {
        var lc = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
        var kc = SQL_CONSTRAINT_COLUMN.as("lift_key_column");
        var read = SQL_COLUMN.as("lift_read_column");
        var bound = SQL_COLUMN.as("lift_bound_column");
        return multiset(
            select(read.COLUMN_NAME, read.JOOQ_NAME, read.BINDING_TYPE, read.DATABASE_TYPE,
                bound.COLUMN_NAME, bound.JOOQ_NAME, bound.BINDING_TYPE, bound.DATABASE_TYPE)
                .from(lc)
                .join(kc).on(kc.SOURCE_NAME.eq(lift.KEY_SOURCE_NAME), kc.TABLE_SCHEMA.eq(lift.KEY_SCHEMA),
                    kc.TABLE_NAME.eq(lift.KEY_TABLE), kc.CONSTRAINT_NAME.eq(lift.KEY_CONSTRAINT),
                    kc.POSITION.eq(lc.KEY_POSITION))
                .join(read).on(read.SOURCE_NAME.eq(kc.SOURCE_NAME), read.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    read.TABLE_NAME.eq(kc.TABLE_NAME), read.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .join(bound).on(bound.SOURCE_NAME.eq(lc.BOUND_SOURCE_NAME), bound.TABLE_SCHEMA.eq(lc.BOUND_SCHEMA),
                    bound.TABLE_NAME.eq(lc.BOUND_TABLE), bound.COLUMN_NAME.eq(lc.BOUND_COLUMN))
                .where(lc.GRAPH_NAME.eq(lift.GRAPH_NAME), lc.COORDINATE.eq(lift.COORDINATE))
                .orderBy(lc.KEY_POSITION))
            .convertFrom(rs -> rs.map(r -> new BoundColumn(new KeyColumn(r.value1(), r.value2(), r.value3(), r.value4()),
                new KeyColumn(r.value5(), r.value6(), r.value7(), r.value8()))));
    }

    /** A step's column pairs, in the order the step pairs them. */
    private static Field<List<Pair>> pairs(no.sikt.graphitron.model.tables.GraphitronJoinPathStep step) {
        var c = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var from = SQL_COLUMN.as("from_column");
        var to = SQL_COLUMN.as("to_column");
        return multiset(
            select(from.COLUMN_NAME, from.JOOQ_NAME, from.BINDING_TYPE, to.COLUMN_NAME, to.JOOQ_NAME,
                to.BINDING_TYPE)
                .from(c)
                .join(from).on(from.SOURCE_NAME.eq(c.FROM_SOURCE_NAME), from.TABLE_SCHEMA.eq(c.FROM_SCHEMA),
                    from.TABLE_NAME.eq(c.FROM_TABLE), from.COLUMN_NAME.eq(c.FROM_COLUMN))
                .join(to).on(to.SOURCE_NAME.eq(c.TO_SOURCE_NAME), to.TABLE_SCHEMA.eq(c.TO_SCHEMA),
                    to.TABLE_NAME.eq(c.TO_TABLE), to.COLUMN_NAME.eq(c.TO_COLUMN))
                .where(c.GRAPH_NAME.eq(step.GRAPH_NAME), c.COORDINATE.eq(step.COORDINATE),
                    c.TARGET_TYPE.eq(step.TARGET_TYPE), c.POSITION.eq(step.POSITION))
                .orderBy(c.ORDINAL))
            .convertFrom(rs -> rs.map(r -> new Pair(new Column(r.value1(), r.value2(), r.value3()),
                new Column(r.value4(), r.value5(), r.value6()))));
    }

    /** The table's primary key, in key order. */
    static Field<List<KeyColumn>> key(Field<String> source, Field<String> schema,
                                              Field<String> table) {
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
}

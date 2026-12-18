package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.grammar.ConnectionDefaults;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_CARRIER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_EDGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The child connections the store loads, as {@link ReadAdmission} admits them: per occurrence, the
 * page each parent is read ({@link PageValues}: the table, the field's default order, its page size,
 * what it selects and the condition method the table has),
 * the table its parent's key is read off, the table that key binds and the columns it binds there,
 * the hops on from that table to the shared one, and the frame and connection its fetcher runs in. {@link ChildLoadEmitter} renders its
 * body.
 */
public final class ChildLoadQuery {

    private ChildLoadQuery() {}

    /**
     * One column of the key a child's page is correlated by, as its lift states it
     * ({@code graphitron_occurrence_producer_lift_column}): the column of the parent's table the value
     * is read off, and the column of the table the page starts at that it equals.
     */
    public record Correlation(ColumnRef key, ColumnRef base) {
        public Correlation {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(base, "base");
        }
    }

    /**
     * One child connection the store loads: the page each parent reads, the table the parent's key is
     * read off, the table the page starts at, which the key binds, the key's columns in key order, the
     * hops on from that table to the shared one, none where the page starts at it, and its frame and
     * connection.
     */
    public record Load(PageValues page, TableRef parentTable, TableRef anchor, List<Correlation> correlation,
                       List<RootQuery.JoinHop> hops, FrameQuery.Row frame, Optional<ConnectionQuery.Row> connection) {
        public Load {
            Objects.requireNonNull(page, "page");
            Objects.requireNonNull(parentTable, "parentTable");
            Objects.requireNonNull(anchor, "anchor");
            correlation = List.copyOf(correlation);
            hops = List.copyOf(hops);
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(connection, "connection");
        }

        public String coordinate() {
            return page.coordinate();
        }
    }

    /**
     * The graph's child loads by occurrence, and the child reads the store does not load, by
     * occurrence, with every reason that holds. A field read at several occurrences is none
     * of the loads ({@link ReadAdmission.Exclusion#SHARED_FIELD}), so a field names at most
     * one load.
     */
    public record Loads(Map<String, Load> byOccurrence, Map<String, java.util.Set<ReadAdmission.Exclusion>> excluded) {
        public Loads {
            byOccurrence = Map.copyOf(byOccurrence);
            excluded = Map.copyOf(excluded);
        }

        /** No child load: a run with no store. */
        public static Loads none() {
            return new Loads(Map.of(), Map.of());
        }

        /** The load of {@code parentType.fieldName}, where the store loads it. */
        public Optional<Load> loadFor(String parentType, String fieldName) {
            return byOccurrence.values().stream()
                .filter(load -> load.page().parentType().equals(parentType) && load.page().fieldName().equals(fieldName))
                .findFirst();
        }

        /** The occurrences loaded. */
        public java.util.Set<String> coordinates() {
            return new java.util.TreeSet<>(byOccurrence.keySet());
        }
    }

    /** One step on from the table a load's key binds, as stored: the table it reaches, its column pairs and condition methods. */
    private record Step(String source, String schema, String table, List<List<String>> pairs,
                        List<RootQuery.JoinMethod> methods) {}

    /**
     * {@code steps} as joins on from {@code anchor}, each pair resolved against the generated classes of
     * the tables it joins; {@code null} where a step reaches a table the catalog has no class for.
     */
    private static List<RootQuery.JoinHop> hops(StoreHandle store, String coordinate, TableRef anchor,
                                                List<Step> steps) {
        var hops = new ArrayList<RootQuery.JoinHop>();
        var left = anchor;
        for (var step : steps) {
            var target = RootQuery.tableRef(store, step.source(), step.schema(), step.table());
            if (target == null) {
                return null;
            }
            var from = left;
            var pairs = step.pairs().stream().map(pair -> new RootQuery.Pair(RootQuery.columnOf(from, pair.get(0)),
                RootQuery.columnOf(target, pair.get(1)))).toList();
            if (pairs.stream().anyMatch(pair -> pair.from() == null || pair.to() == null)
                    || pairs.isEmpty() && step.methods().isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                    + coordinate + " a step to " + step.table() + " pairing a column its table's generated class"
                    + " does not carry, or joining by neither a column pair nor a condition");
            }
            hops.add(new RootQuery.JoinHop(target, pairs, step.methods()));
            left = target;
        }
        return hops;
    }

    /** The default order of one load: its choice, the table it is read against, and its keys in order. */
    private record Order(RootQuery.DefaultOrder order, List<RootQuery.Key> keys) {}

    /** Every child load the store states, and every child read it does not. */
    public static Loads read(StoreHandle store) {
        var verdicts = ReadAdmission.read(store);
        var excluded = new LinkedHashMap<String, java.util.Set<ReadAdmission.Exclusion>>();
        var admitted = new java.util.TreeSet<String>();
        var overParticipants = new java.util.HashSet<String>();
        verdicts.values().stream().filter(v -> !v.root()).forEach(v -> {
            if (v.admitted() && v.discriminated()) overParticipants.add(v.coordinate());
            if (v.admitted()) admitted.add(v.coordinate());
            else excluded.put(v.coordinate(), v.exclusions());
        });
        if (admitted.isEmpty()) {
            return new Loads(Map.of(), excluded);
        }
        var discriminated = DiscriminatedPageQuery.read(store);
        var frames = new LinkedHashMap<String, FrameQuery.Row>();
        FrameQuery.read(store, admitted).stream().filter(row -> admitted.contains(row.coordinate()))
            .forEach(row -> frames.put(row.coordinate(), row));
        var connections = ConnectionQuery.read(store);
        var orders = orders(store, admitted);
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var cn = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        var gc = GRAPHITRON_CONNECTION;
        var ge = GRAPHITRON_EDGE;
        var te = GRAPHITRON_TABLETYPE;
        var cc = GRAPHITRON_CONNECTION_CARRIER;
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        var m = STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
        var lc = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
        var lc0 = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN.as("child_load_first_key_column");
        var fc = SQL_COLUMN.as("child_load_key_column");
        var tc = SQL_COLUMN.as("child_load_base_column");
        // The key's columns as the lift states them, read off the parent and bound where the page starts, in key order.
        var correlation = multiset(select(fc.COLUMN_NAME, fc.JOOQ_NAME, fc.BINDING_TYPE, fc.DATABASE_TYPE,
                    tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE, tc.DATABASE_TYPE)
                .from(lc)
                .join(fc).on(fc.SOURCE_NAME.eq(lc.READ_SOURCE_NAME), fc.TABLE_SCHEMA.eq(lc.READ_SCHEMA),
                    fc.TABLE_NAME.eq(lc.READ_TABLE), fc.COLUMN_NAME.eq(lc.READ_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(lc.BOUND_SOURCE_NAME), tc.TABLE_SCHEMA.eq(lc.BOUND_SCHEMA),
                    tc.TABLE_NAME.eq(lc.BOUND_TABLE), tc.COLUMN_NAME.eq(lc.BOUND_COLUMN))
                .where(lc.GRAPH_NAME.eq(kr.GRAPH_NAME), lc.COORDINATE.eq(kr.COORDINATE))
                .orderBy(lc.KEY_POSITION))
            .convertFrom(rs -> rs.map(r -> new Correlation(new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8()))));
        // The hops on from the table the key binds, toward the need the lift walks: after the one the
        // query starts at, else every one; each with its column pairs and its condition methods.
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var sm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var steps = multiset(select(js.TO_SOURCE_NAME, js.TO_SCHEMA, js.TO_TABLE,
                    multiset(select(sc.FROM_COLUMN, sc.TO_COLUMN).from(sc)
                        .where(sc.GRAPH_NAME.eq(js.GRAPH_NAME), sc.COORDINATE.eq(js.COORDINATE),
                            sc.TARGET_TYPE.eq(js.TARGET_TYPE), sc.POSITION.eq(js.POSITION))
                        .orderBy(sc.ORDINAL)).convertFrom(rs -> rs.map(r -> List.of(r.value1(), r.value2()))),
                    multiset(select(sm.METHOD_CLASS_NAME, sm.METHOD_NAME).from(sm)
                        .where(sm.GRAPH_NAME.eq(js.GRAPH_NAME), sm.COORDINATE.eq(js.COORDINATE),
                            sm.TARGET_TYPE.eq(js.TARGET_TYPE), sm.POSITION.eq(js.POSITION))
                        .orderBy(sm.METHOD_CLASS_NAME, sm.METHOD_NAME))
                        .convertFrom(rs -> rs.map(r -> new RootQuery.JoinMethod(r.value1(), r.value2()))))
                .from(js)
                .where(js.GRAPH_NAME.eq(kr.GRAPH_NAME), js.COORDINATE.eq(kr.COORDINATE),
                    js.TARGET_TYPE.eq(kr.PATH_TARGET_TYPE), js.POSITION.gt(coalesce(kr.START_POSITION, inline(-1))))
                .orderBy(js.POSITION))
            .convertFrom(rs -> rs.map(r -> new Step(r.value1(), r.value2(), r.value3(), r.value4(), r.value5())));
        var session = field(exists(selectOne().from(ts)
            .where(ts.GRAPH_NAME.eq(ge.GRAPH_NAME), ts.TYPE_NAME.eq(ge.ITEM_TYPE_NAME))));
        // The condition method the shared table has, where the field filters it: the one table the
        // admission lets a loaded child's condition be stated on.
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var cs = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var out = new LinkedHashMap<String, Load>();
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, ge.ITEM_TYPE_NAME, te.TABLE_SOURCE_NAME, te.TABLE_SCHEMA,
                te.TABLE_NAME, cc.DEFAULT_FIRST_VALUE, lc0.READ_SOURCE_NAME, lc0.READ_SCHEMA, lc0.READ_TABLE, correlation,
                m.MAX_PAGE_SIZE, session, cs.TAKES_CONTEXT, cs.TAKES_SESSION, cs.TAKES_PARENT_KEYS,
                lc0.BOUND_SOURCE_NAME, lc0.BOUND_SCHEMA, lc0.BOUND_TABLE, steps)
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(cn).on(cn.GRAPH_NAME.eq(o.GRAPH_NAME), cn.COORDINATE.eq(o.COORDINATE))
            .join(gc).on(gc.GRAPH_NAME.eq(cn.GRAPH_NAME), gc.TYPE_NAME.eq(cn.CONNECTION_TYPE_NAME))
            .join(ge).on(ge.GRAPH_NAME.eq(gc.GRAPH_NAME), ge.TYPE_NAME.eq(gc.EDGE_TYPE_NAME))
            .join(te).on(te.GRAPH_NAME.eq(ge.GRAPH_NAME), te.TYPE_NAME.eq(ge.ITEM_TYPE_NAME))
            .join(kr).on(kr.GRAPH_NAME.eq(o.GRAPH_NAME), kr.COORDINATE.eq(o.COORDINATE))
            .leftJoin(lc0).on(lc0.GRAPH_NAME.eq(kr.GRAPH_NAME), lc0.COORDINATE.eq(kr.COORDINATE), lc0.KEY_POSITION.eq(0))
            .leftJoin(cc).on(cc.GRAPH_NAME.eq(f.GRAPH_NAME), cc.COORDINATE.eq(f.COORDINATE))
            .leftJoin(m).on(m.GRAPH_NAME.eq(o.GRAPH_NAME))
            .leftJoin(bt).on(bt.GRAPH_NAME.eq(o.GRAPH_NAME), bt.COORDINATE.eq(o.COORDINATE),
                bt.TABLE_SOURCE_NAME.eq(te.TABLE_SOURCE_NAME), bt.TABLE_SCHEMA.eq(te.TABLE_SCHEMA),
                bt.TABLE_NAME.eq(te.TABLE_NAME))
            .leftJoin(cs).on(cs.GRAPH_NAME.eq(bt.GRAPH_NAME), cs.COORDINATE.eq(bt.COORDINATE), cs.BOUND.eq(bt.BOUND))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.in(admitted))
            .orderBy(o.COORDINATE)
            .forEach(row -> {
                String coordinate = row.value1();
                var table = RootQuery.tableRef(store, row.value5(), row.value6(), row.value7());
                var parent = row.value9() == null ? null : RootQuery.tableRef(store, row.value9(), row.value10(), row.value11());
                var anchor = row.value18() == null ? null : RootQuery.tableRef(store, row.value18(), row.value19(), row.value20());
                var order = orders.get(coordinate);
                if (table == null || parent == null || anchor == null || order == null || row.value12().isEmpty()) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " and states it no table, key column, default order or table its key binds;"
                        + " a connection with nothing to order by is LIST_ORDER_UNDETERMINED");
                }
                // The hops on from the table the key binds: after the one the lift starts at, else every one.
                var hops = hops(store, coordinate, anchor, row.value21());
                if (hops == null || !(hops.isEmpty() ? anchor : hops.getLast().target()).equals(table)) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " and states no path from the table its key binds to the table it reads");
                }
                // Participants where the admission reads the occurrence's as told apart by a discriminator.
                var told = discriminated.get(coordinate);
                if (overParticipants.contains(coordinate) != (told != null)) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the admission and the"
                        + " discriminated page disagree on whether " + coordinate + " reads participants");
                }
                PageValues.Selection selection = told != null ? new PageValues.Participants(told)
                    : new PageValues.Projected(row.value4(), Boolean.TRUE.equals(row.value14()));
                var frame = frames.get(coordinate);
                if (frame == null) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " and states no frame for it; the queries have drifted");
                }
                int pageSize = row.value8() != null ? row.value8()
                    : ConnectionDefaults.defaultPageSize(row.value13() == null ? OptionalInt.empty()
                        : OptionalInt.of(row.value13()));
                var connection = Optional.ofNullable(connections.get(coordinate));
                var page = new PageValues(coordinate, row.value2(), row.value3(), row.value4(), table,
                    order.keys(), order.order(), pageSize, selection,
                    connection.map(ConnectionQuery.Row::outcome).orElse(null),
                    row.value15() == null ? null : new RootQuery.Signature(row.value15(), row.value16(),
                        row.value17()));
                out.put(coordinate, new Load(page, parent, anchor, row.value12(), hops, frame, connection));
            });
        if (!out.keySet().equals(admitted)) {
            var missing = new java.util.TreeSet<>(admitted);
            missing.removeAll(out.keySet());
            throw new IllegalStateException("Graphitron generator bug (child load): the store admits " + missing
                + " and states no connection of a table type it is read off; the queries have drifted");
        }
        return new Loads(out, excluded);
    }

    /**
     * Each load's default order, by occurrence: the choice it is read in where the client picks none,
     * the table that choice is read against, and its keys, its written keys in sequence on the shared
     * table and then the columns completing them, each turned where the default is read descending. The
     * keyed page sorts and seeks through the order's method, which walks a key's hops itself, so a key
     * here names only the column the method's carrier holds.
     */
    private static Map<String, Order> orders(StoreHandle store, java.util.Set<String> admitted) {
        var o = GRAPHITRON_OCCURRENCE_ORDERING;
        var k = GRAPHITRON_OCCURRENCE_ORDERING_KEY;
        var kc = GRAPHITRON_OCCURRENCE_ORDERING_KEY_COLUMN;
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var other = GRAPHITRON_OCCURRENCE_BINDING_TABLE.as("child_order_other_bound");
        var sc = GRAPHITRON_OCCURRENCE_ORDERING_COMPLETION;
        var op = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var c = SQL_COLUMN;
        var cc = SQL_COLUMN.as("child_order_completion_column");
        // The written keys, on the table the participants share and not on a participant's own.
        var keys = multiset(select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, c.NULLABLE, k.KIND,
                    k.DIRECTION, k.COLLATION, bt.TABLE_SOURCE_NAME, bt.TABLE_SCHEMA, bt.TABLE_NAME)
                .from(k)
                .join(bt).on(bt.GRAPH_NAME.eq(k.GRAPH_NAME), bt.COORDINATE.eq(k.COORDINATE), bt.BOUND.eq(k.BOUND))
                .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.COORDINATE.eq(k.COORDINATE),
                    kc.CHOICE.eq(k.CHOICE), kc.BOUND.eq(k.BOUND), kc.POSITION.eq(k.POSITION))
                .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .where(k.GRAPH_NAME.eq(o.GRAPH_NAME), k.COORDINATE.eq(o.COORDINATE), k.CHOICE.eq(o.DEFAULT_CHOICE),
                    notExists(selectOne().from(op).where(op.GRAPH_NAME.eq(bt.GRAPH_NAME),
                        op.COORDINATE.eq(bt.COORDINATE), op.RECOGNIZED_BY.eq("DISCRIMINATOR"),
                        op.TABLE_SOURCE_NAME.eq(bt.TABLE_SOURCE_NAME), op.TABLE_SCHEMA.eq(bt.TABLE_SCHEMA),
                        op.TABLE_NAME.eq(bt.TABLE_NAME), op.TABLE_NAME.ne(op.BASE_NAME))))
                .orderBy(k.POSITION, k.BOUND));
        // The columns completing them, where the occurrence binds one table.
        var completion = multiset(select(cc.COLUMN_NAME, cc.JOOQ_NAME, cc.BINDING_TYPE, cc.DATABASE_TYPE, sc.DIRECTION)
                .from(sc)
                .join(cc).on(cc.SOURCE_NAME.eq(sc.TABLE_SOURCE_NAME), cc.TABLE_SCHEMA.eq(sc.TABLE_SCHEMA),
                    cc.TABLE_NAME.eq(sc.TABLE_NAME), cc.COLUMN_NAME.eq(sc.COLUMN_NAME))
                .where(sc.GRAPH_NAME.eq(o.GRAPH_NAME), sc.COORDINATE.eq(o.COORDINATE), sc.CHOICE.eq(o.DEFAULT_CHOICE),
                    notExists(selectOne().from(other).where(other.GRAPH_NAME.eq(sc.GRAPH_NAME),
                        other.COORDINATE.eq(sc.COORDINATE), other.BOUND.ne(sc.BOUND))))
                .orderBy(sc.POSITION));
        var out = new LinkedHashMap<String, Order>();
        store.dsl()
            .select(o.COORDINATE, o.DEFAULT_CHOICE, o.DEFAULT_DIRECTION, keys, completion)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.in(admitted))
            .forEach(row -> {
                if (row.value4().isEmpty()) {
                    return;
                }
                boolean descending = "DESC".equals(row.value3());
                var first = row.value4().getFirst();
                var table = RootQuery.tableRef(store, first.value9(), first.value10(), first.value11());
                if (table == null) {
                    return;
                }
                var ordered = new ArrayList<RootQuery.Key>();
                row.value4().forEach(key -> ordered.add(new RootQuery.Key(
                    key.value1() == null ? null : new ColumnRef(key.value1(), key.value2(), key.value3(), key.value4()),
                    // A key down a path sorts a parent with no related row on null.
                    "PATH".equals(key.value6()) || Boolean.TRUE.equals(key.value5()),
                    turned(key.value7(), descending), key.value8())));
                row.value5().forEach(key -> ordered.add(new RootQuery.Key(
                    new ColumnRef(key.value1(), key.value2(), key.value3(), key.value4()), false,
                    turned(key.value5(), descending), null)));
                out.put(row.value1(), new Order(new RootQuery.DefaultOrder(row.value2(), table), ordered));
            });
        return out;
    }

    /** A key's direction as the default reads it: turned where the default is read descending. */
    private static String turned(String direction, boolean descending) {
        return !descending ? direction : "DESC".equals(direction) ? "ASC" : "DESC";
    }
}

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

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION_CARRIER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_REACH;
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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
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
     * What a loaded child produces, as {@code graphitron_occurrence_producer_result.shape} states it: a
     * list of every row each parent's keys reach, the one row they reach, or a connection's page of them.
     * The admission holds every other shape back, so a load of any other is a drift the query refuses.
     */
    public enum Shape {
        LIST, SINGLE, CONNECTION
    }

    /**
     * One child the store loads: what it produces, the page each parent reads, the table the parent's
     * keys are read off, the table the page starts at, which the keys bind, the key's columns in key
     * order, the hops on from that table to the shared one, none where the page starts at it, its frame
     * and connection, whether its parent hands it several keys ({@code manyKeys}: a list of records, or a
     * member handing one) rather than one, and whether each key reaches at most one row
     * ({@code slotted}: a path reaching one row, no condition filtering it), so that a list over several
     * keys answers one slot per key, null where a key reaches no row or a record was null, and otherwise
     * every row the keys reach in their order. A list's page has no page size and surfaces no facets:
     * each parent reads every row its keys reach.
     */
    public record Load(Shape shape, PageValues page, TableRef parentTable, TableRef anchor,
                       List<Correlation> correlation, List<RootQuery.JoinHop> hops, FrameQuery.Row frame,
                       Optional<ConnectionQuery.Row> connection, boolean manyKeys, boolean slotted) {
        public Load {
            Objects.requireNonNull(shape, "shape");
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

        /** Whether each parent reads a list of every row its key reaches rather than a connection's page. */
        public boolean list() {
            return shape == Shape.LIST;
        }

        /** Whether each parent reads the one row its key reaches. */
        public boolean single() {
            return shape == Shape.SINGLE;
        }

        /**
         * Whether each key the body is handed answers one row or null, rather than its list: a single
         * record, or a list over several keys each reaching at most one row.
         */
        public boolean answersRowPerKey() {
            return single() || list() && manyKeys && slotted;
        }
    }

    /**
     * The graph's child loads by occurrence, and the child reads the store does not load, by
     * occurrence, with every reason that holds. A field read at several occurrences names a load
     * for each, its fetcher choosing one by the execution path ({@link OccurrenceDispatch}).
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

        /**
         * A load of {@code parentType.fieldName}, where the store loads it: the field's one where it is
         * read at one occurrence, the first by coordinate where at several, every one of which the store
         * then loads ({@link #loadsFor}).
         */
        public Optional<Load> loadFor(String parentType, String fieldName) {
            return loadsFor(parentType, fieldName).stream().findFirst();
        }

        /**
         * Every load of {@code parentType.fieldName}, by coordinate: one per occurrence the field is read
         * at, or none where the store loads it at none. A field's fetcher is one, so the store loads every
         * occurrence of it or none, and refuses a field it would load at some and not others
         * ({@code CHILD_READ_PARTLY_LOADED}).
         */
        public List<Load> loadsFor(String parentType, String fieldName) {
            return byOccurrence.values().stream()
                .filter(load -> load.page().parentType().equals(parentType) && load.page().fieldName().equals(fieldName))
                .sorted(java.util.Comparator.comparing(Load::coordinate))
                .toList();
        }

        /** The occurrences loaded. */
        public java.util.Set<String> coordinates() {
            return new java.util.TreeSet<>(byOccurrence.keySet());
        }
    }

    /**
     * One step on from the table a load's key binds, as stored: the table it reaches, its column pairs,
     * condition methods and the routine it calls, where it calls one.
     */
    private record Step(String source, String schema, String table, List<List<String>> pairs,
                        List<RootQuery.JoinMethod> methods, List<RoutineStepQuery.Call> routine) {}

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
            var routine = step.routine().isEmpty() ? null : step.routine().getFirst();
            if (pairs.stream().anyMatch(pair -> pair.from() == null || pair.to() == null)
                    || pairs.isEmpty() && step.methods().isEmpty() && routine == null) {
                throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                    + coordinate + " a step to " + step.table() + " pairing a column its table's generated class"
                    + " does not carry, or joining by neither a column pair, a condition nor a routine's call");
            }
            hops.add(new RootQuery.JoinHop(target, pairs, step.methods(), routine));
            left = target;
        }
        return hops;
    }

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
        var orders = OrderDispatchQuery.read(store);
        var facets = ConnectionFacetsQuery.read(store);
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var res = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var ft = GRAPHITRON_FIELD_TARGET;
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
                        .convertFrom(rs -> rs.map(r -> new RootQuery.JoinMethod(r.value1(), r.value2()))),
                    RoutineStepQuery.at(js.GRAPH_NAME, js.COORDINATE, js.TARGET_TYPE, js.POSITION))
                .from(js)
                .where(js.GRAPH_NAME.eq(kr.GRAPH_NAME), js.COORDINATE.eq(kr.COORDINATE),
                    js.TARGET_TYPE.eq(kr.PATH_TARGET_TYPE),
                    kr.START.eq("KEY_TABLE").or(js.POSITION.gt(kr.START_POSITION)))
                .orderBy(js.POSITION))
            .convertFrom(rs -> rs.map(r -> new Step(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(),
                r.value6())));
        // The type each row is read as: the field's target, unwrapped from a connection where it returns one.
        var item = ft.TARGET_TYPE_NAME;
        var session = field(exists(selectOne().from(ts)
            .where(ts.GRAPH_NAME.eq(o.GRAPH_NAME), ts.TYPE_NAME.eq(item))));
        // The condition method the shared table has, where the field filters it: the one table the
        // admission lets a loaded child's condition be stated on.
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var reach = GRAPHITRON_JOIN_PATH_REACH;
        var jp = GRAPHITRON_JOIN_PATH;
        var cs = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var out = new LinkedHashMap<String, Load>();
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, item, te.TABLE_SOURCE_NAME, te.TABLE_SCHEMA,
                te.TABLE_NAME, cc.DEFAULT_FIRST_VALUE, lc0.READ_SOURCE_NAME, lc0.READ_SCHEMA, lc0.READ_TABLE, correlation,
                m.MAX_PAGE_SIZE, session, cs.TAKES_CONTEXT, cs.TAKES_SESSION, cs.TAKES_PARENT_KEYS,
                org.jooq.impl.DSL.row(lc0.BOUND_SOURCE_NAME, lc0.BOUND_SCHEMA, lc0.BOUND_TABLE), steps, res.SHAPE,
                org.jooq.impl.DSL.row(kr.ARITY,
                    // A lift with several needs follows no one path, and is never one row per key; one no
                    // path follows binds the key's own table by its primary key, one row per key, unfiltered.
                    org.jooq.impl.DSL.when(kr.PATH_TARGET_TYPE.isNull(), org.jooq.impl.DSL.inline("SEVERAL"))
                        .when(jp.COORDINATE.isNull(), org.jooq.impl.DSL.inline("ONE"))
                        .else_(reach.REACH),
                    org.jooq.impl.DSL.coalesce(reach.FILTERED, org.jooq.impl.DSL.inline(false))))
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(res).on(res.GRAPH_NAME.eq(o.GRAPH_NAME), res.COORDINATE.eq(o.COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(te).on(te.GRAPH_NAME.eq(o.GRAPH_NAME), te.TYPE_NAME.eq(item))
            .join(kr).on(kr.GRAPH_NAME.eq(o.GRAPH_NAME), kr.COORDINATE.eq(o.COORDINATE))
            .leftJoin(lc0).on(lc0.GRAPH_NAME.eq(kr.GRAPH_NAME), lc0.COORDINATE.eq(kr.COORDINATE), lc0.KEY_POSITION.eq(0))
            .leftJoin(jp).on(jp.GRAPH_NAME.eq(kr.GRAPH_NAME), jp.COORDINATE.eq(kr.COORDINATE),
                jp.TARGET_TYPE.eq(kr.PATH_TARGET_TYPE))
            .leftJoin(reach).on(reach.GRAPH_NAME.eq(kr.GRAPH_NAME), reach.COORDINATE.eq(kr.COORDINATE),
                reach.TARGET_TYPE.eq(kr.PATH_TARGET_TYPE))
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
                var bound = row.value18();
                var anchor = bound.value3() == null ? null : RootQuery.tableRef(store, bound.value1(), bound.value2(), bound.value3());
                var order = orders.get(coordinate);
                var shape = switch (row.value20()) {
                    case "RECORD_LIST" -> Shape.LIST;
                    case "SINGLE_RECORD" -> Shape.SINGLE;
                    case "CONNECTION" -> Shape.CONNECTION;
                    default -> throw new IllegalStateException("Graphitron generator bug (child load): the store"
                        + " admits " + coordinate + ", producing " + row.value20() + ", where the admission holds"
                        + " back every child producing neither records nor a connection");
                };
                var keys = row.value21();
                boolean manyKeys = "MANY".equals(keys.value1());
                if (keys.value2() == null) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " along a path whose reach it does not state");
                }
                boolean slotted = "ONE".equals(keys.value2()) && !Boolean.TRUE.equals(keys.value3());
                // A connection is read in an order; a list is where it may reach several rows per key and
                // states one, else in its terminal table's key order; one row per key needs none.
                if (table == null || parent == null || anchor == null || row.value12().isEmpty()
                        || shape == Shape.CONNECTION && order == null
                        || shape == Shape.LIST && order == null && !table.hasPrimaryKey()) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " and states it no table, key column, default order or table its key binds;"
                        + " a connection or list with nothing to order by is LIST_ORDER_UNDETERMINED");
                }
                // The hops on from the table the key binds: after the one the lift starts at, else every one.
                var hops = hops(store, coordinate, anchor, row.value19());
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
                if (shape == Shape.CONNECTION && manyKeys) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + ", a connection handed several keys per parent, which CONNECTION_UNDER_HANDED_RESULT"
                        + " refuses");
                }
                // A list has no page: each parent reads every row its key reaches.
                Integer pageSize = shape != Shape.CONNECTION ? null : row.value8() != null ? row.value8()
                    : ConnectionDefaults.defaultPageSize(row.value13() == null ? OptionalInt.empty()
                        : OptionalInt.of(row.value13()));
                var connection = Optional.ofNullable(connections.get(coordinate));
                var page = new PageValues(coordinate, row.value2(), row.value3(), row.value4(), table,
                    order, pageSize, selection,
                    connection.map(ConnectionQuery.Row::outcome).orElse(null),
                    row.value15() == null ? null : new RootQuery.Signature(row.value15(), row.value16(),
                        row.value17()),
                    facets.getOrDefault(coordinate, List.of()));
                out.put(coordinate, new Load(shape, page, parent, anchor, row.value12(), hops, frame, connection,
                    manyKeys, slotted));
            });
        if (!out.keySet().equals(admitted)) {
            var missing = new java.util.TreeSet<>(admitted);
            missing.removeAll(out.keySet());
            throw new IllegalStateException("Graphitron generator bug (child load): the store admits " + missing
                + " and states no connection or list of a table type it is read off; the queries have drifted");
        }
        return new Loads(out, excluded);
    }
}

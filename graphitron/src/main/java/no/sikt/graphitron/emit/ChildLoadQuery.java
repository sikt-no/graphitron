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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY;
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
     * One column of the key a child's page is correlated by: the column of the parent's table the value
     * is read off, as its source key states it ({@code graphitron_occurrence_source_key_column}), and
     * the column of the table the page starts at that it equals, as its lift binds it
     * ({@code graphitron_occurrence_lift_column}).
     */
    public record Correlation(ColumnRef key, ColumnRef base) {
        public Correlation {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(base, "base");
        }
    }

    /**
     * What a loaded child produces, as {@code graphitron_occurrence_producer_result.shape} states it: a
     * list of every row each parent's keys reach, a list looked up by keys ({@link Load#keys}), one slot
     * per key in key order, the one row they reach, or a connection's page of them. The admission holds
     * every other shape back, so a load of any other is a drift the query refuses.
     */
    public enum Shape {
        LIST, KEYED_LIST, SINGLE, CONNECTION
    }

    /**
     * How a query of a load reaches the rows it reads, as one lift states it: the table it starts at,
     * which the keys bind, the key's columns in key order, and the hops on from that table to the one
     * whose rows it reads, none where it starts at it.
     */
    public record Path(TableRef anchor, List<Correlation> correlation, List<RootQuery.JoinHop> hops) {
        public Path {
            Objects.requireNonNull(anchor, "anchor");
            correlation = List.copyOf(correlation);
            hops = List.copyOf(hops);
        }

        /** The columns each key is read off, in key order. */
        public List<ColumnRef> key() {
            return correlation.stream().map(Correlation::key).toList();
        }
    }

    /**
     * What a load reads: one table's rows, the page's ({@link OneTable}), or participants' each on a
     * table of its own, a query each ({@link OnTables}).
     */
    public sealed interface Reads permits OneTable, OnTables {
        /** The columns each key is read off, in key order, one for every query of the load. */
        List<ColumnRef> key();
    }

    /** One table's rows, the page's table, reached along {@code path}. */
    public record OneTable(Path path) implements Reads {
        public OneTable {
            Objects.requireNonNull(path, "path");
        }

        @Override
        public List<ColumnRef> key() {
            return path.key();
        }
    }

    /**
     * Participants' rows, each on a table of its own, read by a query of its own in the participants'
     * rank order ({@code graphitron_occurrence_participant.participant_rank}): each a participant as a
     * root over several tables states it, with its table and that table's condition method, and the path
     * its lift reaches that table along. Every lift of an occurrence binds its one source key, so every
     * query reads its keys off the same columns. {@code dispatches} are the node-id arguments the
     * participants decode as more than one node type, each checked before the first statement as a root
     * over several tables checks it.
     */
    public record OnTables(List<Participant> participants, List<RootQuery.Dispatch> dispatches) implements Reads {
        public OnTables {
            participants = List.copyOf(participants);
            dispatches = List.copyOf(dispatches);
            if (participants.isEmpty()) {
                throw new IllegalArgumentException("A read over participants on tables of their own has a participant");
            }
            var key = participants.getFirst().path().key();
            if (participants.stream().anyMatch(p -> !p.path().key().equals(key))) {
                throw new IllegalArgumentException("The queries over participants on tables of their own read their"
                    + " keys off different columns, where every lift of an occurrence binds its one source key");
            }
        }

        @Override
        public List<ColumnRef> key() {
            return participants.getFirst().path().key();
        }
    }

    /** One participant of a read over tables of their own: its type, table and condition, and its path there. */
    public record Participant(RootQuery.Branch branch, Path path) {
        public Participant {
            Objects.requireNonNull(branch, "branch");
            Objects.requireNonNull(path, "path");
        }
    }

    /**
     * One child the store loads: what it produces, the page each parent reads, the table the parent's
     * keys are read off, what it reads ({@link Reads}), its frame and connection, whether its parent
     * hands it several keys ({@code manyKeys}: a list of records, or a member handing one) rather than
     * one, and whether each key reaches at most one row ({@code slotted}, as
     * {@code graphitron_occurrence_lift_slot} states it), so that a list over several keys answers one
     * slot per key, null where a key reaches no row or a record was null, and otherwise every row the
     * keys reach in their order. A list's page has no page size and surfaces no facets: each parent
     * reads every row its keys reach. A load over participants on tables of their own selects them as
     * {@link PageValues.OnTables} does, the same participants in the same order. A {@link Shape#KEYED_LIST}
     * is looked up by {@code keys} ({@link LookupKeyset#read}), read over one table off a parent handing
     * one key; any other load has none.
     */
    public record Load(Shape shape, PageValues page, TableRef parentTable, Reads reads,
                       Optional<FrameQuery.Row> frame, Optional<ConnectionQuery.Row> connection, boolean manyKeys,
                       boolean slotted, List<LookupKeyset.LookupArg> keys) {
        public Load {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(page, "page");
            Objects.requireNonNull(parentTable, "parentTable");
            Objects.requireNonNull(reads, "reads");
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(connection, "connection");
            keys = List.copyOf(keys);
            if ((shape == Shape.KEYED_LIST) != !keys.isEmpty()
                    || shape == Shape.KEYED_LIST && (manyKeys || !(reads instanceof OneTable))) {
                throw new IllegalArgumentException(page.coordinate() + ": a load is a keyed list exactly where it is"
                    + " looked up by keys, over one table off a parent handing one key");
            }
            boolean agree = switch (reads) {
                case OneTable ignored -> !(page.selection() instanceof PageValues.OnTables);
                case OnTables over -> page.selection() instanceof PageValues.OnTables selected
                    && selected.participants().stream().map(PageValues.Typed::typeName).toList()
                        .equals(over.participants().stream().map(p -> p.branch().typeName()).toList());
            };
            if (!agree) {
                throw new IllegalArgumentException(page.coordinate() + ": a load reads participants on tables of"
                    + " their own exactly where its page selects them, the same participants in the same order");
            }
        }

        public String coordinate() {
            return page.coordinate();
        }

        /**
         * The columns each key is read off, in key order: the correlation's, which are the source key's
         * where the parent hands the key and the written or returned rows' where the occurrence re-reads
         * what it wrote or was handed; one for every query of the load.
         */
        public List<ColumnRef> key() {
            return reads.key();
        }

        /**
         * Whether each parent reads a list, of every row its key reaches or of one slot per lookup key,
         * rather than a connection's page.
         */
        public boolean list() {
            return shape == Shape.LIST || shape == Shape.KEYED_LIST;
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
            return single() || shape == Shape.LIST && manyKeys && slotted;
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
        // Only the store's load reads a child over participants on tables of their own, so one it holds
        // back would answer nothing, and the store refuses each such read before generation: the key it
        // cannot read off the parent as NO_KEY_FROM_PARENT; a routine's or a service's rows of several
        // types as POLYMORPHIC_RETURN_UNSUPPORTED and SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED; a @pivot
        // returning a union or an interface as PIVOT_PROJECTION_NOT_OBJECT; and a routing by the parent
        // row's tenant has no first key of the field to fan out by, a key on the parent refused as
        // PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED and a read across scopes as
        // TENANT_READ_ACROSS_SCOPES.
        if (!excluded.isEmpty()) {
            var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
            var heldOverParticipants = new java.util.TreeSet<>(store.dsl().selectDistinct(x.COORDINATE).from(x)
                .where(x.GRAPH_NAME.eq(store.graphName()), x.RECOGNIZED_BY.eq("TABLE"), x.COORDINATE.in(excluded.keySet()))
                .fetch(x.COORDINATE));
            if (!heldOverParticipants.isEmpty()) {
                throw new IllegalStateException("Graphitron generator bug (child over participants): the store holds back "
                    + heldOverParticipants + ", reads over participants on tables of their own only its load reads, where it refuses every"
                    + " one it does not load: NO_KEY_FROM_PARENT, POLYMORPHIC_RETURN_UNSUPPORTED,"
                    + " SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED, PIVOT_PROJECTION_NOT_OBJECT and TENANT_READ_ACROSS_SCOPES");
            }
        }
        if (admitted.isEmpty()) {
            return new Loads(Map.of(), excluded);
        }
        var discriminated = DiscriminatedPageQuery.read(store);
        var frames = new LinkedHashMap<String, FrameQuery.Row>();
        FrameQuery.read(store, admitted).stream().filter(row -> admitted.contains(row.coordinate()))
            .forEach(row -> frames.put(row.coordinate(), row));
        var out = new LinkedHashMap<String, Load>();
        for (var load : query(store, admitted, false, true, frames, overParticipants, discriminated)) {
            // One load per admitted read, its lifts from the source key gathered into its queries.
            if (out.put(load.coordinate(), load) != null) {
                throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                    + load.coordinate() + " two loads; a read's lifts from its source key are one load");
            }
        }
        if (!out.keySet().equals(admitted)) {
            var missing = new java.util.TreeSet<>(admitted);
            missing.removeAll(out.keySet());
            throw new IllegalStateException("Graphitron generator bug (child load): the store admits " + missing
                + " and states no connection or list of a table type it is read off; the queries have drifted");
        }
        return new Loads(out, excluded);
    }

    /**
     * The re-reads of what the occurrences in {@code coordinates} wrote or were handed, as their lifts of
     * origin {@code TARGET} state them, one per occurrence and type its rows land as, by coordinate and
     * then landing type: each key read off the rows the write or call handed back by the lift's read
     * columns, bound at the table the lift starts at, and walked on by the hops after the one it starts
     * at. A re-read runs in no frame of its own: the occurrence's body hands it its keys, each written or
     * returned row one, and reads each answer back in the rows' order.
     */
    public static List<Load> lifts(StoreHandle store, java.util.Collection<String> coordinates) {
        return targets(store, coordinates, true);
    }

    /**
     * {@link #lifts}, of the lifts landing as a type other than their field's: one per participant on a
     * table of its own of the interface a call's records are handed back as, landing as that participant,
     * whose rows it selects as that participant's ({@link PageValues.Typed}).
     */
    public static List<Load> participantLifts(StoreHandle store, java.util.Collection<String> coordinates) {
        return targets(store, coordinates, false);
    }

    private static List<Load> targets(StoreHandle store, java.util.Collection<String> coordinates, boolean asField) {
        if (coordinates.isEmpty()) {
            return List.of();
        }
        return query(store, java.util.Set.copyOf(coordinates), true, asField, Map.of(), java.util.Set.of(),
            DiscriminatedPageQuery.read(store));
    }

    /**
     * The occurrences of {@code coordinates} whose field returns an interface bound to a table, each
     * with the participant its occurrence states told apart by that table, as the selection its re-read
     * reads rows as: the interface writes no {@code @discriminate}, so its one member on its table is
     * every row, the store refusing a second member there and a member on another table at the
     * interface's declaration.
     */
    private static Map<String, PageValues.Typed> soleMembers(StoreHandle store, java.util.Set<String> coordinates) {
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var it = GRAPHITRON_TABLETYPE;
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        var out = new LinkedHashMap<String, PageValues.Typed>();
        store.dsl()
            .select(o.COORDINATE, pt.PARTICIPANT_TYPE, field(exists(selectOne().from(ts)
                .where(ts.GRAPH_NAME.eq(pt.GRAPH_NAME), ts.TYPE_NAME.eq(pt.PARTICIPANT_TYPE)))))
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(it).on(it.GRAPH_NAME.eq(ft.GRAPH_NAME), it.TYPE_NAME.eq(ft.TARGET_TYPE_NAME),
                it.NAMED_TYPE_KIND.eq("INTERFACE"))
            .join(pt).on(pt.GRAPH_NAME.eq(o.GRAPH_NAME), pt.COORDINATE.eq(o.COORDINATE), pt.RECOGNIZED_BY.eq("TABLE"),
                pt.TABLE_SOURCE_NAME.eq(it.TABLE_SOURCE_NAME), pt.TABLE_SCHEMA.eq(it.TABLE_SCHEMA),
                pt.TABLE_NAME.eq(it.TABLE_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.in(coordinates))
            .forEach(row -> {
                var previous = out.put(row.value1(), new PageValues.Typed(row.value2(), Boolean.TRUE.equals(row.value3())));
                if (previous != null) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store states "
                        + row.value1() + " two participants on the table its interface binds, which it refuses as"
                        + " PARTICIPANTS_SHARE_A_TABLE");
                }
            });
        return out;
    }

    /**
     * The participants on tables of their own of the occurrence at {@code coordinate}, each by its table,
     * {@code schema.table}, in rank order.
     */
    private static Map<String, String> participantsByTable(StoreHandle store, String coordinate) {
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var out = new java.util.LinkedHashMap<String, String>();
        store.dsl().select(x.TABLE_SCHEMA, x.TABLE_NAME, x.PARTICIPANT_TYPE).from(x)
            .where(x.GRAPH_NAME.eq(store.graphName()), x.COORDINATE.eq(coordinate), x.RECOGNIZED_BY.eq("TABLE"))
            .orderBy(x.PARTICIPANT_RANK)
            .forEach(r -> out.put(r.value1() + "." + r.value2(), r.value3()));
        return out;
    }

    /** One participant's lift of a read over participants on tables of their own, before its load is gathered. */
    private record Part(Shape shape, String parentType, String fieldName, String returnType,
                        OrderDispatchQuery.Dispatch order, Integer pageSize, TableRef parent, Participant participant,
                        PageValues.Typed typed, Optional<FrameQuery.Row> frame,
                        Optional<ConnectionQuery.Row> connection, boolean manyKeys, boolean slotted) {}

    /**
     * The loads of {@code coordinates}, the lifts of origin {@code TARGET} where {@code target}, those
     * landing as their field's type where {@code asField} and the others otherwise, and of origin
     * {@code SOURCE} where not {@code target}, each source load in its frame out of {@code frames}.
     */
    private static List<Load> query(StoreHandle store, java.util.Set<String> coordinates, boolean target,
                                    boolean asField, Map<String, FrameQuery.Row> frames,
                                    java.util.Set<String> overParticipants,
                                    Map<String, RootQuery.Discriminated> discriminated) {
        var connections = ConnectionQuery.read(store);
        var lookups = target ? Map.<String, List<LookupKeyset.LookupArg>>of() : LookupKeyset.read(store);
        var orders = OrderDispatchQuery.read(store);
        var facets = ConnectionFacetsQuery.read(store);
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var res = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var ft = GRAPHITRON_FIELD_TARGET;
        var te = GRAPHITRON_TABLETYPE;
        var cc = GRAPHITRON_CONNECTION_CARRIER;
        var kr = GRAPHITRON_OCCURRENCE_LIFT;
        var sk = GRAPHITRON_OCCURRENCE_SOURCE_KEY;
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        var m = STORE_GRAPH_MAX_ALLOWED_PAGE_SIZE;
        var lb = GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
        var lb0 = GRAPHITRON_OCCURRENCE_LIFT_COLUMN.as("child_load_first_bound_column");
        var fc = SQL_COLUMN.as("child_load_key_column");
        var tc = SQL_COLUMN.as("child_load_base_column");
        // The key's columns, read off the parent and bound where the page starts as the lift states them,
        // in key order.
        var correlation = multiset(select(fc.COLUMN_NAME, fc.JOOQ_NAME, fc.BINDING_TYPE, fc.DATABASE_TYPE,
                    tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE, tc.DATABASE_TYPE)
                .from(lb)
                .join(fc).on(fc.SOURCE_NAME.eq(lb.READ_SOURCE_NAME), fc.TABLE_SCHEMA.eq(lb.READ_SCHEMA),
                    fc.TABLE_NAME.eq(lb.READ_TABLE), fc.COLUMN_NAME.eq(lb.READ_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(lb.BOUND_SOURCE_NAME), tc.TABLE_SCHEMA.eq(lb.BOUND_SCHEMA),
                    tc.TABLE_NAME.eq(lb.BOUND_TABLE), tc.COLUMN_NAME.eq(lb.BOUND_COLUMN))
                .where(lb.GRAPH_NAME.eq(kr.GRAPH_NAME), lb.COORDINATE.eq(kr.COORDINATE), lb.LANDING_TYPE.eq(kr.LANDING_TYPE))
                .orderBy(lb.KEY_POSITION))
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
        var item = target ? kr.LANDING_TYPE : ft.TARGET_TYPE_NAME;
        // Whether the type the lift's rows land as, whose projection selects them, reads the session.
        var session = field(exists(selectOne().from(ts)
            .where(ts.GRAPH_NAME.eq(o.GRAPH_NAME), ts.TYPE_NAME.eq(kr.LANDING_TYPE))));
        // The participant a lift from the source key lands as, where the occurrence's participants are
        // told apart by their tables: each lift is then one query of the load, its participant's.
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        // The condition method the shared table has, where the field filters it: the one table the
        // admission lets a loaded child's condition be stated on.
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        // Whether the lift answers each key in a slot of its own, as the store decides it.
        var slot = GRAPHITRON_OCCURRENCE_LIFT_SLOT;
        var cs = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var soleMembers = target && asField ? soleMembers(store, coordinates) : Map.<String, PageValues.Typed>of();
        var out = new ArrayList<Load>();
        var overTables = new LinkedHashMap<String, List<Part>>();
        store.dsl()
            .select(o.COORDINATE, f.TYPE_NAME, f.FIELD_NAME, item, te.TABLE_SOURCE_NAME, te.TABLE_SCHEMA,
                te.TABLE_NAME, cc.DEFAULT_FIRST_VALUE, lb0.READ_SOURCE_NAME, lb0.READ_SCHEMA, lb0.READ_TABLE, correlation,
                m.MAX_PAGE_SIZE, session, cs.TAKES_CONTEXT, cs.TAKES_SESSION, cs.TAKES_PARENT_KEYS,
                org.jooq.impl.DSL.row(lb0.BOUND_SOURCE_NAME, lb0.BOUND_SCHEMA, lb0.BOUND_TABLE, pt.PARTICIPANT_TYPE),
                    steps, res.SHAPE,
                sk.ARITY, field(exists(selectOne().from(slot)
                    .where(slot.GRAPH_NAME.eq(kr.GRAPH_NAME), slot.COORDINATE.eq(kr.COORDINATE),
                        slot.LANDING_TYPE.eq(kr.LANDING_TYPE)))))
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(res).on(res.GRAPH_NAME.eq(o.GRAPH_NAME), res.COORDINATE.eq(o.COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(kr).on(kr.GRAPH_NAME.eq(o.GRAPH_NAME), kr.COORDINATE.eq(o.COORDINATE),
                kr.ORIGIN.eq(target ? "TARGET" : "SOURCE"))
            // The table the lift's rows are read off: its landing type's.
            .join(te).on(te.GRAPH_NAME.eq(o.GRAPH_NAME), te.TYPE_NAME.eq(kr.LANDING_TYPE))
            .leftJoin(pt).on(pt.GRAPH_NAME.eq(kr.GRAPH_NAME), pt.COORDINATE.eq(kr.COORDINATE),
                pt.PARTICIPANT_TYPE.eq(kr.LANDING_TYPE), pt.RECOGNIZED_BY.eq("TABLE"),
                org.jooq.impl.DSL.inline(target).isFalse())
            // The source key a lift of origin SOURCE starts from.
            .leftJoin(sk).on(sk.GRAPH_NAME.eq(kr.GRAPH_NAME), sk.COORDINATE.eq(kr.SOURCE_KEY_COORDINATE))
            .leftJoin(lb0).on(lb0.GRAPH_NAME.eq(kr.GRAPH_NAME), lb0.COORDINATE.eq(kr.COORDINATE),
                lb0.LANDING_TYPE.eq(kr.LANDING_TYPE), lb0.KEY_POSITION.eq(0))
            .leftJoin(cc).on(cc.GRAPH_NAME.eq(f.GRAPH_NAME), cc.COORDINATE.eq(f.COORDINATE))
            .leftJoin(m).on(m.GRAPH_NAME.eq(o.GRAPH_NAME))
            .leftJoin(bt).on(bt.GRAPH_NAME.eq(o.GRAPH_NAME), bt.COORDINATE.eq(o.COORDINATE),
                bt.TABLE_SOURCE_NAME.eq(te.TABLE_SOURCE_NAME), bt.TABLE_SCHEMA.eq(te.TABLE_SCHEMA),
                bt.TABLE_NAME.eq(te.TABLE_NAME))
            .leftJoin(cs).on(cs.GRAPH_NAME.eq(bt.GRAPH_NAME), cs.COORDINATE.eq(bt.COORDINATE), cs.BOUND.eq(bt.BOUND))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.in(coordinates),
                !target ? org.jooq.impl.DSL.noCondition() : asField ? kr.LANDING_TYPE.eq(ft.TARGET_TYPE_NAME)
                    : kr.LANDING_TYPE.ne(ft.TARGET_TYPE_NAME))
            .orderBy(o.COORDINATE, pt.PARTICIPANT_RANK, kr.LANDING_TYPE)
            .forEach(row -> {
                String coordinate = row.value1();
                var table = RootQuery.tableRef(store, row.value5(), row.value6(), row.value7());
                var parent = row.value9() == null ? null : RootQuery.tableRef(store, row.value9(), row.value10(), row.value11());
                var bound = row.value18();
                String participant = bound.value4();
                var anchor = bound.value3() == null ? null : RootQuery.tableRef(store, bound.value1(), bound.value2(), bound.value3());
                // A re-read keeps the order of the records it is handed, the rows one record reaches in its
                // table's key order; a field's own order is for the rows it reads.
                var order = target ? null : orders.get(coordinate);
                // A list looked up by keys answers one slot per key, its order theirs.
                var keys = lookups.getOrDefault(coordinate, List.of());
                var shape = switch (row.value20()) {
                    case "RECORD_LIST" -> keys.isEmpty() ? Shape.LIST : Shape.KEYED_LIST;
                    case "SINGLE_RECORD" -> Shape.SINGLE;
                    case "CONNECTION" -> Shape.CONNECTION;
                    default -> throw new IllegalStateException("Graphitron generator bug (child load): the store"
                        + " admits " + coordinate + ", producing " + row.value20() + ", where the admission holds"
                        + " back every child producing neither records nor a connection");
                };
                if (!keys.isEmpty() && (shape != Shape.KEYED_LIST || participant != null)) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + ", looked up by keys, as " + row.value20() + (participant != null
                            ? " over participants on tables of their own" : "")
                        + ", where a child looked up by keys is loaded as a list of one table's rows");
                }
                // A re-read is handed a key per row its occurrence wrote or was handed; a child, as many as
                // its source key states.
                boolean manyKeys = target ? shape == Shape.LIST : "MANY".equals(row.value21());
                boolean slotted = Boolean.TRUE.equals(row.value22());
                // A connection is read in an order, over participants on tables of their own Graphitron 9.4's,
                // by the participant's name and then its row's key; a list is where it may reach several rows
                // per key and states one, else in its terminal table's key order; one row per key needs none.
                if (table == null || parent == null || anchor == null || row.value12().isEmpty()
                        || shape == Shape.CONNECTION && order == null && participant == null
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
                boolean takesSession = Boolean.TRUE.equals(row.value14());
                var condition = row.value15() == null ? null : new RootQuery.Signature(row.value15(), row.value16(),
                    row.value17());
                var frame = Optional.ofNullable(frames.get(coordinate));
                if (!target && frame.isEmpty()) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                        + coordinate + " and states no frame for it; the queries have drifted");
                }
                var connection = Optional.ofNullable(connections.get(coordinate));
                // A list has no page: each parent reads every row its key reaches.
                Integer pageSize = shape != Shape.CONNECTION ? null : row.value8() != null ? row.value8()
                    : ConnectionDefaults.defaultPageSize(row.value13() == null ? OptionalInt.empty()
                        : OptionalInt.of(row.value13()));
                if (participant != null) {
                    // One participant's query of a load over participants on tables of their own,
                    // gathered with the others by coordinate below.
                    var typed = new PageValues.Typed(participant, takesSession);
                    var over = new Participant(new RootQuery.Branch(participant, table, condition),
                        new Path(anchor, row.value12(), hops));
                    overTables.computeIfAbsent(coordinate, k -> new ArrayList<>()).add(new Part(shape, row.value2(),
                        row.value3(), row.value4(), order, pageSize, parent, over, typed, frame, connection, manyKeys, slotted));
                    return;
                }
                // Participants where the admission reads the occurrence's as told apart by a discriminator.
                var told = discriminated.get(coordinate);
                if (!target && overParticipants.contains(coordinate) != (told != null)) {
                    throw new IllegalStateException("Graphitron generator bug (child load): the admission and the"
                        + " discriminated page disagree on whether " + coordinate + " reads participants");
                }
                // A re-read landing as a participant rather than its field's type is that participant's,
                // its rows carrying their type's name.
                // A re-read landing as an interface bound to its table with no discriminator selects its
                // rows as the one participant the table holds, the only member such an interface has.
                PageValues.Selection selection = target && !asField ? new PageValues.Typed(row.value4(), takesSession)
                    : told != null ? new PageValues.Participants(told)
                    : soleMembers.containsKey(coordinate) ? soleMembers.get(coordinate)
                    : new PageValues.Projected(row.value4(), takesSession);
                var page = new PageValues(coordinate, row.value2(), row.value3(), row.value4(), table,
                    order, pageSize, selection,
                    connection.map(ConnectionQuery.Row::outcome).orElse(null), condition,
                    facets.getOrDefault(coordinate, List.of()));
                out.add(new Load(shape, page, parent, new OneTable(new Path(anchor, row.value12(), hops)), frame,
                    connection, manyKeys, slotted, keys));
            });
        // Each read over participants on tables of their own as one load, a query per participant in
        // rank order.
        overTables.forEach((coordinate, parts) -> {
            var first = parts.getFirst();
            if (parts.stream().anyMatch(p -> p.shape() != first.shape() || p.manyKeys() != first.manyKeys())) {
                throw new IllegalStateException("Graphitron generator bug (child load): the store admits "
                    + coordinate + " over participants on tables of their own and states it lifts disagreeing"
                    + " on its shape or keys");
            }
            // A key answers one slot only where every participant's lift reaches at most one row by it.
            boolean slotted = parts.stream().allMatch(Part::slotted);
            out.add(new Load(first.shape(), new PageValues(coordinate, first.parentType(), first.fieldName(),
                    first.returnType(), null, first.order(), first.pageSize(),
                    new PageValues.OnTables(parts.stream().map(Part::typed).toList()),
                    first.connection().map(ConnectionQuery.Row::outcome).orElse(null), null,
                    facets.getOrDefault(coordinate, List.of())),
                first.parent(), new OnTables(parts.stream().map(Part::participant).toList(),
                    RootQuery.dispatches(store, coordinate, participantsByTable(store, coordinate))), first.frame(),
                first.connection(), first.manyKeys(), slotted, List.of()));
        });
        return List.copyOf(out);
    }
}

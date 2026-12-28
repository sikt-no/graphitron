package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.render.CatalogRefs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FETCHER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_MUTATION_WRITER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_ROOT_OPERATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_VOUCHER_VOUCHED_FOR;
import static no.sikt.graphitron.model.Tables.GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_TENANT_COLUMN;

/**
 * A {@code @service} fetcher emitted from the store, composed of the parts' emitters: the frame
 * graphql-java calls, the body that fills the parameters and calls the method, and the lift onto
 * the target's rows where the call hands back records of its table. The frame takes the field's own
 * name, the method the wiring registers, and the rest sit beside it in the type's fetchers class.
 *
 * <p>Every field the store states a service producer occurrence of is {@link #owns owned} here and
 * emitted here, whatever the classified model made of it: the store states every part of it, at a
 * root or under an object, and refuses the graph where it cannot. A field read at several occurrences,
 * under a type with no table reached from several places, has a fetcher per occurrence and one
 * choosing among them by the execution path ({@link OccurrenceDispatch}). An
 * owned field whose parts do not hold is a generator bug, and {@link #emit} throws naming what
 * failed rather than leave the field to the classified model's emitters. A discriminated
 * interface's rows are re-read through the child load's participants ({@link PageValues.Participants}),
 * told apart by its column. A field whose call uses no jOOQ context takes none, so it opens no connection.
 */
public final class ServiceEmission {

    /** The verdict of a service whose parts all hold, which {@link #emit} emits. */
    public static final String EMITTED = "EMITTED";

    /**
     * The generated classes a store-emitted fetcher calls into, and where the type's fetchers class
     * and a target type's projection unit are.
     */
    public record Runtime(FrameEmitter.Runtime frame, FillEmitter.Runtime fill, ValidationEmitter.Runtime validation,
                          ClassName fetchersClass, ClassName selectionOccurrences,
                          Function<String, ClassName> projectionClass, FrameConnections.Routing routing,
                          RootReadEmitter.Names names) {

        public Runtime {
            Objects.requireNonNull(routing, "routing");
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(validation, "validation");
            Objects.requireNonNull(fill, "fill");
            Objects.requireNonNull(fetchersClass, "fetchersClass");
            Objects.requireNonNull(selectionOccurrences, "selectionOccurrences");
            Objects.requireNonNull(projectionClass, "projectionClass");
            Objects.requireNonNull(names, "names");
        }
    }

    /**
     * What a field's fetcher is made of: the methods for its fetchers class, the frame first, and the
     * constants its validation pass names.
     */
    public record Emitted(List<MethodSpec> methods, List<FieldSpec> constants, boolean dispatches) {
        public Emitted {
            methods = List.copyOf(methods);
            constants = List.copyOf(constants);
        }

        /** A field's fetcher read at one occurrence, so dispatching on none. */
        public Emitted(List<MethodSpec> methods, List<FieldSpec> constants) {
            this(methods, constants, false);
        }
    }


    /** Whether a store was read: {@link #none()} has none, and leaves every field to the classified model. */
    private final boolean stored;
    /** The fields the store states a service producer occurrence of, by their declared coordinate. */
    private final Set<String> owned;
    /** The fields the store states a fetcher for, by their declared coordinate. */
    private final Set<String> fetched;
    /**
     * The fields of a query root {@code @routine} read and of the payload it returns, by their declared
     * coordinate: the store renders them whole, by other emitters than this one; see {@link #rendersRoutineRead}.
     */
    private final Set<String> routineReads;
    /** The query root routine reads returning a payload, which {@link RoutinePayloadEmitter} renders. */
    private final RoutinePayloadQuery.Rows routinePayloads;
    /** The mutation root inserts, which {@link InsertEmitter} renders. */
    private final InsertQuery.Rows inserts;
    /**
     * The fields of an insert, an update or a delete and of the payloads the store renders for them, by declared coordinate:
     * the store renders them whole, by other emitters than this one; see {@link #rendersWrite}.
     */
    private final Set<String> insertFields;
    /** The mutation root deletes, which {@link DeleteEmitter} renders. */
    private final DeleteQuery.Rows deletes;
    /** The mutation root updates, which {@link UpdateEmitter} renders. */
    private final UpdateQuery.Rows updates;
    /**
     * The id and errors fields of the objects a producer hands its records to, which
     * {@link HandedChildEmitter} renders; their data fields are child loads.
     */
    private final HandedChildQuery.Rows handedChildren;
    /** The coordinates whose walk errors are the store's to judge; see {@link #walkSilenced()}. */
    private final Set<String> silenced;
    private final Map<String, FrameQuery.Row> frames;
    private final Map<String, CallQuery.Row> calls;
    private final Map<String, FillQuery.Row> fills;
    private final Map<String, Map<Integer, BuildQuery.Result>> builds;
    private final Map<String, LiftQuery.Row> lifts;
    /** The services' re-reads of the records their calls hand back, as their field's type, by coordinate. */
    private final Map<String, ChildLoadQuery.Load> rereads;
    /**
     * The root services' re-reads of the records their calls hand back as each participant on a table
     * of its own of the interface they answer, by coordinate, in participant order.
     */
    private final Map<String, List<ChildLoadQuery.Load>> polymorphic;
    /** The services whose outcome claims validation, by coordinate. */
    private final Set<String> validating;
    /** The services that own their transactions ({@code transactionControl: SERVICE}), by coordinate. */
    private final Set<String> serviceControlled;
    /**
     * The services on the mutation root that run in graphitron's transaction, by coordinate: each call is
     * the field's write, committed as soon as it returns.
     */
    private final Set<String> writing;
    /** The lifting occurrences whose rows a column of one shared table tells apart, by coordinate. */
    private final Map<String, DiscriminatedQuery.Row> discriminated;
    /** The services whose rows a column of one shared table tells apart, lifting or not. */
    private final Set<String> toldApart;
    /** Each producer's connection in a graph whose connection key has a part, by coordinate. */
    private final Map<String, ConnectionQuery.Row> connections;
    /** The tenant column's Java type, in a database-per-tenant graph whose tables agree on one. */
    private final Optional<String> tenantType;
    /** The services the store states no connection for by design; see {@link #unkeyed(StoreHandle)}. */
    private final Set<String> unkeyed;
    /** The types whose projection reads the session, which a lift hands the statement's connection. */
    private final Set<String> sessionProjections;

    private ServiceEmission(boolean stored, Set<String> owned, Set<String> fetched,
                            Set<String> routineReads, RoutinePayloadQuery.Rows routinePayloads,
                            InsertQuery.Rows inserts, Set<String> insertFields, DeleteQuery.Rows deletes,
                            UpdateQuery.Rows updates, HandedChildQuery.Rows handedChildren, Set<String> silenced,
                            Map<String, FrameQuery.Row> frames, Map<String, CallQuery.Row> calls,
                            Map<String, FillQuery.Row> fills, Map<String, Map<Integer, BuildQuery.Result>> builds,
                            Map<String, LiftQuery.Row> lifts, Map<String, ChildLoadQuery.Load> rereads,
                            Map<String, List<ChildLoadQuery.Load>> polymorphic,
                            Set<String> validating, Set<String> serviceControlled, Set<String> writing,
                            Map<String, DiscriminatedQuery.Row> discriminated,
                            Set<String> toldApart,
                            Map<String, ConnectionQuery.Row> connections, Optional<String> tenantType,
                            Set<String> unkeyed, Set<String> sessionProjections) {
        this.stored = stored;
        this.owned = owned;
        this.fetched = fetched;
        this.routineReads = routineReads;
        this.routinePayloads = routinePayloads;
        this.inserts = inserts;
        this.insertFields = insertFields;
        this.deletes = deletes;
        this.updates = updates;
        this.handedChildren = handedChildren;
        this.silenced = silenced;
        this.frames = frames;
        this.calls = calls;
        this.fills = fills;
        this.builds = builds;
        this.lifts = lifts;
        this.rereads = rereads;
        this.polymorphic = polymorphic;
        this.validating = validating;
        this.serviceControlled = serviceControlled;
        this.writing = writing;
        this.discriminated = discriminated;
        this.toldApart = toldApart;
        this.connections = connections;
        this.tenantType = tenantType;
        this.unkeyed = unkeyed;
        this.sessionProjections = sessionProjections;
    }

    /**
     * Owns nothing: every service keeps its classified fetcher, for a caller with no store, which only
     * the classified model's own tests are.
     */
    public static ServiceEmission none() {
        return new ServiceEmission(false, Set.of(), Set.of(), Set.of(), RoutinePayloadQuery.Rows.empty(),
            InsertQuery.Rows.empty(), Set.of(), DeleteQuery.Rows.empty(), UpdateQuery.Rows.empty(),
            HandedChildQuery.Rows.empty(), Set.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
            Set.of(), Set.of(),
            Set.of(), Map.of(),
            Set.of(), Map.of(), Optional.empty(), Set.of(), Set.of());
    }

    /** Reads every part's rows for the graph once. */
    public static ServiceEmission read(StoreHandle store) {
        var builds = new HashMap<String, Map<Integer, BuildQuery.Result>>();
        BuildQuery.read(store).forEach((root, result) ->
            builds.computeIfAbsent(root.callCoordinate(), k -> new HashMap<>()).put(root.position(), result));
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var services = Set.copyOf(store.dsl().select(p.COORDINATE).from(p)
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("SERVICE")).fetch(p.COORDINATE));
        var graphFrames = FrameQuery.read(store);
        var graphLifts = LiftQuery.read(store);
        var graphConnections = ConnectionQuery.read(store);
        var graphSessionProjections = ProjectionSessionQuery.read(store);
        // The services' lifts: a routine write's is rendered beside its own body.
        var lifts = byCoordinate(graphLifts.stream().filter(l -> services.contains(l.coordinate())).toList(),
            LiftQuery.Row::coordinate);
        var targets = new HashMap<String, String>();
        lifts.forEach((coordinate, row) -> targets.put(coordinate, row.targetType()));
        var owned = owned(store);
        var routineReads = routineReads(store);
        var payloads = RoutinePayloadQuery.read(store);
        var routinePayloads = payloads.rows().isEmpty() ? payloads
            : payloads.framed(graphFrames, graphConnections, NodeIdDecodeQuery.read(store),
                graphSessionProjections, ConnectionQuery.tenantType(store));
        var inserts = InsertQuery.framed(store);
        var deletes = DeleteQuery.framed(store);
        var updates = UpdateQuery.framed(store);
        var handedChildren = HandedChildQuery.read(store);
        var insertFields = insertFields(inserts, deletes, updates, handedChildren);
        var callers = new HashSet<String>(services);
        callers.addAll(rootRoutines(store));
        callers.addAll(inserts.fields());
        callers.addAll(deletes.fields());
        callers.addAll(updates.fields());
        var silencedFields = new HashSet<String>(owned);
        silencedFields.addAll(routineReads);
        silencedFields.addAll(insertFields);
        return new ServiceEmission(
            true,
            owned,
            fetched(store),
            routineReads,
            routinePayloads,
            inserts,
            insertFields,
            deletes,
            updates,
            handedChildren,
            walkSilenced(store, callers, silencedFields),
            // The services' frames: a routine write's is framed by its own emitter.
            byCoordinate(graphFrames.stream().filter(f -> services.contains(f.coordinate())).toList(),
                FrameQuery.Row::coordinate),
            byCoordinate(CallQuery.read(store), CallQuery.Row::coordinate),
            byCoordinate(FillQuery.read(store), FillQuery.Row::coordinate),
            builds,
            lifts,
            byCoordinate(ChildLoadQuery.lifts(store, lifts.keySet()), ChildLoadQuery.Load::coordinate),
            participantLifts(store, graphFrames, services),
            validating(store),
            serviceControlled(store),
            writing(store),
            DiscriminatedQuery.read(store, targets),
            toldApart(store),
            graphConnections,
            ConnectionQuery.tenantType(store),
            unkeyed(store),
            graphSessionProjections);
    }

    /**
     * The service occurrences the store states no connection for by design, which run on the request's
     * own: every one in a graph whose connection key has no part, and the roots of a graph that
     * accepts vouchers, a vouched key only ever being handed down. None in a graph with a tenant
     * column, where a service the store states no connection for is one it refuses.
     */
    private static Set<String> unkeyed(StoreHandle store) {
        var tc = STORE_GRAPH_TENANT_COLUMN;
        if (store.dsl().fetchExists(tc, tc.GRAPH_NAME.eq(store.graphName()))) {
            return Set.of();
        }
        var av = GRAPHITRON_VOUCHER_VOUCHED_FOR;
        var a = GRAPHQL_AST_DIRECTIVE_APPLICATION_ENTRY;
        boolean accepting = store.dsl().fetchExists(org.jooq.impl.DSL.selectOne().from(av)
            .join(a).on(a.GRAPH_NAME.eq(av.GRAPH_NAME), a.SOURCE_NAME.eq(av.SOURCE_NAME),
                a.SOURCE_LINE.eq(av.SOURCE_LINE), a.SOURCE_COLUMN.eq(av.SOURCE_COLUMN), a.NAME.eq("accept"))
            .where(av.GRAPH_NAME.eq(store.graphName())));
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        return Set.copyOf(store.dsl().select(p.COORDINATE).from(p)
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("SERVICE"),
                accepting ? p.START.eq("ROOT") : org.jooq.impl.DSL.noCondition())
            .fetch(p.COORDINATE));
    }

    /** The fields the store states a service producer occurrence of, by their declared coordinate. */
    private static Set<String> owned(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        return Set.copyOf(store.dsl().selectDistinct(o.ELEMENT_COORDINATE)
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("SERVICE"))
            .fetch(o.ELEMENT_COORDINATE));
    }

    /**
     * The service occurrences on the mutation root whose service runs in graphitron's transaction, by
     * coordinate, as {@code graphitron_occurrence_mutation_writer} states them: the call is the field's
     * write, which commits as soon as it returns, before what the field reads.
     */
    private static Set<String> writing(StoreHandle store) {
        var w = GRAPHITRON_OCCURRENCE_MUTATION_WRITER;
        return Set.copyOf(store.dsl().select(w.COORDINATE)
            .from(w)
            .where(w.GRAPH_NAME.eq(store.graphName()), w.KIND.eq("SERVICE"), w.TRANSACTION_OWNER.eq("GRAPHITRON"))
            .fetch(w.COORDINATE));
    }

    /** The query root occurrences whose producer calls a routine, by coordinate. */
    private static Set<String> rootRoutines(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ro = GRAPHQL_ROOT_OPERATION;
        return Set.copyOf(store.dsl().selectDistinct(p.COORDINATE)
            .from(p)
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ro).on(ro.GRAPH_NAME.eq(f.GRAPH_NAME), ro.TYPE_NAME.eq(f.TYPE_NAME), ro.OPERATION.eq("QUERY"))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("ROUTINE"), p.START.eq("ROOT"))
            .fetch(p.COORDINATE));
    }

    /**
     * The fields the store renders a query root {@code @routine} read through, by declared coordinate:
     * each read's own field, and every field directly under a read whose result is an object, the
     * payload the read hands its keys in. Neither is the classified model's to emit or judge.
     */
    private static Set<String> routineReads(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var res = GRAPHITRON_OCCURRENCE_PRODUCER_RESULT;
        var child = GRAPHITRON_OCCURRENCE.as("payload_field");
        var roots = rootRoutines(store);
        var out = new HashSet<String>(store.dsl().selectDistinct(o.ELEMENT_COORDINATE)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.COORDINATE.in(roots))
            .fetch(o.ELEMENT_COORDINATE));
        out.addAll(store.dsl().selectDistinct(child.ELEMENT_COORDINATE)
            .from(res)
            .join(child).on(child.GRAPH_NAME.eq(res.GRAPH_NAME), child.PARENT_COORDINATE.eq(res.COORDINATE),
                child.KIND.eq("FIELD"))
            .where(res.GRAPH_NAME.eq(store.graphName()), res.SHAPE.eq("OBJECT"), res.COORDINATE.in(roots))
            .fetch(child.ELEMENT_COORDINATE));
        return Set.copyOf(out);
    }

    /**
     * The fields the store renders an insert, an update or a delete through, by declared coordinate:
     * each write's own field, and every field of an object a root write or routine hands its records
     * to, whose fetchers read the records it was handed.
     */
    private static Set<String> insertFields(InsertQuery.Rows inserts, DeleteQuery.Rows deletes,
                                            UpdateQuery.Rows updates, HandedChildQuery.Rows handedChildren) {
        var out = new HashSet<String>();
        out.addAll(inserts.fields());
        out.addAll(deletes.fields());
        out.addAll(updates.fields());
        handedChildren.fields().forEach((type, fields) -> fields.forEach(field -> out.add(type + "." + field)));
        return Set.copyOf(out);
    }

    /** The fields the store states a fetcher for, by their declared coordinate. */
    private static Set<String> fetched(StoreHandle store) {
        var fe = GRAPHITRON_FETCHER;
        var coordinate = fe.TYPE_NAME.concat(".").concat(fe.FIELD_NAME);
        return Set.copyOf(store.dsl().select(coordinate).from(fe)
            .where(fe.GRAPH_NAME.eq(store.graphName()))
            .fetch(coordinate));
    }

    /**
     * The coordinates the classified model's errors are not asked at, the store judging them: each
     * owned field and each field a query root routine read renders through, their arguments, and the
     * input fields and input types reached through a service's or such a read's arguments and through
     * nothing else. An input field or input type also reached through another
     * field's arguments keeps the classified model's errors, which that field still answers to.
     */
    private static Set<String> walkSilenced(StoreHandle store, Set<String> services, Set<String> owned) {
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var underService = new HashSet<String>();
        var underOther = new HashSet<String>();
        store.dsl().select(o.FIELD_COORDINATE, o.KIND, o.ELEMENT_COORDINATE, f.TYPE_NAME)
            .from(o)
            .leftJoin(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE),
                o.KIND.eq("INPUT_FIELD"))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.in("FIELD_ARGUMENT", "INPUT_FIELD"))
            .forEach(r -> {
                var into = services.contains(r.value1()) ? underService : underOther;
                into.add(r.value3());
                if (r.value4() != null) {
                    into.add(r.value4());
                }
            });
        underService.removeAll(underOther);
        underService.addAll(owned);
        return Collections.unmodifiableSet(underService);
    }

    private static <R> Map<String, R> byCoordinate(List<R> rows, Function<R, String> coordinate) {
        var out = new LinkedHashMap<String, R>();
        rows.forEach(r -> out.put(coordinate.apply(r), r));
        return out;
    }

    /**
     * The root services' re-reads of their records as each participant of the interface they answer
     * that sits on a table of its own, by coordinate: one load per participant, landing as it
     * ({@link ChildLoadQuery#participantLifts}). The store refuses such a service under an object
     * ({@code SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED}), so only a root's are read.
     */
    private static Map<String, List<ChildLoadQuery.Load>> participantLifts(StoreHandle store,
                                                                          List<FrameQuery.Row> frames,
                                                                          Set<String> services) {
        var roots = frames.stream().filter(f -> f.root() && services.contains(f.coordinate()))
            .map(FrameQuery.Row::coordinate).toList();
        var out = new LinkedHashMap<String, List<ChildLoadQuery.Load>>();
        ChildLoadQuery.participantLifts(store, roots)
            .forEach(load -> out.computeIfAbsent(load.coordinate(), k -> new ArrayList<>()).add(load));
        return out;
    }

    /** The services a discriminator tells some participant of apart. */
    private static Set<String> toldApart(StoreHandle store) {
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var pt = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        return Set.copyOf(store.dsl().selectDistinct(p.COORDINATE)
            .from(p)
            .join(pt).on(pt.GRAPH_NAME.eq(p.GRAPH_NAME), pt.COORDINATE.eq(p.COORDINATE),
                pt.RECOGNIZED_BY.eq("DISCRIMINATOR"))
            .where(p.GRAPH_NAME.eq(store.graphName()), p.KIND.eq("SERVICE"))
            .fetch(p.COORDINATE));
    }

    /**
     * The services that own their transactions, as
     * {@code graphitron_occurrence_producer_service.owns_transactions} states them: the {@code @service}
     * a call came from says {@code transactionControl: SERVICE}. The store refuses one outside a
     * mutation field, so each is a top-level mutation field's.
     */
    private static Set<String> serviceControlled(StoreHandle store) {
        var v = GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
        return Set.copyOf(store.dsl().select(v.COORDINATE)
            .from(v)
            .where(v.GRAPH_NAME.eq(store.graphName()), v.OWNS_TRANSACTIONS.isTrue())
            .fetch(v.COORDINATE));
    }

    /**
     * The services whose outcome claims validation, as {@code graphitron_occurrence_producer_service.validates}
     * states them: a member of the errors field's union is an {@code @error} with a {@code VALIDATION}
     * handler. Such a service validates the arguments its
     * call builds before the call, a class whole and a jOOQ record one written column at a time; one
     * that builds none has no pass to run, and its outcome is the frame's like any other.
     */
    private static Set<String> validating(StoreHandle store) {
        var v = GRAPHITRON_OCCURRENCE_PRODUCER_SERVICE;
        return Set.copyOf(store.dsl().select(v.COORDINATE)
            .from(v)
            .where(v.GRAPH_NAME.eq(store.graphName()), v.VALIDATES.isTrue())
            .fetch(v.COORDINATE));
    }


    /**
     * {@link #EMITTED} where every part the store states of the occurrence at {@code coordinate} holds,
     * otherwise the first that does not; a shape the store refuses, met here, throws as a generator bug.
     */
    private String statedVerdict(String coordinate) {
        var frame = frames.get(coordinate);
        if (frame == null) return "NO_FRAME";
        // A discriminated service's rows are lifted participant by participant off the shared table's
        // records, at a root only; the store refuses every other shape, so meeting one is a bug.
        if (toldApart.contains(coordinate) && !lifts.containsKey(coordinate)) {
            throw new IllegalStateException("Graphitron generator bug: @service " + coordinate
                + " answers a discriminated interface with no lift, which SERVICE_RETURN_MISMATCH refuses as an"
                + " answer that is not the shared table's records");
        }
        if (toldApart.contains(coordinate) && !lifts.get(coordinate).root()) {
            throw new IllegalStateException("Graphitron generator bug: @service " + coordinate
                + " answers a discriminated interface under an object, which SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED"
                + " refuses");
        }
        var call = calls.get(coordinate);
        if (call == null) return "NO_CALL";
        var filled = fills.get(coordinate);
        if (filled == null || !filled.complete()) return "FILLS_INCOMPLETE";
        var built = builds.getOrDefault(coordinate, Map.of()).values();
        if (built.stream().anyMatch(r -> r instanceof BuildQuery.Result.Refused)) return "BUILD_REFUSED";
        return EMITTED;
    }

    /**
     * Whether the store states a service producer occurrence of the field at {@code fieldCoordinate}:
     * such a field is emitted here, whatever the classified model made of it, or the generation fails.
     */
    public boolean owns(String fieldCoordinate) {
        return owned.contains(fieldCoordinate);
    }

    /**
     * Whether the field at {@code fieldCoordinate} is a query root {@code @routine} read's, or a field
     * of the payload such a read returns: the store renders it whole, though not here, so it gets a
     * fetcher whatever the classified model made of it.
     */
    public boolean rendersRoutineRead(String fieldCoordinate) {
        return routineReads.contains(fieldCoordinate);
    }

    /** The query root routine reads returning a payload, with what each is rendered from. */
    public RoutinePayloadQuery.Rows routinePayloads() {
        return routinePayloads;
    }

    /**
     * Whether the field at {@code fieldCoordinate} is a mutation root insert's, update's or delete's, or a field
     * of an object a root write or routine hands its records to: the store renders it whole, though not
     * here, so it gets a fetcher whatever the classified model made of it.
     */
    public boolean rendersWrite(String fieldCoordinate) {
        return insertFields.contains(fieldCoordinate);
    }

    /** The mutation root inserts, with what each is rendered from. */
    public InsertQuery.Rows inserts() {
        return inserts;
    }

    /** The mutation root deletes, with what each is rendered from. */
    public DeleteQuery.Rows deletes() {
        return deletes;
    }

    /** The mutation root updates, with what each is rendered from. */
    public UpdateQuery.Rows updates() {
        return updates;
    }

    /** The fields of the objects a root write or routine hands its records to, by occurrence. */
    public HandedChildQuery.Rows handedChildren() {
        return handedChildren;
    }

    /**
     * The coordinates the classified model's validation errors are dropped at, the store judging what
     * is there: every owned field, its arguments, and the input fields and input types reached through
     * a service's arguments and through no other field's. Empty for {@link #none()}.
     */
    public Set<String> walkSilenced() {
        return silenced;
    }

    /**
     * Refuses a {@code @service} field the store does not own, though it states a fetcher for it:
     * with a store read, every service a fetcher is stated for is owned, so nothing would emit the
     * fetcher the store asks for. Passes for {@link #none()}, which states no fetcher.
     */
    public void requireOwnedWhereFetched(String fieldCoordinate) {
        if (stored && fetched.contains(fieldCoordinate)) {
            throw new IllegalStateException("Graphitron generator bug: @service " + fieldCoordinate
                + " has a fetcher, but the store states no service producer occurrence of it, so it is not"
                + " emitted from the store");
        }
    }

    /** The throw for an owned field whose parts do not hold, naming the {@code verdict}. */
    private static IllegalStateException notEmitted(String fieldCoordinate, String verdict, Throwable cause) {
        return new IllegalStateException("Graphitron generator bug: @service " + fieldCoordinate
            + " is not emitted from the store (" + verdict + "): the store accepted the graph, so it should"
            + " have refused this", cause);
    }

    /**
     * What an emitted mutation's outbox messages need: what the store states the field writes around
     * its call, its {@code @outbox} row and its begin message, either of which it may lack; what the
     * companion takes from the generated runtime, the package its node-id encoder is under, the
     * provider an owned transaction is opened through, and the connection carrier a failure
     * companion is registered with.
     */
    public record Outbox(OutboxQuery.FieldOutbox field, OutboxEmitter.Runtime runtime, String outputPackage,
                         ClassName provider, ClassName ownedConnections) {
        public Outbox {
            Objects.requireNonNull(field, "field");
            if (field.row().isEmpty() && field.begin().isEmpty()) {
                throw new IllegalArgumentException("an outbox with neither a row nor a begin message writes nothing");
            }
            Objects.requireNonNull(runtime, "runtime");
            Objects.requireNonNull(outputPackage, "outputPackage");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(ownedConnections, "ownedConnections");
        }

        /** Whether the field writes messages when it commits. */
        boolean writesSuccess() {
            return field.row().filter(r -> !r.successMessages().isEmpty()).isPresent();
        }

        /** Whether the field's transaction opens with a begin message. */
        boolean writesBegin() {
            return field.begin().isPresent();
        }

        /**
         * Whether the field's call is wrapped to write messages around it: a begin message before it, or
         * success messages after it.
         */
        boolean wrapsCall() {
            return OwnedTransactionBody.hasCompanion(field);
        }

        /** Whether the field writes messages after it rolled back. */
        boolean writesFailure() {
            return field.row().filter(r -> !r.failureMessages().isEmpty()).isPresent();
        }
    }

    /**
     * The fetcher of the field at {@code fieldCoordinate} named {@code fieldName}, or empty where the
     * field is not {@link #owns owned} here. An owned field whose parts do not hold throws, naming
     * which.
     */
    public Optional<Emitted> emit(String fieldCoordinate, String fieldName, Runtime runtime) {
        return emit(fieldCoordinate, fieldName, runtime, Optional.empty());
    }

    /**
     * {@link #emit}, writing {@code outbox}'s messages where it is present: the body runs inside one
     * owned transaction whose context the service is handed, and the companion writes the messages on
     * it from what the service returned, so they commit exactly when its writes do.
     */
    public Optional<Emitted> emit(String fieldCoordinate, String fieldName, Runtime runtime,
                                  Optional<Outbox> outbox) {
        if (!owns(fieldCoordinate)) {
            return Optional.empty();
        }
        var occurrences = occurrencesOf(fieldCoordinate);
        if (occurrences.isEmpty()) {
            throw notEmitted(fieldCoordinate, "NO_FRAME", null);
        }
        if (occurrences.size() == 1) {
            return Optional.of(emitOccurrence(fieldCoordinate, occurrences.getFirst(), fieldName, runtime, outbox));
        }
        // A field read at several occurrences, under a type with no table reached from several places:
        // a frame, a call and a lift per occurrence, and the field's fetcher choosing one by the
        // execution path.
        if (outbox.isPresent()) {
            throw new IllegalStateException(fieldCoordinate + " carries an @outbox and is read at several"
                + " occurrences; the store admits one on a mutation field only");
        }
        var methods = new ArrayList<MethodSpec>();
        var constants = new ArrayList<FieldSpec>();
        var arms = new ArrayList<OccurrenceDispatch.Arm>();
        for (var coordinate : occurrences) {
            String name = OccurrenceDispatch.methodName(fieldName, coordinate);
            var emitted = emitOccurrence(fieldCoordinate, coordinate, name, runtime, outbox);
            methods.addAll(emitted.methods());
            emitted.constants().stream().filter(c -> constants.stream().noneMatch(k -> k.name().equals(c.name())))
                .forEach(constants::add);
            arms.add(new OccurrenceDispatch.Arm(coordinate, name));
        }
        int dot = fieldCoordinate.indexOf('.');
        methods.addFirst(OccurrenceDispatch.dispatch(fieldCoordinate.substring(0, dot), fieldName, arms));
        return Optional.of(new Emitted(methods, constants, true));
    }

    /**
     * The fetcher of the occurrence at {@code coordinate} of the field at {@code fieldCoordinate}, named
     * {@code fieldName}, and the methods beside it. An occurrence whose parts do not hold throws, naming
     * which.
     */
    private Emitted emitOccurrence(String fieldCoordinate, String coordinate, String fieldName, Runtime runtime,
                                   Optional<Outbox> outbox) {
        String verdict = statedVerdict(coordinate);
        if (!EMITTED.equals(verdict)) {
            throw notEmitted(fieldCoordinate, verdict, null);
        }
        var frameRow = frames.get(coordinate);
        Optional<CallEmitter.FrameKey> frameKey = frameRow.parent().map(ServiceEmission::frameKey);
        var call = calls.get(coordinate);
        var lift = Optional.ofNullable(lifts.get(coordinate));
        var methods = new ArrayList<MethodSpec>();
        String bodyName = fieldName + "Call";
        Optional<CallEmitter.Lift> liftRef = Optional.empty();
        if (lift.isPresent()) {
            var row = lift.get();
            String liftName = fieldName + "Lift";
            // The records the call hands back re-read by their keys, every parent's in one statement,
            // each as the field's type or, where a column of the shared table tells its participants
            // apart, as the participant its value names.
            var load = rereads.get(coordinate);
            if (load == null || discriminated.containsKey(coordinate)
                    != load.page().selection() instanceof PageValues.Participants) {
                throw new IllegalStateException("Graphitron generator bug (service): the store states "
                    + coordinate + " a lift and no re-read of the records its call hands back, or one reading"
                    + " them otherwise than its participants are told apart");
            }
            var reread = ChildLoadEmitter.reread(load, runtime.names(), liftName,
                ChildLoadEmitter.Handed.of(frameKey.isEmpty(), load.list()));
            methods.add(reread.body());
            methods.addAll(reread.helpers());
            liftRef = Optional.of(new CallEmitter.Lift(runtime.fetchersClass(), liftName, row.list()));
        }
        // A record that may be a row of several members' tables is re-read by its own member's load,
        // each row carrying its type's name and projecting only its type's occurrences.
        Optional<CallEmitter.Polymorphic> members = Optional.empty();
        var poly = polymorphic.getOrDefault(coordinate, List.of());
        if (!poly.isEmpty()) {
            var each = new ArrayList<CallEmitter.Polymorphic.Member>();
            for (var load : poly) {
                // The call places each member's rows back at its records' positions, so each record
                // answers a slot of its own.
                if (!load.answersRowPerKey() || !(load.page().selection() instanceof PageValues.Typed typed)) {
                    throw new IllegalStateException("Graphitron generator bug (service): the store states "
                        + coordinate + " a re-read as " + load.page().returnType() + " answering no row per record"
                        + " or not as that participant");
                }
                String liftName = fieldName + typed.typeName() + "Lift";
                var reread = ChildLoadEmitter.reread(load, runtime.names(), liftName, ChildLoadEmitter.Handed.LIST);
                methods.add(reread.body());
                methods.addAll(reread.helpers());
                each.add(new CallEmitter.Polymorphic.Member(typed.typeName(),
                    CatalogRefs.recordClass(load.parentTable()), runtime.fetchersClass(), liftName));
            }
            members = Optional.of(new CallEmitter.Polymorphic(poly.getFirst().list(), each));
        }
        boolean validates = validating.contains(coordinate);
        boolean wrapsCall = outbox.map(Outbox::wrapsCall).orElse(false);
        boolean commits = writing.contains(coordinate);
        // A write whose messages ride its transaction commits around a body answering the call alone, so
        // what the body lifts is read after the commit, by a method of its own.
        boolean liftsAfterCommit = wrapsCall && commits && (liftRef.isPresent() || members.isPresent());
        CallEmitter.Result.Emitted emitted;
        try {
            emitted = (CallEmitter.Result.Emitted) CallEmitter.body(call, fills.get(coordinate),
                builds.getOrDefault(coordinate, Map.of()), runtime.fill(),
                liftsAfterCommit ? fieldName + "Answer" : bodyName, frameKey,
                liftsAfterCommit ? Optional.empty() : liftRef, liftsAfterCommit ? Optional.empty() : members,
                validates ? Optional.of(runtime.validation()) : Optional.empty(),
                commits && !wrapsCall ? Optional.of(runtime.routing().ownedConnections()) : Optional.empty());
        } catch (IllegalStateException refused) {
            throw notEmitted(fieldCoordinate, "CALL_REFUSED, " + refused.getMessage(), refused);
        }
        boolean listed = liftRef.map(CallEmitter.Lift::list).orElse(members.map(CallEmitter.Polymorphic::list).orElse(false));
        TypeName valueType = liftRef.isPresent() || members.isPresent()
            ? (listed
                ? ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get("org.jooq", "Record"))
                : ClassName.get("org.jooq", "Record"))
            : answered(SessionIdentityRows.typeOf(call.resultType()).box(), frameKey.isPresent());
        String framed = bodyName;
        var written = new ArrayList<MethodSpec>();
        if (outbox.isPresent() && frameKey.isPresent()) {
            throw new IllegalStateException(coordinate + " carries an @outbox under an object; the store"
                + " admits one on a mutation field only");
        }
        if (wrapsCall) {
            String wrapper = fieldName + "Written";
            written.addAll(written(outbox.get(), emitted.body(), wrapper, runtime.fetchersClass(), validates,
                serviceControlled.contains(coordinate)));
            if (liftsAfterCommit) {
                // The frame runs the lift, which runs the committed write first.
                TypeName answered = emitted.body().returnType();
                written.add(CallEmitter.liftAnswered(bodyName,
                    CodeBlock.of("$T.$L(env, dsl)", runtime.fetchersClass(), wrapper),
                    validates ? ((ParameterizedTypeName) answered).typeArguments().getFirst() : answered,
                    liftRef, members,
                    validates ? Optional.of(runtime.validation().outcome()) : Optional.empty()));
            } else {
                framed = wrapper;
            }
        }
        // A child call's generated scalar arguments are decoded in its fetcher too, before the key is
        // loaded, so a wrong value fails the field it was given on; the batch decodes them again where
        // it hands the components over.
        var beforeLoad = frameKey.isPresent()
            ? FillEmitter.decodeChecks(fills.get(coordinate), runtime.fill())
            : CodeBlock.of("");
        var frame = FrameEmitter.render(frameRow, fieldName, valueType,
            new FrameEmitter.Body.Call(runtime.fetchersClass(), framed), runtime.frame(),
            wrapsCall || needsContext(call, fills.get(coordinate), lift.isPresent() || members.isPresent()),
            validates, FrameConnections.of(frameRow, Optional.ofNullable(connections.get(coordinate)),
                unkeyed.contains(coordinate), tenantType, runtime.routing(), fieldCoordinate), beforeLoad);
        if (outbox.isPresent() && outbox.get().writesFailure()) {
            // Registered first thing, before the frame acquires a connection, so a failure to
            // acquire or mount is covered too.
            var o = outbox.get();
            var row = o.field().row().orElseThrow();
            frame = prepended(frame, OutboxEmitter.registration(row, o.ownedConnections()));
            written.addAll(OutboxEmitter.renderFailed(row, o.outputPackage(), o.runtime()));
        }
        if (serviceControlled.contains(coordinate)) {
            // Marked ahead of everything else, the failure registration included, so the field opens
            // no transaction on any connection it acquires.
            frame = prepended(frame, CodeBlock.builder()
                .addStatement("$T.markFieldServiceControlled(env)", runtime.routing().ownedConnections())
                .build());
        }
        var all = new ArrayList<MethodSpec>();
        all.add(frame);
        all.addAll(written);
        all.add(emitted.body());
        all.addAll(emitted.helpers());
        all.addAll(methods);
        return new Emitted(all, emitted.constants());
    }

    /**
     * The owned transaction an {@code @outbox} field's body runs in, and the companions writing its
     * messages on it, rendered by {@link OwnedTransactionBody} around the body's call: the begin
     * message first, where the build configures one, and the success messages from the value the body
     * answers after it: the success's value where the body answers an outcome, and nothing where it
     * answers a failure, since then the service was never called.
     *
     * <p>A service that owns its transactions shares none with graphitron's: it runs on the connection
     * as it is, its begin message is the first statement of every outermost transaction it opens on
     * the {@code DSLContext} it is handed, and its success messages are written after it returned
     * ({@link #serviceCommits}).
     */
    private static List<MethodSpec> written(Outbox outbox, MethodSpec body, String name, ClassName host,
                                            boolean validates, boolean serviceControlled) {
        TypeName answered = body.returnType();
        TypeName value = validates ? ((ParameterizedTypeName) answered).typeArguments().getFirst() : answered;
        var wrapper = MethodSpec.methodBuilder(name)
            .addModifiers(javax.lang.model.element.Modifier.STATIC)
            .returns(answered)
            .addParameter(ClassName.get("graphql.schema", "DataFetchingEnvironment"), "env")
            .addParameter(ClassName.get("org.jooq", "DSLContext"), "dsl")
            .addException(Exception.class);
        var all = new ArrayList<MethodSpec>();
        if (serviceControlled) {
            var companions = new ArrayList<MethodSpec>();
            var begin = outbox.field().begin();
            var success = outbox.field().row().filter(r -> !r.successMessages().isEmpty());
            begin.ifPresent(b -> companions.addAll(
                OutboxEmitter.renderBegin(b, outbox.outputPackage(), outbox.runtime())));
            success.ifPresent(r -> companions.add(
                OutboxEmitter.renderService(r, value, outbox.outputPackage(), outbox.runtime())));
            all.add(wrapper
                .addJavadoc("Runs {@code $L} on the connection as it is, its service owning its transactions: its\n"
                    + "{@code @outbox} begin message opens every outermost transaction the service opens on\n"
                    + "{@code dsl}, and its success messages are written once it returned, in a transaction\n"
                    + "of their own.\n", body.name())
                .addCode(serviceCommits(outbox.provider(),
                    begin.map(ServiceEmission::beginSteps),
                    success.map(OutboxEmitter::methodName),
                    body.name(), host, answered, value, validates))
                .build());
            all.addAll(companions);
            return all;
        }
        var dsl = ClassName.get("org.jooq.impl", "DSL");
        var written = validates
            ? OwnedTransactionBody.Written.outcome(answered,
                ((ParameterizedTypeName) answered).rawType().nestedClass("Success"), value)
            : OwnedTransactionBody.Written.answer(answered);
        var call = new OwnedTransactionBody.Statements(into -> CodeBlock.builder()
                .addStatement("$T $L = $T.$L(env, $T.using(tx))", answered, into, host, body.name(), dsl)
                .build(),
            written);
        var transaction = OwnedTransactionBody.render(outbox.field(), call, "dsl", outbox.outputPackage(),
            outbox.runtime());
        all.add(wrapper
            .addJavadoc("Runs {@code $L} and writes its {@code @outbox} messages in one owned transaction.\n",
                body.name())
            .addCode(CodeBlock.builder().add("return ").add(transaction.transaction()).add(";\n").build())
            .build());
        all.addAll(transaction.companions());
        return all;
    }

    /** The begin and, where there is one, continuation companions a service's step calls. */
    private static BeginSteps beginSteps(OutboxQuery.Begin begin) {
        return new BeginSteps(OutboxEmitter.beginMethodName(begin),
            begin.continuationEvent().map(e -> OutboxEmitter.continuationMethodName(begin)));
    }

    /**
     * The companions a service-controlled field's step writes: its begin message, and the
     * continuation it writes in every transaction after the one the begin message committed in, empty
     * where the begin message is not written in the service's own transactions.
     */
    record BeginSteps(String begin, Optional<String> continuation) {
        BeginSteps {
            Objects.requireNonNull(begin, "begin");
            Objects.requireNonNull(continuation, "continuation");
        }
    }

    /**
     * A service-controlled field's call and its messages. On the owned path, where the build
     * configures begin messages, a step is installed on the provider of the connection the service is
     * handed for the length of the call, and the previous step restored in a {@code finally}: it writes
     * the begin message first in each outermost transaction the service opens until one has committed,
     * and the continuation in each after. The service gets a context that warns of a write outside any
     * transaction. Off it, where the transactions run on a provider graphitron does not own, no step is
     * installed. On both, the success messages are written once the service returned with a success,
     * in an owned transaction of their own; a {@code VALIDATION} refusal writes none. Package-private
     * so a test compiles it beside the emitted provider and calls it.
     *
     * @param provider  the emitted transaction provider
     * @param begin     the begin companions, {@code static void <companion>(DSLContext tx, DataFetchingEnvironment env)},
     *                  where the build configures begin messages
     * @param success   the success companion, {@code static void <companion>(DSLContext tx, DataFetchingEnvironment env, <value> result)},
     *                  where the field has success messages
     * @param call      the service's call, {@code static <answered> <call>(DataFetchingEnvironment env, DSLContext dsl)}
     * @param host      the class declaring the call and the companions
     */
    static CodeBlock serviceCommits(ClassName provider, Optional<BeginSteps> begin, Optional<String> success,
                                    String call, ClassName host, TypeName answered, TypeName value,
                                    boolean validates) {
        var dsl = ClassName.get("org.jooq.impl", "DSL");
        var step = OwnedScope.outermostStep(provider);
        var code = CodeBlock.builder()
            .addStatement("$T provider = $T.of(dsl)", provider, provider)
            .addStatement("$T answered", answered);
        if (begin.isPresent()) {
            var b = begin.get();
            var stepType = TypeSpec.anonymousClassBuilder("")
                .addSuperinterface(step)
                .addField(boolean.class, "committed", javax.lang.model.element.Modifier.PRIVATE)
                .addField(boolean.class, "written", javax.lang.model.element.Modifier.PRIVATE)
                .addMethod(MethodSpec.methodBuilder("outermostBegun")
                    .addAnnotation(Override.class)
                    .addModifiers(javax.lang.model.element.Modifier.PUBLIC)
                    .addParameter(ClassName.get("org.jooq", "DSLContext"), "tx")
                    .addCode(b.continuation()
                        .map(cont -> CodeBlock.builder()
                            .beginControlFlow("if (committed)")
                            .addStatement("$T.$L(tx, env)", host, cont)
                            .nextControlFlow("else")
                            .addStatement("$T.$L(tx, env)", host, b.begin())
                            .endControlFlow()
                            .build())
                        .orElse(CodeBlock.of("$T.$L(tx, env);\n", host, b.begin())))
                    .addStatement("written = true")
                    .build())
                .addMethod(MethodSpec.methodBuilder("outermostClosed")
                    .addAnnotation(Override.class)
                    .addModifiers(javax.lang.model.element.Modifier.PUBLIC)
                    .addParameter(boolean.class, "committed")
                    .addComment("A begin message rolled back with its transaction is written again in the next.")
                    .addStatement("this.committed |= committed && written")
                    .addStatement("written = false")
                    .build())
                .build();
            code.beginControlFlow("if (provider == null)")
                .add("// Off the owned path the service's transactions are not graphitron's to open with a\n")
                .add("// begin message.\n")
                .addStatement("answered = $T.$L(env, dsl)", host, call)
                .nextControlFlow("else")
                .addStatement("$T previous = provider.onOutermost($L)", step, stepType)
                .beginControlFlow("try")
                .addStatement("answered = $T.$L(env, provider.warningAutocommitWrites(dsl))", host, call)
                .nextControlFlow("finally")
                .addStatement("provider.onOutermost(previous)")
                .endControlFlow()
                .endControlFlow();
        } else {
            code.addStatement("answered = $T.$L(env, provider == null ? dsl : provider.warningAutocommitWrites(dsl))",
                host, call);
        }
        if (success.isPresent()) {
            String written = validates ? "succeeded.value()" : "answered";
            if (validates) {
                var successType = ((ParameterizedTypeName) answered).rawType().nestedClass("Success");
                code.beginControlFlow("if (answered instanceof $T<$T> succeeded)", successType, value.box());
            }
            code.add("$L{\n", OwnedScope.transactionResult(provider, "dsl")).indent()
                .addStatement("$T.$L($T.using(tx), env, $L)", host, success.get(), dsl, written)
                .addStatement("return null")
                .unindent().add("});\n");
            if (validates) {
                code.endControlFlow();
            }
        }
        return code.addStatement("return answered").build();
    }

    /** {@code method} with {@code first} ahead of its body. */
    private static MethodSpec prepended(MethodSpec method, CodeBlock first) {
        var copy = MethodSpec.methodBuilder(method.name())
            .addModifiers(method.modifiers())
            .addAnnotations(method.annotations())
            .addTypeVariables(method.typeVariables())
            .returns(method.returnType())
            .addParameters(method.parameters())
            .addExceptions(method.exceptions())
            .varargs(method.varargs())
            .addCode(first)
            .addCode(method.code());
        if (!method.javadoc().isEmpty()) {
            copy.addJavadoc(method.javadoc());
        }
        return copy.build();
    }

    /** The occurrences of the field at {@code fieldCoordinate} the store states a frame for. */
    private List<String> occurrencesOf(String fieldCoordinate) {
        return frames.values().stream().filter(f -> elementOf(f).equals(fieldCoordinate))
            .map(FrameQuery.Row::coordinate).sorted().toList();
    }

    /** The field an occurrence is of: its declaring type and the coordinate's last name. */
    private static String elementOf(FrameQuery.Row frame) {
        var coordinate = frame.coordinate();
        return frame.declaringType() + coordinate.substring(coordinate.lastIndexOf('.'));
    }

    /** The batch's keys as the frame hands them over: records of the parent's key, off its table. */
    private static CallEmitter.FrameKey frameKey(FrameQuery.ParentTable parent) {
        return new CallEmitter.FrameKey(KeyRecord.type(parent.key()), ClassName.bestGuess(parent.constantsClassName()),
            parent.javaFieldName());
    }

    /**
     * What the body answers for one occurrence: the call's answer at a root, and under an object what
     * it answers per parent, a map's value or a list's element.
     */
    private static TypeName answered(TypeName answer, boolean batched) {
        if (!batched || !(answer instanceof ParameterizedTypeName p)) {
            return answer;
        }
        return p.rawType().simpleName().equals("Map") ? p.typeArguments().get(1) : p.typeArguments().getFirst();
    }

    /**
     * Whether the call uses the jOOQ context: to lift what it hands back, to make its holder, or to
     * fill a parameter with the context or the session; a call that does not takes no connection.
     */
    private static boolean needsContext(CallQuery.Row call, FillQuery.Row filled, boolean lifted) {
        return lifted || call.holderTakesDsl() || filled.fills().stream()
            .anyMatch(f -> Set.of("DSL_CONTEXT", "SESSION", "SESSION_MEMBER").contains(f.fill()));
    }

}

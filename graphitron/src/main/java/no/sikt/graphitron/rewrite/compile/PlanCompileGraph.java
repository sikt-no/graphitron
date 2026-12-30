package no.sikt.graphitron.rewrite.compile;

import no.sikt.graphitron.command.CallWrap;
import no.sikt.graphitron.command.Contribution;
import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.LauncherCommand;
import no.sikt.graphitron.command.Ordering;
import no.sikt.graphitron.command.ProjectionCommand;
import no.sikt.graphitron.command.ResultShape;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter;
import no.sikt.graphitron.rewrite.generators.schema.SchemaShapeEmitter;
import no.sikt.graphitron.plan.EmitPlan;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.CallSiteCompaction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.GraphitronField;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The plan-sourced arm of the sourcing seam: projects the {@link CompileDependencyGraph} off the
 * {@link EmitPlan}'s relations and the fixed runtime classes {@link FixedRuntimeEmitter} wrote.
 * Nodes are the union of every relation's committed {@link UnitRef}s and those written classes; edges are read off the rows that already carry them (a launcher row's source
 * projection and WHERE glue, a projection row's callees and glue calls, a condition row's
 * decode/context facts, the fetcher edge relation's targets, the sealed
 * {@link GlobalCommand} arms' fixed-substrate wiring), never re-derived from the classified
 * model, save for the leaf-derived edges below.
 *
 * <p><b>Edge policy.</b> Two edge classes, and {@link #project} returns them separably:
 *
 * <ul>
 *   <li><b>Precise edges</b> mirror references the emitted source actually makes: the relation
 *       rows' cross-unit refs and the arm-entailed wiring of the schema-dependent globals (the
 *       facade's schema-class and runtime reads, the node dispatch pair, the entity dispatch
 *       row's targets, the context interface's carrier read).</li>
 *   <li><b>Declared superset edges</b> over-approximate deliberately, and only where the target's
 *       ABI cannot move on a schema edit (so the extra edge never fires a recompile) or the
 *       target grows per type and the leaf grain is the honest bound: the frozen-scaffold
 *       blanket (every fetchers unit into each {@link #FROZEN_SCAFFOLD_KINDS} singleton and the
 *       {@code GraphitronContext} interface; every projection unit into the client exception and
 *       the selection-occurrence helpers), the wiring hub (the schema class into every fetchers
 *       and schema-shape class; each schema shape into its own fetchers and {@code LightFetcher}),
 *       the connection-runtime substrate's internal wiring, the fetcher edge relation's declared
 *       families, and the leaf-derived {@code NodeIdEncoder} edges below.</li>
 * </ul>
 *
 * The three-leg oracle in the incremental harness prices both classes: every projected edge
 * endpoint must name an emitted unit, every emitted cross-unit reference must be in the graph,
 * and the graph's surplus over the emitted references must sit inside the declared superset, so
 * silent over-collection fails a test instead of accreting.
 *
 * <p><b>Leaf-derived {@code NodeIdEncoder} edges.</b> The one per-type-growing singleton is
 * reached from the model leaves whose emitted fetchers encode or decode node ids
 * ({@link ChildField.SingleRecordIdField},
 * the column-backed leaves with {@link CallSiteCompaction.NodeIdEncodeKeys} compaction, and the
 * DML mutation arms' encode/decode plumbing), not from rows: boundaries decode and encode, so
 * encode-ness is a call-site fact that stays at the leaf rather than smearing across a relation.
 * The DML arms' edge is leaf-grain (whether a particular write actually touches the encoder
 * depends on its input shape), so it rides the declared superset; the read-side encode leaves
 * are precise. The condition glue's decode edge, by contrast, is row data
 * ({@code ConditionCommand.decodesNodeId()}).
 *
 * <p><b>Leaf-derived enum schema-shape edges.</b> On the same grounds, a fetchers unit that passes
 * a read through an enum's {@code knownOrNull} helper (a column-backed or record-read leaf with
 * {@link CallSiteCompaction.EnumKnownOrNull} compaction) reaches that enum's {@code <Name>Type}
 * schema-shape unit by a precise edge: wrapping a read is a fact about one call site, so the edge
 * stays with the field.
 *
 * <p>Two external call shapes contribute no edge, matching the emitted source: a service
 * {@code MethodRef} (the developer's own class) and a {@code SelectTerm.HelperCall} (the
 * {@code @externalField} helper class), both consumer code on the resolved classpath rather
 * than generated units.
 */
public final class PlanCompileGraph {

    private PlanCompileGraph() {}

    /**
     * The global kinds whose singletons are ABI-frozen runtime scaffolds: the same bytecode
     * surface is emitted for every schema, so a blanket edge from every fetchers unit into them
     * is a pruning-harmless superset (ABI gating never fires on a node whose ABI is stable).
     * {@code NODE_ID_ENCODER} is deliberately absent: it gains an encode/decode method pair per
     * {@code @node} type, so it is reached by the precise and leaf-derived edges instead of the
     * blanket. {@code NESTING_COORDINATES} belongs here although its content is per schema: the
     * coordinate set is a private field behind one fixed public method, so its ABI is stable.
     * {@code TRANSACTION_PROVIDER} is here because every write fetcher opens its transaction
     * through the provider's {@code owned} seam, and the provider is emitted the same for every
     * schema.
     */
    public static final Set<GlobalUnitKind> FROZEN_SCAFFOLD_KINDS = Collections.unmodifiableSet(EnumSet.of(
        GlobalUnitKind.GRAPHITRON_VALUES,
        GlobalUnitKind.LIGHT_FETCHER,
        GlobalUnitKind.COLUMN_VALUES,
        GlobalUnitKind.CONNECTION_HELPER,
        GlobalUnitKind.PAGE_INFO,
        GlobalUnitKind.SELECTION_OCCURRENCES,
        GlobalUnitKind.TABLE_ALIASES,
        GlobalUnitKind.NESTING_COORDINATES,
        GlobalUnitKind.ORDER_BY_RESULT,
        GlobalUnitKind.OUTCOME,
        GlobalUnitKind.CONSTRAINT_VIOLATIONS,
        GlobalUnitKind.CLIENT_EXCEPTION,
        GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION,
        GlobalUnitKind.ERROR_ROUTER,
        GlobalUnitKind.TRANSACTION_PROVIDER,
        GlobalUnitKind.ERROR_MAPPINGS));

    /**
     * A projected graph and the declared-superset subgraph it over-approximates through. The
     * production consumer reads only {@link #graph}; the bounded-gap oracle leg reads
     * {@link #declaredSuperset} as the data form of "which surplus is declared".
     */
    public record Projection(CompileDependencyGraph graph, CompileDependencyGraph declaredSuperset) {}

    /** The production entry point: the full graph for one run's plan, fixed classes and schema classes. */
    public static CompileDependencyGraph fromPlan(EmitPlan plan, List<FixedRuntimeEmitter.Unit> fixedRuntime,
                                                  List<SchemaShapeEmitter.Unit> schemaShapes,
                                                  GraphitronSchema schema, StoreHandle store) {
        return project(plan, fixedRuntime, schemaShapes, schema, store).graph();
    }

    /** The graph plus its declared-superset view, for the oracle's bounded-gap leg. */
    public static Projection project(EmitPlan plan, List<FixedRuntimeEmitter.Unit> fixedRuntime,
                                     List<SchemaShapeEmitter.Unit> schemaShapes,
                                     GraphitronSchema schema, StoreHandle store) {
        return new Builder(plan, fixedRuntime, schemaShapes, schema, store).build();
    }

    /** The frozen-scaffold units of one run, resolved by kind (never re-minted). */
    public static Set<UnitRef> frozenScaffoldUnits(EmitPlan plan, List<FixedRuntimeEmitter.Unit> fixedRuntime) {
        var frozen = new LinkedHashSet<UnitRef>();
        for (GlobalCommand command : plan.globals()) {
            if (FROZEN_SCAFFOLD_KINDS.contains(command.kind())) {
                frozen.addAll(command.units());
            }
        }
        for (var unit : fixedRuntime) {
            if (FROZEN_SCAFFOLD_KINDS.contains(unit.kind())) {
                frozen.add(unit.ref());
            }
        }
        return frozen;
    }

    private static final class Builder {

        private final EmitPlan plan;
        private final List<FixedRuntimeEmitter.Unit> fixedRuntime;
        private final List<SchemaShapeEmitter.Unit> schemaShapes;
        private final GraphitronSchema schema;
        private final StoreHandle store;
        private final MapCompileDependencyGraph.Accumulator graph = new MapCompileDependencyGraph.Accumulator();
        private final MapCompileDependencyGraph.Accumulator superset = new MapCompileDependencyGraph.Accumulator();
        private final Map<GlobalUnitKind, List<UnitRef>> byKind = new LinkedHashMap<>();
        private final Map<String, UnitRef> fetchersByTypeName = new LinkedHashMap<>();
        private final Map<String, UnitRef> fetchersBySimpleName = new LinkedHashMap<>();
        private final Map<String, UnitRef> schemaShapeBySimpleName = new LinkedHashMap<>();

        private Builder(EmitPlan plan, List<FixedRuntimeEmitter.Unit> fixedRuntime,
                        List<SchemaShapeEmitter.Unit> schemaShapes, GraphitronSchema schema, StoreHandle store) {
            this.plan = plan;
            this.store = java.util.Objects.requireNonNull(store, "store");
            this.fixedRuntime = List.copyOf(fixedRuntime);
            this.schemaShapes = List.copyOf(schemaShapes);
            this.schema = schema;
            for (GlobalCommand command : plan.globals()) {
                byKind.put(command.kind(), command.units());
            }
            for (var unit : this.fixedRuntime) {
                if (byKind.putIfAbsent(unit.kind(), List.of(unit.ref())) != null) {
                    throw new IllegalStateException(unit.kind() + " is both planned and written as a fixed"
                        + " runtime class; one producer owns a class");
                }
            }
            for (var row : plan.typeUnits().fetchers()) {
                fetchersByTypeName.put(row.typeName(), row.unit());
            }
            for (var row : plan.typeUnits().errorFetchers()) {
                fetchersByTypeName.put(row.typeName(), row.unit());
            }
            for (UnitRef unit : plan.typeUnits().fetchersUnits()) {
                fetchersBySimpleName.put(unit.simpleName(), unit);
            }
            for (var shape : this.schemaShapes) {
                schemaShapeBySimpleName.put(shape.ref().simpleName(), shape.ref());
            }
        }

        private Projection build() {
            addNodes();
            addOrderUnits();
            addGlobalEdges();
            addConditionEdges();
            addProjectionEdges();
            addLauncherEdges();
            addRootReadEdges();
            addInsertEdges();
            addDeleteEdges();
            addUpdateEdges();
            addHandedChildEdges();
            addErrorFieldEdges();
            addChildLoadEdges();
            addParticipantRootEdges();
            addFetcherEdgeRows();
            addEncoderLeafEdges();
            addEnumHelperLeafEdges();
            addBlanketEdges();
            return new Projection(graph.build(), superset.build());
        }

        /** An edge mirroring a reference the emitted source makes. */
        private void precise(UnitRef from, UnitRef to) {
            graph.addEdge(from, to);
        }

        /** A declared superset edge: in the graph, and in the bounded-gap leg's cover. */
        private void declared(UnitRef from, UnitRef to) {
            graph.addEdge(from, to);
            superset.addEdge(from, to);
        }

        /** The single committed unit of a kind, when the plan carries the kind's row. */
        private Optional<UnitRef> refOf(GlobalUnitKind kind) {
            var units = byKind.get(kind);
            return units == null ? Optional.empty() : Optional.of(units.get(0));
        }

        private UnitRef require(GlobalUnitKind kind) {
            return refOf(kind).orElseThrow(() -> new IllegalStateException(
                "the plan carries no " + kind + " row; the projection expected the unconditional kind"));
        }

        /** A connection-runtime substrate unit, addressed by simple name within the row's units. */
        private Optional<UnitRef> runtimeUnit(String simpleName) {
            var units = byKind.get(GlobalUnitKind.CONNECTION_RUNTIME);
            if (units == null) {
                return Optional.empty();
            }
            return units.stream().filter(u -> u.simpleName().equals(simpleName)).findFirst();
        }

        // --------------------------------------------------------------------------------------
        // Nodes: the union of every relation's committed refs.
        // --------------------------------------------------------------------------------------

        private void addNodes() {
            for (GlobalCommand command : plan.globals()) {
                command.units().forEach(graph::addNode);
            }
            fixedRuntime.forEach(unit -> graph.addNode(unit.ref()));
            plan.conditions().units().forEach(graph::addNode);
            plan.projections().units().forEach(graph::addNode);
            if (!plan.projections().flip().units().isEmpty()) {
                var units = units();
                plan.projections().flip().units().keySet().forEach(type -> graph.addNode(units.typeClass(type)));
            }
            var pivots = no.sikt.graphitron.emit.PivotQuery.fields(store);
            if (!pivots.isEmpty()) {
                var units = units();
                pivots.forEach(pivot -> graph.addNode(units.pivotUnit(pivot.declaringType(), pivot.field())));
            }
            if (!plan.projections().flip().constructRecords().isEmpty()) {
                var units = units();
                plan.projections().flip().constructRecords().keySet()
                    .forEach(type -> graph.addNode(units.constructRecord(type)));
            }
            plan.typeUnits().inputRecordUnits().forEach(graph::addNode);
            plan.typeUnits().fetchersUnits().forEach(graph::addNode);
            schemaShapes.forEach(shape -> graph.addNode(shape.ref()));
        }

        /**
         * The run's naming vocabulary, its output package read off the connection helper every run
         * writes in its util package.
         */
        private GeneratedUnits units() {
            var helper = require(GlobalUnitKind.CONNECTION_HELPER).packageName();
            return new GeneratedUnits(helper.substring(0, helper.length() - GeneratedUnits.SUB_UTIL.length() - 1));
        }

        /**
         * The units the store's orders are written as, read off the store as their writer reads them:
         * each table's orders unit, which returns its sort fields in the {@code Ordered} carriers, and
         * the carriers, which decode a cursor through the connection helper and ask the column values
         * which party writes a cursor position.
         */
        private void addOrderUnits() {
            var orders = no.sikt.graphitron.emit.OrderMethodQuery.read(store);
            if (orders.isEmpty()) {
                return;
            }
            var units = units();
            var ordered = units.ordered();
            graph.addNode(ordered);
            precise(ordered, require(GlobalUnitKind.CONNECTION_HELPER));
            precise(ordered, require(GlobalUnitKind.COLUMN_VALUES));
            for (var order : orders) {
                var unit = units.orders(order.table());
                graph.addNode(unit);
                precise(unit, ordered);
            }
        }

        // --------------------------------------------------------------------------------------
        // Globals: a total switch over the sealed arms; fixed-substrate wiring is arm-entailed.
        // --------------------------------------------------------------------------------------

        private void addGlobalEdges() {
            for (GlobalCommand command : plan.globals()) {
                addFixedKindEdges(command.kind(), command.units());
            }
            for (var unit : fixedRuntime) {
                addFixedKindEdges(unit.kind(), List.of(unit.ref()));
            }
        }

        /**
         * The fixed-substrate arms' wiring, total over the kinds with no default: a new kind is
         * a compile-time wiring decision here, never a silently edge-less node. The
         * self-contained scaffolds in the first arm contribute no outbound edge (their emitted
         * internals are schema-independent, so they never enter a schema-driven delta; the oracle
         * exempts them as sources for the same reason). The context interface is not one of them:
         * its carrier read is unconditional, so it is a precise edge. The connection-runtime substrate's internal wiring is
         * declared rather than precise because parts of it are configuration-conditional (the
         * session-hook bake, the tenant-typed provider reads) while every unit in it is
         * schema-invariant, so the over-approximation can never fire a recompile.
         */
        private void addFixedKindEdges(GlobalUnitKind kind, List<UnitRef> units) {
            switch (kind) {
                case GRAPHITRON_VALUES, LIGHT_FETCHER, COLUMN_VALUES,
                     CONNECTION_HELPER, PAGE_INFO, ONE_OF_DIRECTIVE_SDL,
                     SELECTION_OCCURRENCES, TABLE_ALIASES, NESTING_COORDINATES, ORDER_BY_RESULT,
                     CONSTRAINT_VIOLATIONS, CLIENT_EXCEPTION, ZERO_ROWS_MATCHED_EXCEPTION, ERROR_ROUTER, OUTCOME,
                     ERROR_MAPPINGS, VOUCHER_KEYS, FACETS -> { }
                // A generated scalar's decoders refuse a wrong value with the client exception.
                case GENERATED_SCALARS -> precise(units.get(0), require(GlobalUnitKind.CLIENT_EXCEPTION));
                // The voucher arm of the request rejection extends the connection runtime's sealed
                // base, which permits it.
                case VOUCHER_REJECTED_EXCEPTION ->
                    runtimeUnit(no.sikt.graphitron.emit.VoucherRuntime.REQUEST_REJECTED)
                        .ifPresent(r -> declared(units.get(0), r));
                // The codec signs with the keys and throws the rejection.
                // The voucher fetchers sign through the codec's issuers, and read a vouched-for enum value as its database literal through ColumnValues.
                case VOUCHER_FETCHERS -> {
                    precise(units.get(0), require(GlobalUnitKind.VOUCHER_CODEC));
                    precise(units.get(0), require(GlobalUnitKind.COLUMN_VALUES));
                }
                // The cap's javadoc names the runtime's default.
                case VOUCHED_VALUE_LIMIT, REPRESENTATION_LIMIT, NODE_ID_LIMIT -> runtimeUnit("GraphitronRuntime")
                    .ifPresent(r -> declared(units.get(0), r));
                // The key limits ask the hooks the build has, through the router's limitOf, read the
                // runtime's defaults and refuse with the client exception.
                case KEY_LIMITS -> {
                    var keyLimits = units.get(0);
                    refOf(GlobalUnitKind.REPRESENTATION_LIMIT).ifPresent(h -> precise(keyLimits, h));
                    refOf(GlobalUnitKind.NODE_ID_LIMIT).ifPresent(h -> precise(keyLimits, h));
                    precise(keyLimits, require(GlobalUnitKind.ERROR_ROUTER));
                    precise(keyLimits, require(GlobalUnitKind.CLIENT_EXCEPTION));
                    runtimeUnit("GraphitronRuntime").ifPresent(r -> precise(keyLimits, r));
                }
                case VOUCHER_CODEC -> {
                    precise(units.get(0), require(GlobalUnitKind.VOUCHER_KEYS));
                    precise(units.get(0), require(GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION));
                }
                // The connection classes build the shared page info, build the facets records a
                // faceted connection hands out, and route a failed count or facets field through
                // the router. Declared: which of them a run's classes name follows the positions
                // the store's connection types fill, and the page info and the router are frozen.
                case CONNECTIONS -> {
                    var connections = units.get(0);
                    refOf(GlobalUnitKind.PAGE_INFO).ifPresent(p -> declared(connections, p));
                    refOf(GlobalUnitKind.FACETS).ifPresent(f -> declared(connections, f));
                    refOf(GlobalUnitKind.ERROR_ROUTER).ifPresent(er -> declared(connections, er));
                }
                // The context interface always names the per-operation carrier.
                case GRAPHITRON_CONTEXT -> {
                    runtimeUnit("OwnedConnections").ifPresent(t -> precise(units.get(0), t));
                    // getDslContext asks the carrier for the key with no parts.
                    runtimeUnit(no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME)
                        .ifPresent(ck -> precise(units.get(0), ck));
                }
                // Every decode<Type> refuses a key value through the column trip, and each node's
                // strict decode<Type>OrThrow raises the client error, emitted only where the graph
                // has a node, so that edge is declared rather than precise.
                case NODE_ID_ENCODER -> {
                    precise(units.get(0), require(GlobalUnitKind.COLUMN_VALUES));
                    refOf(GlobalUnitKind.CLIENT_EXCEPTION).ifPresent(ce -> declared(units.get(0), ce));
                }
                case CONNECTION_RUNTIME -> {
                    var pinned = runtimeUnit("PinnedConnection");
                    var runtime = runtimeUnit("GraphitronRuntime");
                    var ownedConnections = runtimeUnit("OwnedConnections");
                    var source = runtimeUnit("ConnectionSource");
                    var lease = runtimeUnit("Lease");
                    var keyNotPermitted = runtimeUnit("KeyNotPermitted");
                    var acquisitionFailed = runtimeUnit("AcquisitionFailedException");
                    var requestRejected = runtimeUnit(no.sikt.graphitron.emit.VoucherRuntime.REQUEST_REJECTED);
                    var sources = runtimeUnit("ConnectionSources");
                    var connectionKey = runtimeUnit(no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME);
                    var fetcherErrorLog = runtimeUnit("FetcherErrorLog");
                    var fetcherErrorResponse = runtimeUnit("FetcherErrorResponse");
                    var batchSizeLimit = runtimeUnit("BatchSizeLimit");
                    // Written by the fixed runtime in a graph that accepts vouchers only.
                    var vouchedValueLimit = refOf(GlobalUnitKind.VOUCHED_VALUE_LIMIT);
                    // The pinned connection wraps a lease from the request's source, keyed by the
                    // connection key, turns a failure into the request-level rejection, and ends a
                    // connection it gives up on through the ready-made sources' discard.
                    pinned.ifPresent(p -> {
                        source.ifPresent(x -> declared(p, x));
                        sources.ifPresent(x -> declared(p, x));
                        lease.ifPresent(x -> declared(p, x));
                        keyNotPermitted.ifPresent(x -> declared(p, x));
                        acquisitionFailed.ifPresent(x -> declared(p, x));
                        connectionKey.ifPresent(x -> declared(p, x));
                    });
                    source.ifPresent(x -> {
                        lease.ifPresent(l -> declared(x, l));
                        connectionKey.ifPresent(ck -> declared(x, ck));
                        keyNotPermitted.ifPresent(k -> declared(x, k));
                        sources.ifPresent(cs -> declared(x, cs));
                    });
                    sources.ifPresent(x -> {
                        source.ifPresent(cs -> declared(x, cs));
                        lease.ifPresent(l -> declared(x, l));
                        connectionKey.ifPresent(ck -> declared(x, ck));
                    });
                    // The sealed request rejection names every arm it permits, and each arm extends it.
                    requestRejected.ifPresent(x -> {
                        acquisitionFailed.ifPresent(a -> {
                            declared(x, a);
                            declared(a, x);
                        });
                        refOf(GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION).ifPresent(v -> declared(x, v));
                    });
                    // The response's clientErrorMessage takes the client exception, and its
                    // default unmatchedMessage asks the carrier whether the field's service owns
                    // its transactions.
                    fetcherErrorResponse.ifPresent(l -> {
                        refOf(GlobalUnitKind.CLIENT_EXCEPTION).ifPresent(ce -> declared(l, ce));
                        ownedConnections.ifPresent(t -> declared(l, t));
                    });
                    runtime.ifPresent(r -> {
                        pinned.ifPresent(p -> declared(r, p));
                        source.ifPresent(x -> declared(r, x));
                        connectionKey.ifPresent(ck -> declared(r, ck));
                        fetcherErrorLog.ifPresent(l -> declared(r, l));
                        fetcherErrorResponse.ifPresent(l -> declared(r, l));
                        batchSizeLimit.ifPresent(l -> declared(r, l));
                        vouchedValueLimit.ifPresent(l -> declared(r, l));
                        // The limits on the keys a lookup is given, in a build with that lookup.
                        refOf(GlobalUnitKind.REPRESENTATION_LIMIT).ifPresent(l -> declared(r, l));
                        refOf(GlobalUnitKind.NODE_ID_LIMIT).ifPresent(l -> declared(r, l));
                        refOf(GlobalUnitKind.CONNECTION_INSTRUMENTATION).ifPresent(i -> declared(r, i));
                    });
                    ownedConnections.ifPresent(t -> {
                        runtime.ifPresent(r -> declared(t, r));
                        pinned.ifPresent(p -> declared(t, p));
                        // The carrier is keyed by the connection key and hands it down.
                        connectionKey.ifPresent(ck -> declared(t, ck));
                        source.ifPresent(x -> declared(t, x));
                        keyNotPermitted.ifPresent(x -> declared(t, x));
                        acquisitionFailed.ifPresent(x -> declared(t, x));
                        // The carrier's one slot holds the request rejection.
                        requestRejected.ifPresent(x -> declared(t, x));
                        // The fan-out failure path hands its throw to the consumer's log through
                        // the router's shared guard.
                        fetcherErrorLog.ifPresent(l -> declared(t, l));
                        // The carrier asks the cap on each vouched-for set, through the router's
                        // containment, in a graph that accepts vouchers.
                        vouchedValueLimit.ifPresent(l -> declared(t, l));
                        refOf(GlobalUnitKind.ERROR_ROUTER).ifPresent(er -> declared(t, er));
                        refOf(GlobalUnitKind.TRANSACTION_PROVIDER).ifPresent(tp -> declared(t, tp));
                        // The tenant key's canonical form is the column trip's.
                        refOf(GlobalUnitKind.COLUMN_VALUES).ifPresent(cv -> declared(t, cv));
                        // The tenant refusal throws the client exception.
                        refOf(GlobalUnitKind.CLIENT_EXCEPTION).ifPresent(ce -> declared(t, ce));
                    });
                }
                case TRANSACTION_PROVIDER -> runtimeUnit("PinnedConnection")
                    .ifPresent(p -> declared(units.get(0), p));
                case CONNECTION_INSTRUMENTATION -> {
                    var instrumentation = units.get(0);
                    runtimeUnit("GraphitronRuntime").ifPresent(r -> declared(instrumentation, r));
                    runtimeUnit("PinnedConnection").ifPresent(p -> declared(instrumentation, p));
                    // Lazy acquisition on every path: the instrumentation publishes the
                    // per-operation carrier on both topologies.
                    runtimeUnit("OwnedConnections").ifPresent(t -> declared(instrumentation, t));
                    // It reads the request's source off the context, and rethrows a failed
                    // acquisition out of execute.
                    runtimeUnit("ConnectionSource").ifPresent(x -> declared(instrumentation, x));
                    runtimeUnit("AcquisitionFailedException").ifPresent(x -> declared(instrumentation, x));
                    runtimeUnit(no.sikt.graphitron.emit.VoucherRuntime.REQUEST_REJECTED)
                        .ifPresent(x -> declared(instrumentation, x));
                    runtimeUnit("FetcherErrorLog").ifPresent(l -> declared(instrumentation, l));
                    runtimeUnit("FetcherErrorResponse").ifPresent(l -> declared(instrumentation, l));
                    runtimeUnit("BatchSizeLimit").ifPresent(l -> declared(instrumentation, l));
                    // It publishes the key limits the build has.
                    refOf(GlobalUnitKind.REPRESENTATION_LIMIT).ifPresent(l -> declared(instrumentation, l));
                    refOf(GlobalUnitKind.NODE_ID_LIMIT).ifPresent(l -> declared(instrumentation, l));
                    refOf(GlobalUnitKind.TRANSACTION_PROVIDER).ifPresent(tp -> declared(instrumentation, tp));
                    // A mutation field whose transaction fails to settle is reported through the
                    // router, in every owned build.
                    refOf(GlobalUnitKind.ERROR_ROUTER).ifPresent(er -> declared(instrumentation, er));
                }
                case SCHEMA_CLASS -> {
                    var schemaClass = units.get(0);
                    refOf(GlobalUnitKind.QUERY_NODE_FETCHER).ifPresent(n -> precise(schemaClass, n));
                    refOf(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL).ifPresent(o -> precise(schemaClass, o));
                    // The connection and edge fields register through the connection classes.
                    refOf(GlobalUnitKind.CONNECTIONS).ifPresent(c -> precise(schemaClass, c));
                    // The facets and facet value fields register through the facets records.
                    refOf(GlobalUnitKind.FACETS).ifPresent(f -> precise(schemaClass, f));
                    // The voucher fields register through the voucher fetchers.
                    refOf(GlobalUnitKind.VOUCHER_FETCHERS).ifPresent(v -> precise(schemaClass, v));
                    // The generated scalars register through their store-rendered unit.
                    refOf(GlobalUnitKind.GENERATED_SCALARS).ifPresent(g -> precise(schemaClass, g));
                }
                case ENTITY_FETCHER_DISPATCH -> {
                    var dispatch = units.get(0);
                    // Each entity's select projects through its own type's unit, the entities read off the
                    // store as the emitter reads them.
                    var generated = units();
                    for (var entity : no.sikt.graphitron.emit.EntityKeyQuery.read(store)) {
                        precise(dispatch, generated.typeClass(entity.typeName()));
                    }
                    precise(dispatch, require(GlobalUnitKind.NODE_ID_ENCODER));
                    // Every build acquires through the carrier. A build without a tenant column
                    // keys its entity loaders by the connection key; a multi-tenant build's
                    // grouping reaches the context helper instead, so each is the other's
                    // over-approximation.
                    runtimeUnit("OwnedConnections").ifPresent(t -> precise(dispatch, t));
                    runtimeUnit(no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME)
                        .ifPresent(ck -> declared(dispatch, ck));
                    declared(dispatch, require(GlobalUnitKind.GRAPHITRON_CONTEXT));
                    // Only a federation @key alternative coerces through the column trip
                    // directly; a node-id-only dispatch reaches it through the encoder.
                    declared(dispatch, require(GlobalUnitKind.COLUMN_VALUES));
                    precise(dispatch, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                    // fetchEntities answers an unresolvable representation with a client
                    // error at its slot, built by the router.
                    precise(dispatch, require(GlobalUnitKind.ERROR_ROUTER));
                    precise(dispatch, require(GlobalUnitKind.CLIENT_EXCEPTION));
                    // An accepting build's dispatch decodes vouchers through the codec and rejects a
                    // failed check through the carrier.
                    refOf(GlobalUnitKind.VOUCHER_CODEC).ifPresent(c -> declared(dispatch, c));
                    refOf(GlobalUnitKind.VOUCHER_REJECTED_EXCEPTION).ifPresent(c -> declared(dispatch, c));
                    // fetchEntities admits its representations through the key limits first.
                    precise(dispatch, require(GlobalUnitKind.KEY_LIMITS));
                }
                case QUERY_NODE_FETCHER -> {
                    var nodeFetcher = units.get(0);
                    // Each served node's select projects through its own type's unit, the nodes read off
                    // the store as the emitter reads them.
                    var generated = new GeneratedUnits(nodeFetcher.packageName().substring(0,
                        nodeFetcher.packageName().lastIndexOf('.')));
                    for (var node : no.sikt.graphitron.emit.NodeQuery.read(store)) {
                        precise(nodeFetcher, generated.typeClass(node.typeName()));
                    }
                    precise(nodeFetcher, require(GlobalUnitKind.NODE_ID_ENCODER));
                    // The judgement of an id refuses a malformed one with the client error.
                    precise(nodeFetcher, require(GlobalUnitKind.CLIENT_EXCEPTION));
                    // Each node type's loader is built with the router's options, and a list slot's
                    // failure is answered through it.
                    precise(nodeFetcher, require(GlobalUnitKind.ERROR_ROUTER));
                    // nodes admits its ids through the key limits first.
                    precise(nodeFetcher, require(GlobalUnitKind.KEY_LIMITS));
                    precise(nodeFetcher, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                    // Every node read acquires through the carrier, keyed by the connection key.
                    runtimeUnit("OwnedConnections").ifPresent(t -> precise(nodeFetcher, t));
                    runtimeUnit(no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME)
                        .ifPresent(ck -> precise(nodeFetcher, ck));
                }
                case FACADE -> {
                    var facade = units.get(0);
                    precise(facade, require(GlobalUnitKind.SCHEMA_CLASS));
                    precise(facade, require(GlobalUnitKind.GRAPHITRON_CONTEXT));
                    // No instrumentation edge: the owned factory writes only name-keyed
                    // contextArguments and the singleton, so the facade references the runtime
                    // (Graphitron.runtime(...)) but never the instrumentation class.
                    runtimeUnit("GraphitronRuntime").ifPresent(r -> precise(facade, r));
                    // The owned factory takes the request's connection source first.
                    runtimeUnit("ConnectionSource").ifPresent(x -> precise(facade, x));
                    // acquisitionFailure reads the cause chain through the carrier's static.
                    runtimeUnit("OwnedConnections").ifPresent(t -> precise(facade, t));
                    // afterCommit registers on the provider a context's transactions run through.
                    precise(facade, require(GlobalUnitKind.TRANSACTION_PROVIDER));
                    // A federated @oneOf build's schemaSdl prints through the helper.
                    refOf(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL).ifPresent(o -> precise(facade, o));
                }
                case DEV_EXECUTOR -> {
                    var devExecutor = units.get(0);
                    precise(devExecutor, require(GlobalUnitKind.FACADE));
                    runtimeUnit("GraphitronRuntime").ifPresent(r -> precise(devExecutor, r));
                    // It builds the request's source (a lease of the given connection, or the
                    // consumer's), keyed by the connection key, and unwraps a failed acquisition.
                    runtimeUnit("ConnectionSource").ifPresent(x -> precise(devExecutor, x));
                    runtimeUnit("Lease").ifPresent(x -> precise(devExecutor, x));
                    runtimeUnit(no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME)
                        .ifPresent(x -> precise(devExecutor, x));
                    runtimeUnit("AcquisitionFailedException").ifPresent(x -> precise(devExecutor, x));
                    refOf(GlobalUnitKind.CONNECTION_INSTRUMENTATION).ifPresent(i -> precise(devExecutor, i));
                    refOf(GlobalUnitKind.TRANSACTION_PROVIDER).ifPresent(tp -> precise(devExecutor, tp));
                }
            }
        }

        // --------------------------------------------------------------------------------------
        // Conditions: the rows carry the decode/context facts.
        // --------------------------------------------------------------------------------------

        private void addConditionEdges() {
            for (var row : plan.conditions().rows()) {
                UnitRef glue = row.glue().owner();
                // A reached column's EXISTS names its hop tables through the alias scaffold; frozen,
                // so declaring it for every glue unit is a pruning-harmless superset.
                declared(glue, require(GlobalUnitKind.TABLE_ALIASES));
                // An ID filter coerces its wire value through the column trip's bounded coercion;
                // frozen too, so declaring it for every glue unit costs no recompile.
                declared(glue, require(GlobalUnitKind.COLUMN_VALUES));
                if (row.decodesNodeId()) {
                    precise(glue, require(GlobalUnitKind.NODE_ID_ENCODER));
                    precise(glue, require(GlobalUnitKind.CLIENT_EXCEPTION));
                }
                if (row.readsRequestContext()) {
                    precise(glue, require(GlobalUnitKind.GRAPHITRON_CONTEXT));
                }
                // A session read goes through the connection runtime's guarded handle accessors,
                // which live on the same OwnedConnections carrier the request context reaches.
                if (row.readsSession()) {
                    runtimeUnit("OwnedConnections").ifPresent(t -> precise(glue, t));
                }
            }
        }

        // --------------------------------------------------------------------------------------
        // Projections: callees and glue calls ride the contributions; no ancestry recovery.
        // --------------------------------------------------------------------------------------

        private void addProjectionEdges() {
            for (ProjectionCommand row : plan.projections().rows()) {
                UnitRef unit = row.unit();
                declared(unit, require(GlobalUnitKind.CLIENT_EXCEPTION));
                declared(unit, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                declared(unit, require(GlobalUnitKind.TABLE_ALIASES));
                // An inline lookup's VALUES rows coerce its key values through the column trip's
                // bounded coercion; frozen, so the edge costs no recompile.
                declared(unit, require(GlobalUnitKind.COLUMN_VALUES));
                for (Contribution contribution : row.contributions()) {
                    switch (contribution) {
                        case Contribution.Call call -> {
                            precise(unit, call.callee());
                            switch (call.wrap()) {
                                case CallWrap.Multiset multiset -> {
                                    if (multiset.filter() != null) {
                                        precise(unit, multiset.filter().method().owner());
                                    }
                                }
                                case CallWrap.LookupMultiset lookup -> {
                                    if (lookup.filter() != null) {
                                        precise(unit, lookup.filter().method().owner());
                                    }
                                }
                                case CallWrap.Splice ignored -> { }
                                case CallWrap.PivotMultiset ignored -> { }
                            }
                        }
                        // Project terms build from this unit's own table context; the one
                        // external arm (SelectTerm.HelperCall, the @externalField helper class)
                        // contributes no edge, like the service MethodRef.
                        case Contribution.Project ignored -> { }
                    }
                }
            }
            // The units the store emits read the same scaffolds, and call the units of the children
            // they read inline.
            var flip = plan.projections().flip();
            if (!flip.units().isEmpty()) {
                var units = units();
                for (String type : flip.units().keySet()) {
                    UnitRef unit = units.typeClass(type);
                    declared(unit, require(GlobalUnitKind.CLIENT_EXCEPTION));
                    declared(unit, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                    declared(unit, require(GlobalUnitKind.TABLE_ALIASES));
                    declared(unit, require(GlobalUnitKind.COLUMN_VALUES));
                    flip.calls(type).forEach(callee -> precise(unit, units.typeClass(callee)));
                    // A list it reads inline orders by its order's method, over the carrier it returns.
                    for (var order : flip.orders(type)) {
                        precise(unit, units.orders(order.table()));
                        precise(unit, units.ordered());
                    }
                }
                // A nesting fetcher the store emits reads each occurrence's absence under the constant its
                // unit declares, from the fetchers class of the type declaring the field.
                var nestings = no.sikt.graphitron.emit.NestingFetchers.of(
                    no.sikt.graphitron.emit.ProjectionQuery.read(store), flip::flips, flip.constructs());
                for (var field : nestings.fields()) {
                    UnitRef owner = fetchersByTypeName.get(field.typeName());
                    for (var occurrence : field.occurrences()) {
                        if (occurrence.absent() && owner != null) {
                            precise(owner, units.typeClass(occurrence.unitType()));
                        }
                    }
                }
            }
        }

        // --------------------------------------------------------------------------------------
        // Launchers: the rows' source, WHERE and result slots carry the refs.
        // --------------------------------------------------------------------------------------

        private void addLauncherEdges() {
            for (LauncherCommand row : plan.launchers().rows()) {
                UnitRef owner = row.unit().owner();
                addSourceEdges(owner, row.source());
                if (row.where() != null) {
                    precise(owner, row.where().method().owner());
                }
                switch (row.result()) {
                    case ResultShape.SingleRecord single -> { }
                    case ResultShape.RecordList list -> addOrderingEdges(owner, list.ordering());
                    case ResultShape.Connection connection -> {
                        addOrderingEdges(owner, connection.ordering());
                        precise(owner, connection.helper());
                        refOf(GlobalUnitKind.CONNECTIONS).ifPresent(c -> precise(owner, c));
                        if (connection.facets() != null) {
                            // The facets closure builds the type's facets record.
                            refOf(GlobalUnitKind.FACETS).ifPresent(f -> precise(owner, f));
                            precise(owner, connection.facets().base().method().owner());
                            connection.facets().facets().forEach(entry ->
                                precise(owner, entry.condition().method().owner()));
                        }
                    }
                }
            }
        }

        /**
         * The roots the store reads whole, which launch through no row: the parent's fetchers class
         * calls its type's projection unit, its condition's glue unit, the {@code OrderByResult} carrier
         * where a choice orders it, for a connection the helper and the connection classes, and for a
         * lookup whose keys carry a node id the encoder that decodes it, and for a list or a connection's
         * page in its default order the orders unit holding that order's method and the carrier it returns. A lookup's key rows coerce
         * through {@code ColumnValues} and refuse an id with the client exception, both frozen
         * scaffolds every fetchers class already reaches.
         */
        private void addRootReadEdges() {
            for (var root : plan.launchers().rootReads()) {
                UnitRef owner = fetchersByTypeName.get(root.parentType());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the root read " + root.coordinate()
                        + " has no fetchers class for its parent type " + root.parentType());
                }
                // The names the body is rendered with, by the formulas the body's own names come from.
                var units = new GeneratedUnits(owner.packageName().substring(0,
                    owner.packageName().length() - GeneratedUnits.SUB_FETCHERS.length() - 1));
                precise(owner, units.typeClass(root.returnType()));
                if (root.condition() != null) {
                    precise(owner, units.conditions(root.parentType()));
                }
                declared(owner, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                if (root.pageSize() != null) {
                    precise(owner, require(GlobalUnitKind.CONNECTION_HELPER));
                    refOf(GlobalUnitKind.CONNECTIONS).ifPresent(c -> precise(owner, c));
                    if (root.faceted()) {
                        // The facets closure builds the type's facets record.
                        refOf(GlobalUnitKind.FACETS).ifPresent(f -> precise(owner, f));
                    }
                }
                // A list or a page in an order of its own picks it by its dispatch, calling each order's method
                // and ordering by the carrier it returns.
                if (no.sikt.graphitron.emit.RootReadEmitter.callsOrderMethod(root)) {
                    for (var order : root.dispatch().orders()) {
                        precise(owner, units.orders(order.table()));
                    }
                    precise(owner, units.ordered());
                }
                if (no.sikt.graphitron.emit.RootReadEmitter.decodesNodeId(root)) {
                    precise(owner, require(GlobalUnitKind.NODE_ID_ENCODER));
                }
            }
        }

        /**
         * The inserts the store renders, which launch through no row: the parent's fetchers class
         * projects the rows written through the projection unit of each type it lifts them onto, and
         * encodes a node id through the encoder, which also decodes one an input carries; a payload's
         * fields are its own fetchers class's ({@link #addHandedChildEdges}). The selection occurrences
         * are a frozen scaffold every fetchers class already reaches.
         */
        private void addInsertEdges() {
            for (var row : no.sikt.graphitron.emit.InsertQuery.read(store)) {
                UnitRef owner = fetchersByTypeName.get(row.typeName());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the insert " + row.coordinate()
                        + " has no fetchers class for its parent type " + row.typeName());
                }
                var units = new GeneratedUnits(owner.packageName().substring(0,
                    owner.packageName().length() - GeneratedUnits.SUB_FETCHERS.length() - 1));
                declared(owner, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                // A node id an input carries is decoded through the encoder: declared, not traced per member.
                refOf(GlobalUnitKind.NODE_ID_ENCODER).ifPresent(encoder -> declared(owner, encoder));
                switch (row.answer()) {
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Records records -> {
                        precise(owner, units.typeClass(records.load().page().returnType()));
                        if (records.load().page().selection() instanceof no.sikt.graphitron.emit.PageValues.Participants told) {
                            told.told().participantTypes().forEach(type -> precise(owner, units.typeClass(type)));
                        }
                    }
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Ids ids ->
                        precise(owner, require(GlobalUnitKind.NODE_ID_ENCODER));
                    // The payload's fields read the records written in the payload's own fetchers class.
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Payload payload -> { }
                }
            }
        }

        /**
         * The deletes the store renders, which launch through no row: the parent's fetchers class
         * encodes the node ids of the rows deleted through the encoder, which also decodes one an input
         * carries, and throws the miss exception under failOnMissing; a payload's fields are its own
         * fetchers class's ({@link #addHandedChildEdges}).
         */
        private void addDeleteEdges() {
            for (var row : no.sikt.graphitron.emit.DeleteQuery.read(store)) {
                UnitRef owner = fetchersByTypeName.get(row.typeName());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the delete " + row.coordinate()
                        + " has no fetchers class for its parent type " + row.typeName());
                }
                refOf(GlobalUnitKind.NODE_ID_ENCODER).ifPresent(encoder -> declared(owner, encoder));
                precise(owner, require(GlobalUnitKind.NODE_ID_ENCODER));
                if (row.onMiss().filter(m -> m == no.sikt.graphitron.emit.DeleteQuery.OnMiss.FAIL).isPresent()) {
                    precise(owner, require(GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION));
                }
            }
        }

        /**
         * The updates the store renders, which launch through no row, read as the inserts are: the
         * parent's fetchers class projects the rows written through the projection unit of each type it
         * lifts them onto, encodes a node id through the encoder, which also decodes one an input
         * carries, and throws the miss exception where a list into a payload fails on a miss; a payload's
         * fields are its own fetchers class's ({@link #addHandedChildEdges}).
         */
        private void addUpdateEdges() {
            for (var row : no.sikt.graphitron.emit.UpdateQuery.read(store)) {
                UnitRef owner = fetchersByTypeName.get(row.typeName());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the update " + row.coordinate()
                        + " has no fetchers class for its parent type " + row.typeName());
                }
                var units = new GeneratedUnits(owner.packageName().substring(0,
                    owner.packageName().length() - GeneratedUnits.SUB_FETCHERS.length() - 1));
                declared(owner, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                refOf(GlobalUnitKind.NODE_ID_ENCODER).ifPresent(encoder -> declared(owner, encoder));
                if (row.onMiss() == no.sikt.graphitron.emit.UpdateQuery.OnMiss.FAIL_COUNTING_MISSES) {
                    precise(owner, require(GlobalUnitKind.ZERO_ROWS_MATCHED_EXCEPTION));
                }
                switch (row.answer()) {
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Records records -> {
                        precise(owner, units.typeClass(records.load().page().returnType()));
                        if (records.load().page().selection() instanceof no.sikt.graphitron.emit.PageValues.Participants told) {
                            told.told().participantTypes().forEach(type -> precise(owner, units.typeClass(type)));
                        }
                    }
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Ids ids ->
                        precise(owner, require(GlobalUnitKind.NODE_ID_ENCODER));
                    // The payload's fields read the records written in the payload's own fetchers class.
                    case no.sikt.graphitron.emit.InsertQuery.Answer.Payload payload -> { }
                }
            }
        }

        /**
         * The objects a producer hands its records to, whose fields the store renders in the object's own
         * fetchers class: an id field encodes through the encoder; an errors field reads the outcome and
         * references no unit.
         */
        private void addHandedChildEdges() {
            var rows = no.sikt.graphitron.emit.HandedChildQuery.read(store);
            for (var occurrence : rows.occurrences()) {
                UnitRef owner = fetchersByTypeName.get(occurrence.typeName());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the handed child " + occurrence.coordinate()
                        + " has no fetchers class for its type " + occurrence.typeName());
                }
                switch (occurrence.read()) {
                    case no.sikt.graphitron.emit.HandedChildQuery.Read.Id id ->
                        precise(owner, require(GlobalUnitKind.NODE_ID_ENCODER));
                    case no.sikt.graphitron.emit.HandedChildQuery.Read.Errors errors -> { }
                }
            }
        }

        /** An {@code @error} type's fetchers class encodes, through the encoder, an id its error's getter answers the key of. */
        private void addErrorFieldEdges() {
            var errorFields = no.sikt.graphitron.emit.ErrorFieldQuery.read(store);
            for (var row : plan.typeUnits().errorFetchers()) {
                var fields = errorFields.byType().getOrDefault(row.typeName(), List.of());
                if (fields.stream().anyMatch(f -> f.value() instanceof no.sikt.graphitron.emit.ErrorFieldQuery.Value.Id)) {
                    precise(row.unit(), require(GlobalUnitKind.NODE_ID_ENCODER));
                }
            }
        }

        /**
         * The children the store loads, which launch through no row: the parent's fetchers class projects
         * the rows through the projection unit of each type its read selects, filters by its condition
         * class where the read has a condition, picks its order by its dispatch where it states one, and
         * builds a connection's page through the helper and the connections class. The selection
         * occurrences are a scaffold every fetchers class already reaches.
         */
        private void addChildLoadEdges() {
            for (var load : no.sikt.graphitron.emit.ChildLoadQuery.read(store).byOccurrence().values()) {
                var page = load.page();
                UnitRef owner = fetchersByTypeName.get(page.parentType());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the child load " + load.coordinate()
                        + " has no fetchers class for its parent type " + page.parentType());
                }
                var units = new GeneratedUnits(owner.packageName().substring(0,
                    owner.packageName().length() - GeneratedUnits.SUB_FETCHERS.length() - 1));
                page.selection().projectedTypes().forEach(type -> precise(owner, units.typeClass(type)));
                if (page.condition() != null) {
                    precise(owner, units.conditions(page.parentType()));
                }
                declared(owner, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                if (page.dispatch() != null) {
                    for (var order : page.dispatch().orders()) {
                        precise(owner, units.orders(order.table()));
                    }
                    precise(owner, units.ordered());
                }
                if (load.shape() == no.sikt.graphitron.emit.ChildLoadQuery.Shape.CONNECTION) {
                    precise(owner, require(GlobalUnitKind.CONNECTION_HELPER));
                    refOf(GlobalUnitKind.CONNECTIONS).ifPresent(c -> precise(owner, c));
                }
            }
        }

        /**
         * The roots over participants on tables of their own the store reads whole, which launch through
         * no row: the root's fetchers class projects each participant through its type's projection
         * unit, filters a participant by its condition class where the store states a condition, and
         * builds a connection's page through the helper and the connections class. The selection
         * occurrences are a scaffold every fetchers class already reaches.
         */
        private void addParticipantRootEdges() {
            for (var result : plan.rootReads().values()) {
                if (!(result instanceof no.sikt.graphitron.emit.RootQuery.MultiTable root)) {
                    continue;
                }
                UnitRef owner = fetchersByTypeName.get(root.parentType());
                if (owner == null || !owner.packageName().endsWith("." + GeneratedUnits.SUB_FETCHERS)) {
                    throw new IllegalStateException("the root over participants " + root.coordinate()
                        + " has no fetchers class for its type " + root.parentType());
                }
                var units = new GeneratedUnits(owner.packageName().substring(0,
                    owner.packageName().length() - GeneratedUnits.SUB_FETCHERS.length() - 1));
                root.typed().forEach(typed -> precise(owner, units.typeClass(typed.typeName())));
                if (root.branches().stream().anyMatch(branch -> branch.condition() != null)) {
                    precise(owner, units.conditions(root.parentType()));
                }
                declared(owner, require(GlobalUnitKind.SELECTION_OCCURRENCES));
                if (root.pageSize() != null) {
                    precise(owner, require(GlobalUnitKind.CONNECTION_HELPER));
                    refOf(GlobalUnitKind.CONNECTIONS).ifPresent(c -> precise(owner, c));
                }
            }
        }

        /**
         * The source arms' projection refs, total over {@link LaunchSource}.
         */
        private void addSourceEdges(UnitRef owner, LaunchSource source) {
            switch (source) {
                case LaunchSource.AnchorTable anchor -> precise(owner, anchor.projection());
                case LaunchSource.CorrelatedChain chain -> precise(owner, chain.projection());
                case LaunchSource.PivotAggregate pivot -> precise(owner, pivot.projection());
                case LaunchSource.DiscriminatedCorrelatedChain chain ->
                    addDiscriminatedEdges(owner, chain.discriminated());
                case LaunchSource.DiscriminatedTable discriminated ->
                    addDiscriminatedEdges(owner, discriminated);
            }
        }

        private void addDiscriminatedEdges(UnitRef owner, LaunchSource.DiscriminatedTable discriminated) {
            for (var branch : discriminated.branches()) {
                switch (branch) {
                    case LaunchSource.DiscriminatedTable.Branch.SingleTable single ->
                        precise(owner, single.projection());
                    // A joined-table participant contributes detail columns, not a projection call.
                    case LaunchSource.DiscriminatedTable.Branch.JoinedDetail ignored -> { }
                }
            }
        }

        private void addOrderingEdges(UnitRef owner, Ordering ordering) {
            switch (ordering) {
                case null -> { }
                case Ordering.Columns ignored -> { }
                case Ordering.Helper helper -> {
                    // The helper method lives on the owner itself (a dropped self-edge); the
                    // OrderByResult carrier is the cross-unit read.
                    precise(owner, helper.method().owner());
                    precise(owner, helper.resultType());
                }
            }
        }

        // --------------------------------------------------------------------------------------
        // The fetcher edge relation: declared families, targets ride the rows.
        // --------------------------------------------------------------------------------------

        private void addFetcherEdgeRows() {
            for (var row : plan.fetcherEdges().rows()) {
                for (UnitRef target : row.targets()) {
                    declared(row.owner(), target);
                }
            }
        }

        // --------------------------------------------------------------------------------------
        // Leaf-derived NodeIdEncoder edges (see the class javadoc's edge policy).
        // --------------------------------------------------------------------------------------

        private void addEncoderLeafEdges() {
            for (var type : schema.types().values()) {
                for (var field : schema.fieldsOf(type.name())) {
                    addEncoderLeafEdges(field);
                }
            }
        }

        private void addEncoderLeafEdges(GraphitronField field) {
            if (field instanceof ChildField.NestingField nesting) {
                for (var nested : nesting.nestedFields()) {
                    addEncoderLeafEdges(nested);
                }
            }
            switch (field) {
                // Read-side encodes: the bound column fetcher encodes, precisely.
                case ChildField.SingleRecordIdField f -> encoderEdge(f.parentTypeName(), false);
                case ChildField.ColumnBackedField f -> {
                    if (f.compaction() instanceof CallSiteCompaction.NodeIdEncodeKeys) {
                        encoderEdge(f.parentTypeName(), false);
                    }
                }
                case ChildField.ColumnBackedReferenceField f -> {
                    if (f.compaction() instanceof CallSiteCompaction.NodeIdEncodeKeys) {
                        encoderEdge(f.parentTypeName(), false);
                    }
                }
                default -> { }
            }
        }

        private void encoderEdge(String parentTypeName, boolean declaredSuperset) {
            UnitRef fetchers = fetchersByTypeName.get(parentTypeName);
            if (fetchers == null) {
                return;
            }
            UnitRef encoder = require(GlobalUnitKind.NODE_ID_ENCODER);
            if (declaredSuperset) {
                declared(fetchers, encoder);
            } else {
                precise(fetchers, encoder);
            }
        }

        // --------------------------------------------------------------------------------------
        // Leaf-derived enum schema-shape edges (see the class javadoc's edge policy).
        // --------------------------------------------------------------------------------------

        private void addEnumHelperLeafEdges() {
            for (var type : schema.types().values()) {
                for (var field : schema.fieldsOf(type.name())) {
                    addEnumHelperLeafEdges(field);
                }
            }
        }

        private void addEnumHelperLeafEdges(GraphitronField field) {
            if (field instanceof ChildField.NestingField nesting) {
                for (var nested : nesting.nestedFields()) {
                    addEnumHelperLeafEdges(nested);
                }
            }
            var compaction = switch (field) {
                case ChildField.ColumnBackedField f -> f.compaction();
                case ChildField.ColumnBackedReferenceField f -> f.compaction();
                case ChildField.RecordReadField f -> f.compaction();
                default -> null;
            };
            if (compaction instanceof CallSiteCompaction.EnumKnownOrNull wrap) {
                // A nested field's parent is the nesting type, whose fetchers host the dual-shape
                // read; the encoder edge reads its source the same way.
                UnitRef fetchers = fetchersByTypeName.get(field.parentTypeName());
                if (fetchers == null) {
                    return;
                }
                // Looked up among the classes written, never minted again.
                String host = wrap.helper().hostSimpleName();
                UnitRef shape = schemaShapeBySimpleName.get(host);
                if (shape == null) {
                    throw new IllegalStateException("field " + field.qualifiedName() + " wraps its read in "
                        + host + ", which the run writes no schema class for; every published enum"
                        + " has one");
                }
                precise(fetchers, shape);
            }
        }

        // --------------------------------------------------------------------------------------
        // The blanket: the declared over-approximation, expressed over the plan's rows.
        // --------------------------------------------------------------------------------------

        private void addPolymorphicConnectionEdges(GraphitronField field, UnitRef connections) {
            if (field instanceof ChildField.NestingField nesting) {
                for (var nested : nesting.nestedFields()) {
                    addPolymorphicConnectionEdges(nested, connections);
                }
            }
            if (isPolymorphicConnection(field)) {
                UnitRef fetchers = fetchersByTypeName.get(field.parentTypeName());
                if (fetchers != null) {
                    precise(fetchers, connections);
                }
            }
        }

        private static boolean isPolymorphicConnection(GraphitronField field) {
            var returnType = switch (field) {
                case ChildField.InterfaceField f -> f.returnType();
                case ChildField.UnionField f -> f.returnType();
                case ChildField.BatchedInterfaceField f -> f.returnType();
                case ChildField.BatchedUnionField f -> f.returnType();
                default -> null;
            };
            return returnType != null
                && returnType.wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection;
        }

        private void addBlanketEdges() {
            UnitRef schemaClass = require(GlobalUnitKind.SCHEMA_CLASS);
            UnitRef context = require(GlobalUnitKind.GRAPHITRON_CONTEXT);
            UnitRef lightFetcher = require(GlobalUnitKind.LIGHT_FETCHER);
            Set<UnitRef> frozen = frozenScaffoldUnits(plan, fixedRuntime);
            // A write graphitron runs commits through the carrier as soon as it is done, from
            // whichever fetchers unit holds the writing field: declared, not traced per write.
            var ownedConnections = runtimeUnit("OwnedConnections");
            for (UnitRef fetchers : plan.typeUnits().fetchersUnits()) {
                for (UnitRef scaffold : frozen) {
                    declared(fetchers, scaffold);
                }
                declared(fetchers, context);
                ownedConnections.ifPresent(carrier -> declared(fetchers, carrier));
                declared(schemaClass, fetchers);
            }
            // A call taking a generated scalar's component decodes the value through the generated
            // scalars' decoders, in the call's fetchers unit. Declared: which fetchers decode follows
            // the store's landings, and what a fetcher calls there, the records and decoders, is the
            // same for every schema declaring one.
            refOf(GlobalUnitKind.GENERATED_SCALARS).ifPresent(generated -> {
                for (UnitRef fetchers : plan.typeUnits().fetchersUnits()) {
                    declared(fetchers, generated);
                }
            });
            // A polymorphic connection field's fetcher builds the field's connection class with no
            // launcher row behind it, so the edge is the leaf's.
            refOf(GlobalUnitKind.CONNECTIONS).ifPresent(connections -> {
                for (var type : schema.types().values()) {
                    for (var field : schema.fieldsOf(type.name())) {
                        addPolymorphicConnectionEdges(field, connections);
                    }
                }
            });
            for (var shape : schemaShapes) {
                declared(schemaClass, shape.ref());
                declared(shape.ref(), lightFetcher);
                if (shape.registersFetchers()) {
                    UnitRef own = fetchersBySimpleName.get(shape.typeName() + GeneratedUnits.FETCHERS_SUFFIX);
                    if (own != null) {
                        declared(shape.ref(), own);
                    }
                    // The page info's fields are registered to read the shared generated PageInfo.
                    if (schema.type(shape.typeName()) instanceof no.sikt.graphitron.rewrite.model.GraphitronType.PageInfoType pageInfo
                            && !pageInfo.declaredSpecFields().isEmpty()) {
                        precise(shape.ref(), require(GlobalUnitKind.PAGE_INFO));
                    }
                }
            }
        }
    }
}

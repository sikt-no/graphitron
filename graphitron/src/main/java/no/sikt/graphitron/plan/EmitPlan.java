package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.model.read.StoreHandle;

import no.sikt.graphitron.rewrite.GraphitronSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The emit decisions of one generation run, produced eagerly by the core before any rendering.
 * Commands are a derived artifact of this step, never stored on {@link GraphitronSchema}: the
 * fact store carries what the schema means, the plan carries what this run emits.
 *
 * <p>The plan holds the global command relation (one {@link GlobalCommand} row per global emit
 * family, keyed by {@link GlobalUnitKind}, each naming the exact units it commits), the
 * condition command relation ({@link ConditionRelation}: one row per covered
 * {@code (coordinate, resolvedTable)} key, with the committed subset this run renders glue for), the
 * launcher command relation ({@link LauncherRelation}: one row per migrated root SELECT
 * coordinate, produced after conditions for the same reason, its WHERE slot is a glue ref), the
 * fetcher edge relation ({@link FetcherEdgeRelation}: one row per covered non-launcher
 * coordinate whose emitted fetcher methods reference other generated units, produced after
 * conditions because a polymorphic root's glue targets are derived from the condition rows),
 * the type-keyed command relation ({@link TypeUnitRelation}: one row per per-type unit, the
 * generator families' membership loops replaced kind by kind), and the store's verdict on each root
 * read ({@link RootQuery}), read once and handed to the launchers and to the frame reader.
 * The shell folds over the rows and renders; membership decisions that used to sit in the shell
 * (the federation {@code @oneOf} gate) are made here. The schema-level inputs arrive as facts landed once by the
 * builder ({@code Bundle.federationLink()}, {@code Bundle.usesOneOf()}), not re-derived.
 */
public record EmitPlan(List<GlobalCommand> globals, ConditionRelation conditions,
                       LauncherRelation launchers,
                       FetcherEdgeRelation fetcherEdges, TypeUnitRelation typeUnits,
                       Map<String, RootQuery.Result> rootReads) {

    public EmitPlan {
        globals = List.copyOf(globals);
        long distinctKinds = globals.stream().map(GlobalCommand::kind).distinct().count();
        if (distinctKinds != globals.size()) {
            throw new IllegalArgumentException("the global command relation is keyed by unit kind; a kind appeared twice");
        }
        if (conditions == null) {
            throw new IllegalArgumentException("the plan carries the condition relation; an empty relation is a value, not null");
        }
        if (launchers == null) {
            throw new IllegalArgumentException("the plan carries the launcher relation; an empty relation is a value, not null");
        }
        if (fetcherEdges == null) {
            throw new IllegalArgumentException("the plan carries the fetcher edge relation; an empty relation is a value, not null");
        }
        if (typeUnits == null) {
            throw new IllegalArgumentException("the plan carries the type-unit relation; an empty relation is a value, not null");
        }
        rootReads = Map.copyOf(rootReads);
    }

    /**
     * Produces the plan for one run. {@code federationLink} and {@code usesOneOf} are the
     * bundle's schema-level facts; {@code outputPackage} anchors every unit name. {@code store} is the open handle each planner
     * reads its own facts through, which arrive from the fact store rather than from the walk, and
     * {@link #produceWithoutStore} is the arm for a caller that has none.
     *
     * <p>A planner's query is its own. What one needs is its business, so this method hands the
     * handle down rather than reading on anyone's behalf, and a second planner wanting the same
     * rows writes its own query rather than borrowing one. A derivation two of them would share is
     * a fact missing from the model rather than a helper missing from this package, and pushing it
     * down is the fix: {@code graphitron_argument_reachable_input} is that move, and the query
     * over it is four lines in the planner that wanted it.
     *
     * <p>A command relation is the result and holds no handle: {@link TypeUnitRelation} and its
     * siblings are immutable data a caller reads, never a thing that asks the store something.
     *
     * <p>The handle is the direction of travel: each planner that converts stops reading the
     * classified schema and starts reading what the store states, which is a change here and in
     * that planner rather than a change to how the plan is called.
     */
    public static EmitPlan produce(GraphitronSchema schema,
                                   boolean federationLink,
                                   boolean usesOneOf,
                                   String outputPackage,
                                   StoreHandle store) {
        return produce(schema, federationLink, usesOneOf, outputPackage, store,
            no.sikt.graphitron.rewrite.FetcherOwnership.NONE);
    }

    /**
     * {@link #produce(GraphitronSchema, boolean, boolean, String, StoreHandle)},
     * the fetcher-hosting rows asking {@code ownership} which fields have a fetcher: a field the store
     * owns does, whatever the classified model made of it, so its type is planned a fetchers class and
     * a registrations body.
     */
    public static EmitPlan produce(GraphitronSchema schema,
                                   boolean federationLink,
                                   boolean usesOneOf,
                                   String outputPackage,
                                   StoreHandle store,
                                   no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        return produce(schema, federationLink, usesOneOf, outputPackage, store, ownership,
            store == null ? no.sikt.graphitron.emit.ChildLoadQuery.Loads.none()
                : no.sikt.graphitron.emit.ChildLoadQuery.read(store));
    }

    /**
     * {@link #produce(GraphitronSchema, boolean, boolean, String, StoreHandle,
     * no.sikt.graphitron.rewrite.FetcherOwnership)} over {@code childLoads}, the child connections the
     * store loads, the run's one {@link no.sikt.graphitron.emit.ChildLoadQuery#read} answer, which the
     * launchers read.
     */
    public static EmitPlan produce(GraphitronSchema schema,
                                   boolean federationLink,
                                   boolean usesOneOf,
                                   String outputPackage,
                                   StoreHandle store,
                                   no.sikt.graphitron.rewrite.FetcherOwnership ownership,
                                   no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads) {
        var units = new GeneratedUnits(outputPackage);
        var globals = new ArrayList<GlobalCommand>();

        globals.add(one(GlobalUnitKind.GRAPHITRON_VALUES, units.singleton(GeneratedUnits.SUB_UTIL, "GraphitronValues")));
        globals.add(one(GlobalUnitKind.LIGHT_FETCHER, units.singleton(GeneratedUnits.SUB_UTIL, "LightFetcher")));
        globals.add(one(GlobalUnitKind.NODE_ID_ENCODER, units.singleton(GeneratedUnits.SUB_UTIL, "NodeIdEncoder")));
        globals.add(one(GlobalUnitKind.COLUMN_VALUES, units.columnValues()));
        globals.add(one(GlobalUnitKind.CONNECTION_HELPER, units.connectionHelper()));
        globals.add(one(GlobalUnitKind.PAGE_INFO, units.pageInfo()));
        // The runtime _Service.sdl helper serves only the federation build arm (the wrapped
        // `return` in GraphitronSchemaClassGenerator's two-arg build, itself inside `if
        // (federationLink)`). A non-federation schema that uses @oneOf has no _Service.sdl to
        // correct (its file arm prints the definition through SchemaPrinter already), so gating on
        // usesOneOf alone would commit a dead, uncalled helper into a non-federation consumer's util.
        if (federationLink && usesOneOf) {
            globals.add(one(GlobalUnitKind.ONE_OF_DIRECTIVE_SDL,
                units.singleton(GeneratedUnits.SUB_UTIL, "OneOfDirectiveSdl")));
        }
        globals.add(one(GlobalUnitKind.SELECTION_OCCURRENCES, units.selectionOccurrences()));
        globals.add(one(GlobalUnitKind.TABLE_ALIASES, units.tableAliases()));
        globals.add(one(GlobalUnitKind.NESTING_COORDINATES, units.nestingCoordinates()));
        globals.add(one(GlobalUnitKind.ORDER_BY_RESULT, units.orderByResult()));
        globals.add(connectionRuntime(units));
        globals.add(one(GlobalUnitKind.CONNECTION_INSTRUMENTATION,
            units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronConnectionInstrumentation")));
        globals.add(one(GlobalUnitKind.ERROR_MAPPINGS, units.errorMappings()));
        globals.add(one(GlobalUnitKind.SCHEMA_CLASS, units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronSchema")));
        globals.add(one(GlobalUnitKind.FACADE, units.rootUnit("Graphitron")));
        globals.add(one(GlobalUnitKind.DEV_EXECUTOR, units.rootUnit("GraphitronDevExecutor")));
        var conditions = ConditionCommands.produce(schema, outputPackage);
        // The store's verdict on each root read, read once and handed to the launchers here and to the
        // frame reader after the plan: a verdict that goes with the walk's root arm, so it is shared as
        // one read rather than stored.
        var rootReads = store == null ? Map.<String, RootQuery.Result>of() : RootQuery.read(store);
        var launchers = LauncherCommands.produce(schema, conditions, outputPackage, store, rootReads, childLoads);
        LauncherCommands.requireResolvedOrderingsAreLowered(launchers);
        return new EmitPlan(globals, conditions,
            launchers,
            FetcherEdgeCommands.produce(schema, conditions, outputPackage, launchers),
            typeUnits(store, schema, outputPackage, ownership),
            rootReads);
    }

    /**
     * The per-type compilation units this run plans, composed from the two planners that decide
     * them: input-record membership is a reach fact, the fetcher arms ask which types host fetchers,
     * and this method is the only place that wants both answers at once.
     */
    private static TypeUnitRelation typeUnits(StoreHandle store, GraphitronSchema schema,
                                              String outputPackage,
                                              no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        var rows = new java.util.ArrayList<no.sikt.graphitron.command.TypeUnitCommand>();
        rows.addAll(InputRecordPlanner.produce(store, schema, outputPackage));
        rows.addAll(FetchersPlanner.produce(schema, outputPackage, ownership));
        return new TypeUnitRelation(rows);
    }

    /**
     * The plan of a caller with no fact store to read: every relation the walk still produces, and
     * empty rows for those read from the store. Named for what it lacks rather than defaulted into
     * {@link #produce}, because the absence is not benign.
     */
    public static EmitPlan produceWithoutStore(GraphitronSchema schema,
                                               boolean federationLink,
                                               boolean usesOneOf,
                                               String outputPackage) {
        return produce(schema, federationLink, usesOneOf, outputPackage, null);
    }

    /** A global command committing exactly one unit. */
    private static GlobalCommand one(GlobalUnitKind kind, UnitRef unit) {
        return new GlobalCommand(kind, List.of(unit));
    }

    /**
     * The connection runtime's unit set: the three fixed units and the {@code FetcherErrorLog},
     * {@code FetcherErrorResponse} and {@code BatchSizeLimit} interfaces (unconditional; only the
     * log's surface varies with the tenant key), the connection contract in every build
     * ({@code ConnectionSource}, {@code Lease}, {@code KeyNotPermitted}, the
     * {@code AcquisitionFailedException} any other throwing source becomes, the sealed
     * {@code RequestRejectedException} it is an arm of, and the ready-made {@code ConnectionSources}),
     * plus the {@code ConnectionKey} the carrier is keyed by in every build.
     * The set is the same in every build; the {@code VouchedValueLimit} hook of a graph that accepts
     * vouchers is the fixed runtime's ({@link no.sikt.graphitron.command.GlobalUnitKind#VOUCHED_VALUE_LIMIT}).
     */
    private static GlobalCommand connectionRuntime(GeneratedUnits units) {
        var refs = new ArrayList<UnitRef>();
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "PinnedConnection"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronRuntime"));
        refs.add(units.ownedConnections());
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA,
            no.sikt.graphitron.emit.ConnectionKeyShape.CLASS_NAME));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "FetcherErrorLog"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "FetcherErrorResponse"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "BatchSizeLimit"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "ConnectionSource"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "Lease"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "KeyNotPermitted"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "AcquisitionFailedException"));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, no.sikt.graphitron.emit.VoucherRuntime.REQUEST_REJECTED));
        refs.add(units.singleton(GeneratedUnits.SUB_SCHEMA, "ConnectionSources"));
        return new GlobalCommand(GlobalUnitKind.CONNECTION_RUNTIME, refs);
    }
}

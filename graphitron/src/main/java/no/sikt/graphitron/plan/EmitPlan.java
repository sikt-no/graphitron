package no.sikt.graphitron.plan;

import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.command.KeyProjectionRelation;
import no.sikt.graphitron.command.LaunchSource;
import no.sikt.graphitron.command.GlobalUnitKind;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.emit.ConnectionQuery;
import no.sikt.graphitron.emit.ErrorChannelRelation;
import no.sikt.graphitron.emit.FrameQuery;
import no.sikt.graphitron.emit.OutboxQuery;
import no.sikt.graphitron.emit.LiftQuery;
import no.sikt.graphitron.emit.RootQuery;
import no.sikt.graphitron.emit.RoutineWriteQuery;
import no.sikt.graphitron.model.read.StoreHandle;

import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.model.derive.ResolvedKeyProjections;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.emit.SessionIdentityRows;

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
 * {@code (coordinate, resolvedTable)} key, with the committed subset this run renders glue for),
 * the projection command relation ({@link ProjectionRelation}: one row per projection unit,
 * produced after conditions because projection rows reference glue by condition row), and the
 * launcher command relation ({@link LauncherRelation}: one row per migrated root SELECT
 * coordinate, produced after conditions for the same reason, its WHERE slot is a glue ref), the
 * fetcher edge relation ({@link FetcherEdgeRelation}: one row per covered non-launcher
 * coordinate whose emitted fetcher methods reference other generated units, produced after
 * conditions because a polymorphic root's glue targets are derived from the condition rows),
 * the type-keyed command relation ({@link TypeUnitRelation}: one row per per-type unit, the
 * generator families' membership loops replaced kind by kind), the routine-write rows
 * ({@link RoutineWriteQuery}: the routine-write emitter's own query, read once per run with each
 * write's frame and connection beside it and carried here so the reachability check below and the
 * emission read one answer), and the key-projection relation
 * ({@link no.sikt.graphitron.command.KeyProjectionRelation}: one row per {@code argMapping} binding
 * that decodes a node id and projects one of its key columns), and the store's verdict on each root
 * read ({@link RootQuery}), read once and handed to the launchers and to the frame reader.
 * The shell folds over the rows and renders; membership decisions that used to sit in the shell
 * (the federation {@code @oneOf} gate) or inside a generator's early return (entity dispatch on a
 * schema without entities, the node fetcher on a schema without node types, the dev executor on a
 * federated schema) are all made here. The schema-level inputs arrive as facts landed once by the
 * builder ({@code Bundle.federationLink()}, {@code Bundle.usesOneOf()}), not re-derived.
 */
public record EmitPlan(List<GlobalCommand> globals, ConditionRelation conditions,
                       ProjectionRelation projections, LauncherRelation launchers,
                       FetcherEdgeRelation fetcherEdges, TypeUnitRelation typeUnits,
                       RoutineWriteQuery.Rows routineWrites,
                       KeyProjectionRelation keyProjections,
                       ErrorChannelRelation errorChannels,
                       OutboxQuery.Rows outboxes,
                       SessionIdentityRows sessionIdentity,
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
        if (projections == null) {
            throw new IllegalArgumentException("the plan carries the projection relation; an empty relation is a value, not null");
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
        if (routineWrites == null) {
            throw new IllegalArgumentException("the plan carries the routine-write rows; no rows is a value, not null");
        }
        if (keyProjections == null) {
            throw new IllegalArgumentException("the plan carries the key-projection relation; an empty relation is a value, not null");
        }
        if (errorChannels == null) {
            throw new IllegalArgumentException("the plan carries the error-channel relation; an empty relation is a value, not null");
        }
        if (outboxes == null) {
            throw new IllegalArgumentException("the plan carries the outbox rows; no rows is a value, not null");
        }
        rootReads = Map.copyOf(rootReads);
    }

    /**
     * Produces the plan for one run. {@code federationLink} and {@code usesOneOf} are the
     * bundle's schema-level facts; the graph's session identity, read from the store
     * ({@link SessionIdentityRows}), decides the connection runtime's hook unit;
     * {@code outputPackage} anchors every unit name. {@code projections} is the store's resolved
     * key projections and {@code store} the open handle each planner reads its own facts through;
     * both arrive from the fact store rather than from the walk, and {@link #produceWithoutStore}
     * is the arm for a caller that has neither.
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
                                   ResolvedKeyProjections.Projections projections,
                                   StoreHandle store) {
        return produce(schema, federationLink, usesOneOf, outputPackage, projections, store,
            no.sikt.graphitron.rewrite.FetcherOwnership.NONE);
    }

    /**
     * {@link #produce(GraphitronSchema, boolean, boolean, String, ResolvedKeyProjections.Projections, StoreHandle)},
     * the fetcher-hosting rows asking {@code ownership} which fields have a fetcher: a field the store
     * owns does, whatever the classified model made of it, so its type is planned a fetchers class and
     * a registrations body.
     */
    public static EmitPlan produce(GraphitronSchema schema,
                                   boolean federationLink,
                                   boolean usesOneOf,
                                   String outputPackage,
                                   ResolvedKeyProjections.Projections projections,
                                   StoreHandle store,
                                   no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        return produce(schema, federationLink, usesOneOf, outputPackage, projections, store,
            store == null ? SessionIdentityRows.empty() : SessionIdentityRows.read(store), ownership);
    }

    /**
     * The facets family's row, read off the store's answer for the connection fields
     * ({@link no.sikt.graphitron.emit.ConnectionsQuery#byField}), the one source the producers'
     * facets closures read too, so the record's components and the values a closure passes them are
     * in one order: each faceted connection type's facets record a component per facet its
     * producers surface, which the store holds them to agree on, each naming the facet value type
     * its buckets are, under the facets type name the store holds for the connection type's
     * {@code FACETS} position ({@link no.sikt.graphitron.emit.ConnectionsQuery#read}). Absent
     * without a faceted connection.
     */
    private static java.util.Optional<GlobalCommand> facetsCommand(
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnections connections,
            no.sikt.graphitron.emit.ConnectionsQuery.Shapes shapes, GeneratedUnits units) {
        var byType = new java.util.TreeMap<String, java.util.List<no.sikt.graphitron.emit.ConnectionsQuery.Facet>>();
        for (var connection : connections.byCoordinate().values()) {
            if (connection.faceted() && !connection.facets().isEmpty()) {
                byType.putIfAbsent(connection.connectionTypeName(), connection.facets());
            }
        }
        if (byType.isEmpty()) {
            return java.util.Optional.empty();
        }
        var facetsTypeNames = new java.util.HashMap<String, String>();
        for (var connection : shapes.connections()) {
            if (connection.facetsTypeName() != null) {
                facetsTypeNames.put(connection.typeName(), connection.facetsTypeName());
            }
        }
        var facetsTypes = byType.entrySet().stream()
            .map(e -> new GlobalCommand.FacetsRecord(facetsTypeNameOf(facetsTypeNames, e.getKey()),
                e.getValue().stream()
                    .map(facet -> new GlobalCommand.FacetComponent(facet.name(), facetValueTypeName(facet)))
                    .toList()))
            .toList();
        var facetValueTypes = byType.values().stream()
            .flatMap(java.util.List::stream)
            .map(EmitPlan::facetValueTypeName)
            .distinct()
            .sorted()
            .toList();
        return java.util.Optional.of(new GlobalCommand.Facets(units.facets(), facetValueTypes, facetsTypes));
    }

    /**
     * The facets type the store holds for a faceted connection type. A producer filling facets of
     * a connection type with no facets field is a generator bug, never a name to derive.
     */
    private static String facetsTypeNameOf(java.util.Map<String, String> facetsTypeNames, String connectionTypeName) {
        var name = facetsTypeNames.get(connectionTypeName);
        if (name == null) {
            throw new IllegalStateException("Graphitron generator bug: connection type '" + connectionTypeName
                + "' is filled with facets, but the store holds no facets field on it");
        }
        return name;
    }

    private static String facetValueTypeName(no.sikt.graphitron.emit.ConnectionsQuery.Facet facet) {
        return no.sikt.graphitron.model.grammar.FacetNaming.facetValueTypeName(
            facet.valueTypeName(), facet.valueNullable());
    }

    private static EmitPlan produce(GraphitronSchema schema,
                                    boolean federationLink,
                                    boolean usesOneOf,
                                    String outputPackage,
                                    ResolvedKeyProjections.Projections projections,
                                    StoreHandle store,
                                    SessionIdentityRows sessionIdentity,
                                    no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        var units = new GeneratedUnits(outputPackage);
        var globals = new ArrayList<GlobalCommand>();

        globals.add(one(GlobalUnitKind.GRAPHITRON_VALUES, units.singleton(GeneratedUnits.SUB_UTIL, "GraphitronValues")));
        globals.add(one(GlobalUnitKind.LIGHT_FETCHER, units.singleton(GeneratedUnits.SUB_UTIL, "LightFetcher")));
        globals.add(one(GlobalUnitKind.NODE_ID_ENCODER, units.singleton(GeneratedUnits.SUB_UTIL, "NodeIdEncoder")));
        globals.add(one(GlobalUnitKind.COLUMN_VALUES, units.columnValues()));
        // The entity dispatch exists exactly where an entity key states an entity, and its row carries
        // the per-type projection classes the dispatch references, read off the store's entity keys:
        // what is an entity is the entity side's alone, never the nodes Query.node serves.
        var entities = store == null ? List.<String>of() : entityTypes(store);
        if (!entities.isEmpty()) {
            globals.add(new GlobalCommand.EntityDispatch(
                units.singleton(GeneratedUnits.SUB_UTIL, "EntityFetcherDispatch"),
                entities.stream().map(units::typeClass).toList()));
        }
        globals.add(one(GlobalUnitKind.CONNECTION_HELPER, units.connectionHelper()));
        globals.add(one(GlobalUnitKind.PAGE_INFO, units.pageInfo()));
        if (store != null) {
            facetsCommand(no.sikt.graphitron.emit.ConnectionsQuery.byField(store),
                no.sikt.graphitron.emit.ConnectionsQuery.read(store), units).ifPresent(globals::add);
        }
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
        globals.add(connectionRuntime(units, sessionIdentity));
        globals.add(one(GlobalUnitKind.CONNECTION_INSTRUMENTATION,
            units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronConnectionInstrumentation")));
        globals.add(one(GlobalUnitKind.ERROR_MAPPINGS, units.errorMappings()));
        globals.add(one(GlobalUnitKind.SCHEMA_CLASS, units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronSchema")));
        if (schema.types().values().stream()
                .anyMatch(t -> t instanceof GraphitronType.NodeType node && node.resolvable())) {
            globals.add(one(GlobalUnitKind.QUERY_NODE_FETCHER, units.queryNodeFetcher()));
        }
        globals.add(one(GlobalUnitKind.FACADE, units.rootUnit("Graphitron")));
        globals.add(one(GlobalUnitKind.DEV_EXECUTOR, units.rootUnit("GraphitronDevExecutor")));
        var conditions = ConditionCommands.produce(schema, outputPackage);
        // Each routine write's frame, connection and lift are read beside its rows, so its fetcher is
        // the frame around its body, and a records result's body hands its keys to its lift; the
        // graph's node id decodes too, which a node id argument's decode is resolved against, and the
        // types whose projection reads the session, which a lift onto one hands the connection.
        var frames = store == null ? List.<FrameQuery.Row>of() : FrameQuery.read(store);
        var routineWrites = store == null ? RoutineWriteQuery.Rows.empty()
            : RoutineWriteQuery.read(store).framed(frames,
                ConnectionQuery.read(store), LiftQuery.read(store),
                no.sikt.graphitron.emit.NodeIdDecodeQuery.read(store),
                no.sikt.graphitron.emit.ProjectionSessionQuery.read(store));
        var errorChannels = store == null ? ErrorChannelRelation.empty() : ErrorChannelRelation.read(store);
        var outboxes = store == null ? OutboxQuery.Rows.empty() : OutboxQuery.read(store);
        // The store's verdict on each root read, read once and handed to the projection flip and the
        // launchers here and to the frame reader after the plan: a verdict that goes with the walk's root
        // arm, so it is shared as one read rather than stored.
        var rootReads = store == null ? Map.<String, RootQuery.Result>of() : RootQuery.read(store);
        var projectionRelation = ProjectionCommands.produce(schema, conditions, outputPackage,
            store == null ? no.sikt.graphitron.emit.VoucherBindingQuery.Rows.empty()
                : no.sikt.graphitron.emit.VoucherBindingQuery.read(store),
            frames, projectionFlip(store, outputPackage, rootReads));
        requireEveryServiceKeyIsProjected(frames, projectionRelation, units);
        var launchers = LauncherCommands.produce(schema, conditions, outputPackage,
            projectionRelation.dslProjections(), store, rootReads);
        var keyProjections = KeyProjectionCommands.produce(projections);
        requireEveryProjectionIsReachable(keyProjections, launchers, conditions);
        LauncherCommands.requireResolvedOrderingsAreLowered(launchers, projectionRelation);
        return new EmitPlan(globals, conditions,
            projectionRelation,
            launchers,
            FetcherEdgeCommands.produce(schema, conditions, outputPackage, launchers),
            typeUnits(store, schema, outputPackage, ownership),
            routineWrites,
            keyProjections,
            errorChannels,
            outboxes,
            sessionIdentity,
            rootReads);
    }

    /**
     * Refuses a plan whose projected {@code argMapping} binding sits at a coordinate no wired emitter
     * owns.
     *
     * <p>The gate exists because a projection is invisible to the emitter that would mishandle it. A
     * projected path is spelled exactly like an ordinary dotted one, so an emitter with no projection
     * in hand renders the ordinary nested read: a base64 node id pulled off the wire map and handed to
     * a routine parameter, which is the silence this whole family exists to close, arriving through the
     * back door of an unwired site. The store-side deferral catches an unwired <em>site</em>, keyed on
     * the directive; it cannot see that one site's emitters are wired unevenly, and the child-side
     * routine hop reached through a {@link no.sikt.graphitron.rewrite.model.JoinStep} rather than
     * through a command row is exactly that case.
     *
     * <p>Reachability is asked as row presence rather than re-derived: the coordinate has a launcher
     * row whose source is a routine chain, a condition row whose glue renders the projected read, or a
     * routine read the store renders whole. A routine write, and a routine read the store renders, read
     * their node ids off the store's fills ({@link no.sikt.graphitron.emit.RoutineArgumentEmitter})
     * rather than off a projection, so a write's coordinates carry none here and a read's is reached. Wiring a further shape means adding its relation here, and until
     * then the shape fails the build naming its coordinate.
     */
    private static void requireEveryProjectionIsReachable(KeyProjectionRelation keyProjections,
            LauncherRelation launchers, ConditionRelation conditions) {
        for (var projection : keyProjections.rows()) {
            String type = projection.coordinate().getTypeName();
            String field = projection.coordinate().getFieldName();
            boolean reached = launchers.rowFor(type, field)
                    .filter(row -> row.source() instanceof LaunchSource.RoutineChain)
                    .isPresent()
                || launchers.rootReadFor(type, field).filter(root -> root.routine() != null).isPresent()
                || !conditions.rowsFor(type, field).isEmpty();
            if (!reached) {
                throw new IllegalStateException(
                    "the argMapping entry '" + projection.argumentPath() + "' at '" + type + "."
                    + field + "' projects key column '" + projection.column().sqlName() + "' of node"
                    + " type '" + projection.nodeTypeName() + "', but no emitter at that coordinate"
                    + " reads a projection: the coordinate holds no launcher row sourced from a"
                    + " routine chain, no routine read the store renders and no condition row. Emitting it as an ordinary"
                    + " nested read would hand the consumer the base64 node id verbatim, so the build"
                    + " stops here instead");
            }
        }
    }

    /**
     * Which units the store emits in place of the walk's, rendered into {@code outputPackage}: none
     * without a store.
     */
    private static no.sikt.graphitron.emit.ProjectionFlip projectionFlip(StoreHandle store, String outputPackage,
            Map<String, RootQuery.Result> rootReads) {
        if (store == null) {
            return no.sikt.graphitron.emit.ProjectionFlip.none();
        }
        var units = no.sikt.graphitron.emit.ProjectionQuery.read(store);
        return no.sikt.graphitron.emit.ProjectionFlip.of(units,
            no.sikt.graphitron.emit.ProjectionEmitter.emitAll(units, outputPackage), rootReads,
            no.sikt.graphitron.emit.ProjectionSessionQuery.read(store),
            no.sikt.graphitron.emit.ProjectionQuery.reaches(store));
    }

    /**
     * Refuses a plan in which a service under an object batches on a key its parent's projection does
     * not select.
     *
     * <p>A frame under a table-bound type reads its batch key off the parent row by the parent
     * table's primary key columns. The projection takes those columns from the same frames
     * ({@link ProjectionCommands#produce(GraphitronSchema, ConditionRelation, String,
     * no.sikt.graphitron.emit.VoucherBindingQuery.Rows, List)}), but into the unit of the type the
     * walk planned: a type the store binds a table and the walk plans no unit for would leave the
     * columns unselected, a failure at run time, which this turns into one at generation. The store
     * accepting such a graph is the bug, so the throw names the field and the column rather than
     * refusing the author.
     *
     * <p>A frame at a root has no parent, and one reading its key through a member of the parent's
     * class, or off a parent that is the record itself, reads no projected row; neither is asked.
     */
    private static void requireEveryServiceKeyIsProjected(List<FrameQuery.Row> frames,
            ProjectionRelation projections, GeneratedUnits units) {
        for (var frame : frames) {
            // A unit the store emits projects the key its own lift states.
            if (!frame.parentRow() || projections.flip().flips(frame.declaringType())) {
                continue;
            }
            String coordinate = frame.coordinate();
            String fieldName = coordinate.substring(coordinate.lastIndexOf('.') + 1);
            var anchor = units.typeClass(frame.declaringType());
            var selected = projections.rows().stream()
                .filter(row -> row instanceof no.sikt.graphitron.command.ProjectionCommand.AnchorUnit
                    && row.unit().equals(anchor))
                .flatMap(row -> row.contributions().stream())
                .filter(c -> c instanceof no.sikt.graphitron.command.Contribution.Project p
                    && p.field().equals(fieldName))
                .flatMap(c -> ((no.sikt.graphitron.command.Contribution.Project) c).terms().stream())
                .filter(no.sikt.graphitron.command.SelectTerm.Column.class::isInstance)
                .map(term -> ((no.sikt.graphitron.command.SelectTerm.Column) term).column().sqlName())
                .collect(java.util.stream.Collectors.toSet());
            var parent = frame.parent().get();
            for (var column : parent.key()) {
                if (!selected.contains(column.sqlName())) {
                    throw new IllegalStateException("Graphitron generator bug: @service "
                        + frame.declaringType() + "." + fieldName + " batches on " + parent.sqlName() + "."
                        + column.sqlName() + ", which " + frame.declaringType() + "'s projection does not"
                        + " select: the store accepted the graph, so it should have refused this");
                }
            }
        }
    }

    /**
     * The per-type compilation units this run emits, composed from the three planners that decide
     * them. Composed here rather than in one producer: input-record membership is a reach fact,
     * the fetcher arms ask which types host fetchers, and a schema shape asks which have a
     * graphql-java form. Three questions, three planners, and this method is the only place that
     * wants all three answers at once.
     */
    private static TypeUnitRelation typeUnits(StoreHandle store, GraphitronSchema schema,
                                              String outputPackage,
                                              no.sikt.graphitron.rewrite.FetcherOwnership ownership) {
        var rows = new java.util.ArrayList<no.sikt.graphitron.command.TypeUnitCommand>();
        rows.addAll(InputRecordPlanner.produce(store, schema, outputPackage));
        rows.addAll(FetchersPlanner.produce(schema, outputPackage, ownership));
        rows.addAll(SchemaShapePlanner.produce(schema, outputPackage, ownership));
        return new TypeUnitRelation(rows);
    }

    /**
     * The plan of a caller with no fact store to read: every relation the walk still produces, and
     * empty relations for the two that no longer walk. Named for what it lacks rather than
     * defaulted into {@link #produce}, because the absence is not benign, and the two absences
     * differ in kind.
     *
     * <p>An empty key-projection relation means a projected {@code argMapping} binding renders as
     * an ordinary nested read, which is the raw-base64 emission that family exists to stop, so a
     * caller reaching for this arm is asserting its graph has no projected binding rather than
     * being handed that assumption silently.
     *
     * <p>Holding no routine-write rows is the sharper one: they are read from the store, so a
     * graph whose mutations do write through {@code @routine} has no row for them here and their
     * emission fails by name. This arm is for callers that emit no mutation fetchers at all.
     */
    public static EmitPlan produceWithoutStore(GraphitronSchema schema,
                                               boolean federationLink,
                                               boolean usesOneOf,
                                               String outputPackage) {
        return produce(schema, federationLink, usesOneOf, outputPackage,
            ResolvedKeyProjections.Projections.empty(), null);
    }

    /**
     * {@link #produceWithoutStore(GraphitronSchema, boolean, boolean, String)} for a caller that
     * states the graph's session identity itself, the way a driver without a store states the
     * rest: the connection runtime plans the session units exactly when {@code sessionIdentity}
     * says the graph supplies identity.
     */
    public static EmitPlan produceWithoutStore(GraphitronSchema schema,
                                               boolean federationLink,
                                               boolean usesOneOf,
                                               String outputPackage,
                                               SessionIdentityRows sessionIdentity) {
        return produce(schema, federationLink, usesOneOf, outputPackage,
            ResolvedKeyProjections.Projections.empty(), null, sessionIdentity,
            no.sikt.graphitron.rewrite.FetcherOwnership.NONE);
    }

    /** The types an entity key states, in name order: whether the dispatch exists, and the classes it names. */
    private static List<String> entityTypes(no.sikt.graphitron.model.read.StoreHandle store) {
        var ek = no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY;
        return store.dsl().selectDistinct(ek.TYPE_NAME).from(ek)
            .where(ek.GRAPH_NAME.eq(store.graphName()))
            .orderBy(ek.TYPE_NAME)
            .fetch(ek.TYPE_NAME);
    }

    /** A fixed-substrate global command committing exactly one unit. */
    private static GlobalCommand one(GlobalUnitKind kind, UnitRef unit) {
        return new GlobalCommand.Fixed(kind, List.of(unit));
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
    private static GlobalCommand connectionRuntime(GeneratedUnits units, SessionIdentityRows sessionHooks) {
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
        return new GlobalCommand.Fixed(GlobalUnitKind.CONNECTION_RUNTIME, refs);
    }
}

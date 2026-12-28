package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.render.ConnectionKeyHandDown;
import no.sikt.graphitron.render.CompositeDecodeHelperRegistry;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.rewrite.generators.schema.ConstraintViolationsClassGenerator;
import no.sikt.graphitron.emit.ErrorMappingsEmitter;
import no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.OutcomeClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.render.ProjectionCall;
import no.sikt.graphitron.rewrite.model.FieldWrapper;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.model.BatchKeyField;
import no.sikt.graphitron.rewrite.model.LoaderRegistration;
import no.sikt.graphitron.rewrite.model.KeyLift;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.rewrite.model.CallSiteExtraction;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ChildField.PivotSpecField;
import no.sikt.graphitron.rewrite.model.ErrorArmAnswer;
import no.sikt.graphitron.rewrite.model.ErrorChannel;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.JoinStep;
import no.sikt.graphitron.rewrite.model.On;
import no.sikt.graphitron.rewrite.model.InputField;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.rewrite.model.ParticipantFilters;
import no.sikt.graphitron.rewrite.model.WhereFilter;

import static no.sikt.graphitron.rewrite.generators.GeneratorUtils.*;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Generates a {@link TypeSpec} for one {@code <TypeName>Fetchers} class in {@code rewrite.fetchers}.
 *
 * <ul>
 *   <li>{@link ChildField.ColumnBackedField} — a reified {@code public static} source-only read method
 *       (collected from {@link FetcherEmitter#bind}), registered wrapped in
 *       {@code new LightFetcher<>(<Type>Fetchers::column)}. {@code LightFetcher} implements
 *       {@link graphql.schema.LightDataFetcher} so the runtime uses the lighter call path while
 *       the read stays a findable per-field symbol.</li>
 *   <li>{@link QueryField.QueryTableField} — {@code public static} method taking
 *       {@code DataFetchingEnvironment}, returning {@code Result<Record>} or {@code Record},
 *       wired by method reference.</li>
 *   <li>All other field types — stub throwing {@link UnsupportedOperationException}.</li>
 * </ul>
 *
 * <p>Emitted Table-bound helpers ({@code <fieldName>OrderBy}) take the aliased {@code Table}
 * as a parameter — see "Helper-locality" in {@code docs/architecture/reference/emitter-conventions.adoc}.
 */
public class TypeFetcherGenerator {



    /**
     * Canonical entry point. {@code launchers} is the plan's launcher command relation: a
     * coordinate with a row gets the launcher emission (the rendered {@code rows<Field>} unit
     * plus its entry point), one without falls through to its legacy builder, so the
     * covered-family predicate lives in the producer alone; the pipeline surfaces the same
     * relation on the generation result so the bidirectional closure oracle can join it against
     * the emitted units. {@code routineWrites} is the run's routine-write rows, read once from the
     * store, which the two {@code @routine}-writing mutation shapes render their entry points from.
     * {@code errorChannels} is the
     * store's error channels, from which every catch arm names the dispatch table of the outcome type
     * its producer catches into. {@code outboxes} is the store's {@code @outbox} rows, which the DML
     * sites that write a table read to write a message beside their write. {@code recordAccessors}
     * is the store's record getters, from which a VALIDATION pre-step learns the columns of a jOOQ
     * record parameter it can check. {@code services} is the {@code @service} fetchers the store
     * emits: every field it {@link no.sikt.graphitron.emit.ServiceEmission#owns owns} is emitted from
     * it, whatever the classified model made of the field, or the generation throws; a field the
     * classified model took for a service and the store states no fetcher for is not emitted at all.
     * Only a caller with no store, the classified model's own tests, passes
     * {@link no.sikt.graphitron.emit.ServiceEmission#none()}, which leaves every service to its
     * classified fetcher. {@code connectionKeyShape} is the build's
     * connection key, which the walk's untenanted acquisition reads for one question,
     * {@link TenantDslEmitter#readsHandedDownKey}; a caller with no store passes
     * {@link no.sikt.graphitron.emit.ConnectionKeyShape#none()}.
     */
    public static List<TypeSpec> generate(GraphitronSchema schema, graphql.schema.GraphQLSchema assembled,
            String outputPackage,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            List<no.sikt.graphitron.command.TypeUnitCommand.FetchersUnit> rows,
            List<no.sikt.graphitron.command.TypeUnitCommand.ErrorFetchersUnit> errorRows,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
            no.sikt.graphitron.emit.RootFrame.Rows rootFrames,
            no.sikt.graphitron.emit.ErrorChannelRelation errorChannels,
            no.sikt.graphitron.emit.OutboxQuery.Rows outboxes,
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors,
            no.sikt.graphitron.emit.ServiceEmission services,
            no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape,
            no.sikt.graphitron.emit.ProjectionFlip projectionFlip) {
        // First-occurrence-wins index of the NestingField embedding each nesting-reached type, so a
        // mixed-source type's ResultType TypeSpec can pair each dual-shape coordinate with its
        // nesting-arm column read. Built over the same schema.fields() iteration order
        // FetcherRegistrationsEmitter uses, so the reference site and the method site agree on the
        // representative parent. Deliberately a different order than the reach fold's (see
        // NestingReach's javadoc): this index answers per-coordinate pairing, not membership.
        var nestingByType = new LinkedHashMap<String, ChildField.NestingField>();
        schema.fields().values().forEach(f -> indexNestingByType(f, nestingByType));

        // Membership is the row set (the type-unit relation's two fetchers kinds); this method
        // renders one class per row. The plain rows fork on the row's type classification: the
        // fetcher-hosting variants keep the full dispatch build, and an unclassified name is a
        // nesting/pivot-reached type whose content comes from the reach fold's one representative
        // wiring. The @error rows are their own arm, rendered from the row's own refs below.
        var reach = schema.nestingReach();
        var ownership = no.sikt.graphitron.rewrite.FetcherOwnership.of(services, projectionFlip.constructs(),
            launchers.childLoads());
        var result = new ArrayList<TypeSpec>(rows.size() + errorRows.size());
        for (var row : rows) {
            var type = schema.type(row.typeName());
            // A type a @construct builds hosts only the reads of its record's components, which the
            // store renders whatever the classified model made of the type.
            var constructed = projectionFlip.constructs().types().get(row.typeName());
            if (constructed != null) {
                result.add(generateConstructType(constructed, outputPackage));
                continue;
            }
            if (type instanceof GraphitronType.TableType || type instanceof GraphitronType.NodeType
                    || type instanceof GraphitronType.RootType || type instanceof GraphitronType.ResultType) {
                result.add(generateForType(schema, row.typeName(), assembled, outputPackage,
                    nestingByType.get(row.typeName()), launchers, routineWrites, rootFrames,
                    errorChannels, outboxes, recordAccessors, services, connectionKeyShape, projectionFlip));
            } else if (reach.wiringFor(row.typeName()) == null
                    && ownership.storeFields().containsKey(row.typeName())) {
                // A type the classified model renders no class for, whose fields the store renders one
                // by one, the children of the records a producer hands it: those fields alone.
                result.add(generateStoreFieldsType(row.typeName(), ownership.storeFields().get(row.typeName()),
                    launchers, rootFrames.tenantType(), services, outputPackage));
            } else {
                var wiring = reach.wiringFor(row.typeName());
                if (wiring == null) {
                    throw new IllegalStateException(
                        "Graphitron generator bug (fetchers fold): row for type '" + row.typeName()
                        + "' names neither a fetcher-hosting classification nor a nesting-reached"
                        + " type; the producer's membership and this renderer have drifted");
                }
                var nestedFields = no.sikt.graphitron.rewrite.NestingReach.wiredFields(wiring).stream()
                    .filter(ownership::hasFetcher)
                    .sorted(Comparator.comparing(GraphitronField::name))
                    .toList();
                // The schema, and the run's own carrier fact, so a nested field routes on the
                // tenant binding the fold assigned it exactly as a field of the enclosing @table
                // type does; in a single-tenant build both read as the single-tenant form.
                result.add(generateTypeSpec(row.typeName(), wiring.returnType().table(), null, nestedFields,
                    assembled, outputPackage, schema, null,
                    nestingReachedLaunchers(nestedFields, outputPackage, launchers, schema),
                    // The run's own rows rather than one derived from these fields: a
                    // nesting-reached type's children are never mutation roots, so every lookup
                    // against it comes back empty, which is exactly the behaviour this arm wants.
                    routineWrites,
                    rootFrames,
                    errorChannels,
                    outboxes,
                    recordAccessors,
                    services,
                    connectionKeyShape,
                    projectionFlip));
            }
        }
        for (var row : errorRows) {
            if (!(schema.type(row.typeName()) instanceof GraphitronType.ErrorType et)) {
                throw new IllegalStateException(
                    "Graphitron generator bug (fetchers fold): @error row for type '" + row.typeName()
                    + "' does not name an @error classification; the producer's membership and this"
                    + " renderer have drifted");
            }
            result.add(no.sikt.graphitron.rewrite.generators.util.ErrorTypeFetcherClassGenerator
                .generateFor(et, com.palantir.javapoet.ClassName.get(
                        row.errorRouter().packageName(), row.errorRouter().simpleName()),
                    schema.errorFieldReads(row.typeName()),
                    projectionFlip.constructs().constantsOn(row.typeName()), outputPackage));
        }
        requireEveryRootFrameRendered(schema, rootFrames);
        return result;
    }

    /**
     * A root over several tables as the store states it: its participants and their tables, each
     * branch filtered by its table's condition method as its stored signature calls it, each node-id
     * argument its participants decode as different node types guarded before the branches read, and its rows in the order the store states, else in key order, then by type: a list or
     * a record, or a connection paging by the store's page size.
     */
    private static List<MethodSpec> storeMultiTableMethods(TypeFetcherEmissionContext ctx,
            no.sikt.graphitron.emit.RootQuery.MultiTable multiTable, CompositeDecodeHelperRegistry registry,
            String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var participants = new ArrayList<no.sikt.graphitron.rewrite.model.ParticipantRef>();
        var byType = new LinkedHashMap<String, no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound>();
        var glue = new LinkedHashMap<String, no.sikt.graphitron.command.GlueCall>();
        for (var branch : multiTable.branches()) {
            var participant = new no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound(branch.typeName(),
                branch.table(), null, List.of());
            participants.add(participant);
            byType.put(branch.typeName(), participant);
            if (branch.condition() != null) {
                glue.put(branch.typeName(), new no.sikt.graphitron.command.GlueCall(
                    units.participantConditionMethod(multiTable.parentType(), multiTable.fieldName(), branch.typeName()),
                    branch.condition().takesContext(), branch.condition().takesSession()));
            }
        }
        var ordering = Optional.ofNullable(multiTable.ordered()).map(ordered -> orderingOf(ordered, byType));
        var branchWhere = MultiTablePolymorphicEmitter.BranchWhere.ofGlue(glue);
        // Each node-id argument the participants decode as different node types, by the decode helper
        // each one's node type mints beside the encoder, as the node types' own decodes are named.
        var encoder = ClassName.get(outputPackage + ".util",
            no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator.CLASS_NAME);
        var dispatches = multiTable.dispatches().stream().map(dispatch -> {
            var decodes = new LinkedHashMap<String, no.sikt.graphitron.rewrite.model.HelperRef.Decode>();
            dispatch.byParticipant().forEach((participant, decode) -> decodes.put(participant,
                new no.sikt.graphitron.rewrite.model.HelperRef.Decode(encoder,
                    no.sikt.graphitron.emit.NodeIdHelperNames.decode(decode.nodeType()), decode.keyColumns(),
                    decode.typeId(), decode.table())));
            return new no.sikt.graphitron.rewrite.model.NodeIdArgDispatch(dispatch.argument(), dispatch.list(), decodes);
        }).toList();
        if (multiTable.pageSize() != null) {
            return MultiTablePolymorphicEmitter.emitRootConnectionMethods(ctx, multiTable.parentType(),
                multiTable.fieldName(), participants, branchWhere, dispatches, registry, multiTable.pageSize(), ordering,
                outputPackage, ctx.connectionAt(multiTable.parentType(), multiTable.fieldName()));
        }
        return MultiTablePolymorphicEmitter.emitMethods(ctx, multiTable.parentType(), multiTable.fieldName(),
            participants, branchWhere, dispatches, registry, multiTable.list(), ordering, outputPackage);
    }

    /**
     * The store's order of a root over several tables as the emitter takes it: one slot per primary-key
     * position, one per distinct set of the participants' columns its orders sort by, and each order on
     * the slots, or on the keys where it reads every table's own key.
     */
    static no.sikt.graphitron.rewrite.model.PolymorphicOrdering orderingOf(
            no.sikt.graphitron.emit.RootQuery.Ordered ordered,
            Map<String, no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound> byType) {
        var participants = List.copyOf(byType.values());
        var key = new ArrayList<no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Slot>();
        int arity = participants.getFirst().table().primaryKeyColumns().size();
        for (int i = 0; i < arity; i++) {
            var columns = new LinkedHashMap<no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound,
                no.sikt.graphitron.model.jooq.ColumnRef>();
            for (var participant : participants) {
                columns.put(participant, participant.table().primaryKeyColumns().get(i));
            }
            key.add(new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Slot(i,
                participants.getFirst().table().primaryKeyColumns().get(i).columnClass(), columns, false));
        }
        var slots = new ArrayList<no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Slot>();
        var named = new ArrayList<no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotOrder>();
        for (var order : ordered.named()) {
            named.add(slotOrderOf(order, byType, slots));
        }
        var base = slotOrderOf(ordered.base(), byType, slots);
        var argument = ordered.argument();
        var surface = argument == null
            ? (no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Surface)
                new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Surface.Fixed()
            : new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Surface.Argument(argument.name(),
                argument.inputType(), argument.nonNull(), argument.sortField(),
                argument.directionField());
        return new no.sikt.graphitron.rewrite.model.PolymorphicOrdering(participants, surface, key, slots, named,
            base);
    }

    /** One stored order on the slots, adding a slot for each set of the participants' columns not seen yet. */
    private static no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotOrder slotOrderOf(
            no.sikt.graphitron.emit.RootQuery.Order order,
            Map<String, no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound> byType,
            List<no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Slot> slots) {
        if (order.keyDirection() != null) {
            var direction = no.sikt.graphitron.rewrite.model.OrderBySpec.SortDirection.valueOf(order.keyDirection());
            return new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotOrder.OnPrimaryKey(order.name(),
                direction, direction == no.sikt.graphitron.rewrite.model.OrderBySpec.SortDirection.ASC);
        }
        var entries = new ArrayList<no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotEntry>();
        boolean uniformAsc = true;
        for (var position : order.positions()) {
            var columns = new LinkedHashMap<no.sikt.graphitron.rewrite.model.ParticipantRef.TableBound,
                no.sikt.graphitron.model.jooq.ColumnRef>();
            boolean nullable = false;
            for (var entry : position.keyByType().entrySet()) {
                columns.put(byType.get(entry.getKey()), entry.getValue().column());
                nullable |= entry.getValue().nullable();
            }
            int ordinal = -1;
            for (var slot : slots) {
                if (slot.columnByParticipant().equals(columns)) {
                    ordinal = slot.ordinal();
                    break;
                }
            }
            if (ordinal < 0) {
                ordinal = slots.size();
                slots.add(new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.Slot(ordinal,
                    columns.firstEntry().getValue().columnClass(), columns, nullable));
            }
            var direction = no.sikt.graphitron.rewrite.model.OrderBySpec.SortDirection.valueOf(position.direction());
            uniformAsc &= direction == no.sikt.graphitron.rewrite.model.OrderBySpec.SortDirection.ASC;
            entries.add(new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotEntry(ordinal, direction,
                position.collation()));
        }
        return new no.sikt.graphitron.rewrite.model.PolymorphicOrdering.SlotOrder.OnSlots(order.name(), entries,
            uniformAsc);
    }

    /**
     * The launcher relation a nesting-reached type's class renders from. The run's relation
     * leaves the type's fields out (its schema walk visits flat coordinates only), so the rows
     * are minted from the fields themselves, while the carrier-routing fact is the run's own: the
     * nested class's connection carriers and scatter helper then route exactly as a class of a
     * {@code @table} type does in the same build, and so are the child connections the store loads,
     * at every occurrence of a field the type is reached through.
     */
    static no.sikt.graphitron.plan.LauncherRelation nestingReachedLaunchers(
            List<GraphitronField> nestedFields, String outputPackage,
            no.sikt.graphitron.plan.LauncherRelation runLaunchers, GraphitronSchema schema) {
        return no.sikt.graphitron.plan.LauncherCommands.produceWithoutSchema(nestedFields, outputPackage,
            runLaunchers.carrierDsl(), schema, runLaunchers.connections(), runLaunchers.batchedGlue(),
            runLaunchers.facets()).withChildLoads(runLaunchers.childLoads());
    }

    /** First-occurrence-wins index of the {@code NestingField} embedding each nesting-reached type. */
    private static void indexNestingByType(GraphitronField field, Map<String, ChildField.NestingField> out) {
        // A pivot edge reaches its projection type with the same generic-Record shape a nesting
        // edge does; it joins this index through a synthetic wiring carrier (see
        // pivotWiring) so a pivot-first representative feeds the same dual-shape seam.
        if (field instanceof PivotSpecField p) {
            out.putIfAbsent(p.spec().projectionTypeName(), pivotWiring(p));
            return;
        }
        if (!(field instanceof ChildField.NestingField nf)) {
            return;
        }
        out.putIfAbsent(nf.returnType().returnTypeName(), nf);
        nf.nestedFields().forEach(child -> indexNestingByType(child, out));
    }

    /** See {@link no.sikt.graphitron.rewrite.NestingReach#pivotWiring}. */
    private static ChildField.NestingField pivotWiring(ChildField.PivotSpecField field) {
        return no.sikt.graphitron.rewrite.NestingReach.pivotWiring(field);
    }

    /**
     * Every root read in the frame that the walk classifies had its frame asked for by the fetcher that
     * renders it: one left over is a fetcher the store states and nothing emits. A root the walk does
     * not classify at all, a field of a query root bound to a type not named Query, is a gap of the
     * walk's own that this run renders nothing for either way, and is left to the graph node that
     * dispatches root reads by what the store states.
     */
    private static void requireEveryRootFrameRendered(GraphitronSchema schema,
            no.sikt.graphitron.emit.RootFrame.Rows rootFrames) {
        for (var key : rootFrames.unrendered()) {
            int dot = key.indexOf('.');
            var field = schema.field(key.substring(0, dot), key.substring(dot + 1));
            if (field != null) {
                throw new IllegalStateException("Graphitron generator bug (root frame): the store frames the root read "
                    + key + ", which the walk classifies as " + field.getClass().getSimpleName()
                    + ", and no fetcher rendered its frame");
            }
        }
    }

    private static TypeSpec generateForType(GraphitronSchema schema, String typeName, graphql.schema.GraphQLSchema assembled, String outputPackage,
            ChildField.NestingField dualWiring,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
            no.sikt.graphitron.emit.RootFrame.Rows rootFrames,
            no.sikt.graphitron.emit.ErrorChannelRelation errorChannels,
            no.sikt.graphitron.emit.OutboxQuery.Rows outboxes,
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors,
            no.sikt.graphitron.emit.ServiceEmission services,
            no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape,
            no.sikt.graphitron.emit.ProjectionFlip projectionFlip) {
        var type = schema.type(typeName);
        // A field the store owns is kept whatever the classified model made of it, an unclassified
        // one included, so it is emitted from the store rather than left to graphql-java's default
        // fetcher; a classified service nothing in the schema leads to is left out.
        var ownership = no.sikt.graphitron.rewrite.FetcherOwnership.of(services, projectionFlip.constructs(),
            launchers.childLoads());
        var fields = schema.fieldsOf(typeName).stream()
            .filter(ownership::hasFetcher)
            .sorted(Comparator.comparing(GraphitronField::name))
            .toList();
        TableRef parentTable = type instanceof GraphitronType.TableBackedType tbt ? tbt.table() : null;
        GraphitronType.ResultType resultType = type instanceof GraphitronType.ResultType rt ? rt : null;
        return generateTypeSpec(typeName, parentTable, resultType, fields, assembled, outputPackage, schema,
            dualWiring, launchers, routineWrites, rootFrames, errorChannels, outboxes, recordAccessors,
            services, connectionKeyShape, projectionFlip);
    }

    /**
     * The reified source-shape dispatch method for a coordinate whose shape set is the dual
     * {@code {generic Record, class-backed accessor}}, or {@code null} when single-reach (the caller
     * falls back to {@link FetcherEmitter#bind}). Pairs the accessor arm ({@code field}) with the nesting
     * arm's {@code ColumnBackedField} from {@code dualWiring}, via the same {@link FetcherEmitter#bindDualShape}
     * call {@code FetcherRegistrationsEmitter} uses, so the emitted method and the reference agree.
     */
    private static FetcherEmitter.FetcherBinding dualShapeBinding(GraphitronSchema schema, String typeName,
            GraphitronField field, ClassName fetchersClass, GraphitronType.ResultType resultType,
            String outputPackage, ChildField.NestingField dualWiring) {
        if (dualWiring == null || resultType == null || schema == null
                || !no.sikt.graphitron.rewrite.model.ReachableSourceShape.requiresDispatch(
                    schema.reachableSourceShapes(typeName, field.name()))) {
            return null;
        }
        ChildField columnArm = null;
        for (var f : dualWiring.nestedFields()) {
            if ((f instanceof ChildField.ColumnBackedField || f instanceof ChildField.PivotSlotField)
                    && f.name().equals(field.name())) {
                columnArm = f;
                break;
            }
        }
        if (columnArm == null) {
            return null;
        }
        return FetcherEmitter.bindDualShape(field, columnArm, fetchersClass,
            dualWiring.returnType().table(), resultType, outputPackage);
    }

    // Fetcher-specific constants (cross-generator constants come from GeneratorUtils via static import)
    private static final ClassName COMPLETABLE_FUTURE   = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName DATA_LOADER          = ClassName.get("org.dataloader", "DataLoader");
    private static final ClassName BATCH_LOADER_ENV     = ClassName.get("org.dataloader", "BatchLoaderEnvironment");
    private static final ClassName MAP                  = ClassName.get("java.util", "Map");
    private static final ClassName DATA_FETCHER_RESULT  = ClassName.get("graphql.execution", "DataFetcherResult");
    /** {@code List<SortField<?>>} — the return type of every {@code *OrderBy} helper method. */
    private static final TypeName SORT_FIELD_LIST       = ParameterizedTypeName.get(LIST,
        ParameterizedTypeName.get(SORT_FIELD, WildcardTypeName.subtypeOf(Object.class)));

    /**
     * Leaves with a real arm in {@link #generateTypeSpec}'s switch (no {@code stub(f)} call).
     * Together with {@link #STUBBED_VARIANTS}{@code .keySet()}, {@link #NOT_DISPATCHED_LEAVES},
     * and the projected set the census test derives from the projection producer's dispatch,
     * this forms an exhaustive, disjoint partition of every sealed
     * leaf of {@link GraphitronField};
     * enforced by {@code GeneratorCoverageTest.everyGraphitronFieldLeafHasAKnownDispatchStatus}.
     * Moving an entry from {@link #STUBBED_VARIANTS} to this set is the expected review signal
     * when a stub becomes a real implementation.
     */
    public static final Set<Class<? extends GraphitronField>> IMPLEMENTED_LEAVES = Set.of(
        ChildField.ColumnBackedField.class,
        ChildField.ComputedField.class,
        QueryField.QueryNodeField.class,
        QueryField.QueryNodesField.class,
        QueryField.QueryTableField.class,
        MutationField.MutationRoutineWriteField.class,
        MutationField.MutationRoutineWriteRecordField.class,
        ChildField.BatchedTableField.class,
        ChildField.BatchedPivotField.class,
        ChildField.RecordReadField.class,
        ChildField.RecordCompositeField.class,
        ChildField.SingleRecordIdField.class,
        QueryField.QueryTableInterfaceField.class,
        ChildField.TableInterfaceField.class,
        ChildField.BatchedTableInterfaceField.class,
        ChildField.ParticipantColumnReferenceField.class,
        QueryField.QueryInterfaceField.class,
        QueryField.QueryUnionField.class,
        ChildField.InterfaceField.class,
        ChildField.UnionField.class,
        ChildField.BatchedInterfaceField.class,
        ChildField.BatchedUnionField.class,
        ChildField.ErrorsField.class);

    /**
     * Leaves that can never reach the fetcher switch at runtime: {@link InputField} leaves are
     * only attached to input-object types (which {@link #generate} doesn't process), and
     * {@link GraphitronField.UnclassifiedField} and {@link GraphitronField.StoreOwnedField} are
     * filtered out inside {@link #generateForType} before dispatch, or emitted from the store where
     * the store owns them. The switch still has a "cannot occur" arm for each (so the compiler sees
     * the switch as exhaustive) but the arm throws {@link AssertionError} rather than emitting code.
     */
    public static final Set<Class<? extends GraphitronField>> NOT_DISPATCHED_LEAVES = Set.of(
        GraphitronField.UnclassifiedField.class,
        GraphitronField.StoreOwnedField.class,
        InputField.ColumnBackedField.class,
        InputField.ColumnBackedReferenceField.class,
        InputField.NestingField.class,
        InputField.UnboundField.class,
        InputField.ConditionOwnedField.class);

    /**
     * Maps each unimplemented field variant class to the {@link Rejection.Deferred} that both the
     * generated stub method ({@link #stub}) and {@code GraphitronSchemaValidator.validateVariantIsImplemented}
     * project. The deferred value carries a {@code summary} and a
     * {@link Rejection.StubKey.VariantClass} naming the same variant class the map keys on; the
     * uniform {@link Rejection.Deferred#message()} renderer produces the user-facing prose for both
     * paths so the validator's deferred-gate output stays in lock-step with the runtime stub message.
     *
     * <p>Consumed by {@code GraphitronSchemaValidator.validateVariantIsImplemented} via
     * {@code STUBBED_VARIANTS.get(field.getClass())} to produce a build-time error rather than a
     * runtime exception when a schema uses a variant that cannot yet be generated.
     *
     * <p>Invariants:
     * <ul>
     *   <li>Every key must be a concrete sealed leaf in the {@link GraphitronField} hierarchy.
     *       Enforced by {@code GeneratorCoverageTest.notImplementedReasonsContainsOnlyConcreteSealedLeaves}.</li>
     *   <li>Together with {@link #IMPLEMENTED_LEAVES}, {@link #NOT_DISPATCHED_LEAVES}, and
     *       the projected set the census test derives from the projection producer's dispatch
     *       ({@code ProjectionCommands.CONTRIBUTION_MINTING_LEAVES} minus the dual-arm kinds),
     *       this forms a disjoint partition of every {@link GraphitronField} leaf.
     *       Enforced by {@code GeneratorCoverageTest.everyGraphitronFieldLeafHasAKnownDispatchStatus}.</li>
     *   <li>Adding a case arm that calls {@link #stub} must also add the class here.
     *       Enforced at generator-run time via {@link Objects#requireNonNull} in {@link #stub};
     *       fails the first time a schema triggers that variant.</li>
     *   <li>Removing the last {@code stub(f)} call for a class should remove its map entry (and
     *       typically move it to {@link #IMPLEMENTED_LEAVES} instead).
     *       The partition test catches an orphan entry as soon as any other set references it.</li>
     * </ul>
     */
    // Empty: every reachable leaf has a real or projected arm. The rooted-at-parent NodeId
    // reference shape is rejected ahead of generation by
    // GraphitronSchemaValidator.validateColumnBackedReferenceField.
    public static final Map<Class<? extends GraphitronField>, Rejection.Deferred> STUBBED_VARIANTS =
        Map.of();

    /**
     * Overload for tests and callers that don't need to specify a {@link GraphitronType.ResultType}.
     * Delegates to the 6-arg form with {@code resultType = null} and empty package strings.
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable, List<GraphitronField> fields) {
        return generateTypeSpec(typeName, parentTable, null, fields, null, "");
    }

    /**
     * Backward-compat overload for unit-tier tests that built the model only (no assembled
     * schema).
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            String outputPackage) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, null, outputPackage);
    }

    /**
     * Generates the {@code *Fetchers} class TypeSpec for the given GraphQL type.
     *
     * @param typeName    the GraphQL type name (e.g. {@code "Film"})
     * @param parentTable the resolved {@link TableRef} for the type, or {@code null} for root types
     * @param resultType  the resolved {@link GraphitronType.ResultType} for class-backed parents,
     *                    or {@code null} for table-backed and root types
     * @param fields      the classified fields belonging to this type
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            graphql.schema.GraphQLSchema assembled,
            String outputPackage) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, assembled, outputPackage, null,
            null,
            no.sikt.graphitron.plan.LauncherCommands.produceWithoutSchema(fields, outputPackage,
                no.sikt.graphitron.command.CarrierDsl.ENV_ACQUIRED),
            // Empty, and that is the overload's shape rather than a gap: the routine-write rows
            // are read from the fact store, which a model-only caller has none of. A coordinate that
            // writes through @routine fails the dispatch's drift guard by name here, which is the
            // signal to render it through a store-backed plan instead.
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows.empty());
    }

    /**
     * The model-only form for a caller whose producers catch into an outcome: the outcome types the
     * store would state, given as {@code errorChannels}, since a catch arm names its outcome type's
     * dispatch table from the store and a model-only caller has none.
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            String outputPackage, no.sikt.graphitron.emit.ErrorChannelRelation errorChannels) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, null, outputPackage, null,
            null,
            no.sikt.graphitron.plan.LauncherCommands.produceWithoutSchema(fields, outputPackage,
                no.sikt.graphitron.command.CarrierDsl.ENV_ACQUIRED),
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows.empty(),
            errorChannels);
    }

    /**
     * Canonical form. {@code graphitronSchema} is the classified schema, threaded so the
     * joined-table interface fetcher can read each participant's classified fields and the
     * tenant-routing emitter each field's binding; {@code null} for unit-tier model-only callers.
     * {@code commands} is the per-run method-command registry; the non-canonical overloads
     * default it to a per-call throwaway. {@code launchers} is the launcher relation the root
     * emission dispatches on and {@code routineWrites} the store's routine-write rows the two
     * {@code @routine}-writing mutation arms render from; the schema-free overloads derive the
     * launchers from the fields and pass no rows.
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            graphql.schema.GraphQLSchema assembled,
            String outputPackage,
            GraphitronSchema graphitronSchema,
            ChildField.NestingField dualWiring,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, assembled, outputPackage,
            graphitronSchema, dualWiring, launchers, routineWrites,
            no.sikt.graphitron.emit.ErrorChannelRelation.empty());
    }

    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            graphql.schema.GraphQLSchema assembled,
            String outputPackage,
            GraphitronSchema graphitronSchema,
            ChildField.NestingField dualWiring,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
            no.sikt.graphitron.emit.ErrorChannelRelation errorChannels) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, assembled, outputPackage,
            graphitronSchema, dualWiring, launchers, routineWrites, errorChannels,
            no.sikt.graphitron.emit.OutboxQuery.Rows.empty(),
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows.empty(),
            no.sikt.graphitron.emit.ServiceEmission.none());
    }

    /**
     * The canonical form with the store's {@code @outbox} rows and record accessors: each DML site
     * that writes a table asks {@code outboxes} for its coordinate and, on a row, writes the messages
     * beside the write, and a VALIDATION pre-step reads {@code recordAccessors} for the columns of a
     * jOOQ record parameter it can check. The overloads above pass none, a model-only caller having
     * no store.
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            graphql.schema.GraphQLSchema assembled,
            String outputPackage,
            GraphitronSchema graphitronSchema,
            ChildField.NestingField dualWiring,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
            no.sikt.graphitron.emit.ErrorChannelRelation errorChannels,
            no.sikt.graphitron.emit.OutboxQuery.Rows outboxes,
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors,
            no.sikt.graphitron.emit.ServiceEmission services) {
        return generateTypeSpec(typeName, parentTable, resultType, fields, assembled, outputPackage,
            graphitronSchema, dualWiring, launchers, routineWrites, no.sikt.graphitron.emit.RootFrame.Rows.empty(),
            errorChannels, outboxes, recordAccessors, services,
            no.sikt.graphitron.emit.ConnectionKeyShape.none(), no.sikt.graphitron.emit.ProjectionFlip.none());
    }

    /**
     * The canonical form over the build's connection key and the units the store emits in place of the
     * walk's, whose nesting fetchers it emits too; the overload above passes neither.
     */
    static TypeSpec generateTypeSpec(String typeName, TableRef parentTable,
            GraphitronType.ResultType resultType, List<GraphitronField> fields,
            graphql.schema.GraphQLSchema assembled,
            String outputPackage,
            GraphitronSchema graphitronSchema,
            ChildField.NestingField dualWiring,
            no.sikt.graphitron.plan.LauncherRelation launchers,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
            no.sikt.graphitron.emit.RootFrame.Rows rootFrames,
            no.sikt.graphitron.emit.ErrorChannelRelation errorChannels,
            no.sikt.graphitron.emit.OutboxQuery.Rows outboxes,
            no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors,
            no.sikt.graphitron.emit.ServiceEmission services,
            no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape,
            no.sikt.graphitron.emit.ProjectionFlip projectionFlip) {
        var fetchersRef = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).fetchers(typeName);
        var className = fetchersRef.simpleName();
        var builder = TypeSpec.classBuilder(className)
            .addModifiers(Modifier.PUBLIC);
        // The class this type's reified fetcher reads are referenced through (e.g.
        // FilmFetchers::title). Only the reified method is collected below; the registration value
        // FetcherEmitter pairs with it is emitted by FetcherRegistrationsEmitter, not here.
        var reifiedFetchersClass = ClassName.get(fetchersRef.packageName(), fetchersRef.simpleName());

        // Per-class scratchpad for deferred helper-method emission. Every emitter that writes a
        // graphitronContext(env) call obtains the CodeBlock through ctx.graphitronContextCall(),
        // which records the dependency; class assembly drains the set below to decide which
        // helper methods to materialise.
        var ctx = new TypeFetcherEmissionContext(typeName, graphitronSchema);
        ctx.setErrorChannels(errorChannels);
        ctx.setOutboxes(outboxes);
        ctx.setRecordAccessors(recordAccessors);
        ctx.setServices(services);
        ctx.setProjectionFlip(projectionFlip);
        ctx.setConnections(launchers.connections());
        // The walk reads the connection key for one question only, TenantDslEmitter.readsHandedDownKey.
        ctx.setConnectionKeyShape(connectionKeyShape);

        // When this type is a flipped Outcome payload (it owns a WrapperArm errors field), its
        // children receive a non-null Outcome as env.getSource(). DataLoader-backed data fields
        // (the record-sourced BatchedTableField arms, lookup-keyed or not)
        // arm-switch inside
        // their generated fetcher method: narrow Success, read the key off success.value(), and
        // return completedFuture(null) on the ErrorList arm. The same predicate drives the
        // registration-site routing in FetcherRegistrationsEmitter; FetcherEmitter.hasWrapperArmErrors
        // is the single home so the two sites cannot drift.
        boolean sourceIsOutcome = FetcherEmitter.hasWrapperArmErrors(fields);
        // The per-type parent-source binding every child-field fetcher builder that reads a
        // parent backing object consumes: the narrowing prelude and the source expression as one
        // value, so the pair cannot be minted apart. The shape fact mirrors the leaves' stored
        // sourceShape() (SourceShapeProjectionTest pins the projection both ways).
        var parentSource = ParentSourceBinding.of(
            parentTable != null
                ? no.sikt.graphitron.rewrite.model.SourceShape.Table
                : no.sikt.graphitron.rewrite.model.SourceShape.Record,
            sourceIsOutcome, outputPackage);

        // One decode-helper registry per <Type>Fetchers class: split rows-method and lookup-rows
        // filter sites that decode a @nodeId argument lift a per-class private static helper through
        // it. collectInto co-locates construct and drain onto this class's builder so a lifted
        // helper can never be silently dropped.
        CompositeDecodeHelperRegistry.collectInto(builder, outputPackage, registry -> {
        // The same collector the service slot emitter reads, so a @nodeId argument's decode and a
        // filter's decode of the same node type share one lifted body.
        ctx.setNodeIdDecodeHelpers(registry);
        for (var field : fields) {
            // A field the store owns is emitted from the store, or the emission throws; the store
            // says which, so no variant is named here.
            if (emitFromStore(ctx, builder, field, outputPackage)) {
                continue;
            }
            // A root read the store states whole is rendered off the store's values, launched through no
            // row, whatever leaf the walk gave its field.
            if (emitRootRead(ctx, builder, launchers, rootFrames, field, outputPackage)) {
                continue;
            }
            // A child connection the store loads, its keyed page rendered off the store's values,
            // launched through no row, whatever leaf the walk gave its field.
            if (emitChildLoad(ctx, builder, launchers, rootFrames.tenantType(), field.parentTypeName(), field.name(),
                    outputPackage)) {
                continue;
            }
            // A field of an object a producer hands its records to that reads them without a query, its
            // node id or the producer's errors, whatever leaf the walk gave it.
            if (emitHandedChild(ctx, builder, field.parentTypeName(), field.name(), outputPackage)) {
                continue;
            }
            // A routine read on the query root returning a payload, rendered off the store's rows.
            if (emitRoutinePayloadRead(ctx, builder, field, outputPackage)) {
                continue;
            }
            // A mutation root insert, rendered off the store's rows.
            if (emitInsert(ctx, builder, field, outputPackage)) {
                continue;
            }
            // A mutation root delete, rendered off the store's rows.
            if (emitDelete(ctx, builder, field, outputPackage)) {
                continue;
            }
            // A mutation root update, rendered off the store's rows.
            if (emitUpdate(ctx, builder, field, outputPackage)) {
                continue;
            }
            switch (field) {
                case ChildField.ColumnBackedField cf -> {
                    if (parentTable == null) {
                        // ColumnBackedField requires a table-backed parent — classifier invariant.
                        // The validator rejects this before generation; treat as a bug if reached.
                        throw new IllegalStateException(
                            "ColumnBackedField '" + cf.qualifiedName()
                            + "' classified on a non-table-backed parent — classifier invariant violated");
                    }
                    // The reified source-only read (single column, or the composite-key NodeId
                    // encode) is collected below via FetcherEmitter.bind (registered wrapped in
                    // LightFetcher); this arm emits no method itself.
                }
                case QueryField.QueryTableField qtf -> {
                    // Row-presence dispatch for the rest: the launcher producer mints a row for every
                    // QueryTableField coordinate the store does not render whole but a lookup, which the
                    // store renders or refuses, so absence is a drift bug.
                    var launcherRow = launchers.rowFor(qtf.parentTypeName(), qtf.name())
                        .orElseThrow(() -> new IllegalStateException(
                            "Graphitron generator bug (root launcher dispatch): root coordinate '"
                            + qtf.qualifiedName() + "' has no launcher row and the store renders no read for it;"
                            + " the producer's membership and this dispatch have drifted"));
                    builder.addMethod(buildQueryTableFetcher(ctx, qtf, launcherRow,
                        rootFrames.frameFor(qtf.parentTypeName(), qtf.name()), rootFrames.tenantType(), outputPackage));
                    builder.addMethod(no.sikt.graphitron.render.RootLauncherRenderer
                        .render(launcherRow, launchers.carrierDsl(), ctx.connections(), CodeBlock.of(""),
                            ctx.argPathHelpers()));
                }
                case ChildField.BatchedTableField btf -> {
                    // One fetcher builder for both source shapes: the stored
                    // source-shape fact gates the key lift and the record-arm prelude inside
                    // buildBatchedDataFetcher; the framing is shared.
                    var batchedRow = launchers.rowFor(btf.parentTypeName(), btf.name())
                        .orElseThrow(() -> new IllegalStateException(
                            "Graphitron generator bug (batched child dispatch): coordinate '"
                            + btf.qualifiedName() + "' has no launcher row;"
                            + " the producer's membership and this dispatch have drifted"));
                    builder.addMethod(buildBatchedDataFetcher(ctx, btf, btf.returnType(), btf.sourceKey(), btf.lift(), parentTable, resultType, parentSource, outputPackage, batchedRow,
                        presenceCollapse(ctx, btf)));
                    var dslDeclaration = TenantDslEmitter.routesByVoucher(ctx, btf.name())
                        ? TenantDslEmitter.vouchedRead(outputPackage)
                        : TenantDslEmitter.resolve(ctx, btf, outputPackage).declaration();
                    builder.addMethod(no.sikt.graphitron.render.RootLauncherRenderer
                        .render(batchedRow, launchers.carrierDsl(), ctx.connections(), dslDeclaration,
                            ctx.argPathHelpers()));
                    // The correlated-lookup row additionally owns the VALUES-building
                    // input-rows helper, named by the row's minted ref (one derivation with
                    // the body's call). The env-based variant reads args from
                    // env.getArgument(name): correct for a batched fetcher whose @lookupKey
                    // args live on the field itself (vs. the inline child-lookup path where
                    // args live on a parent's SelectedField). Identical for both source
                    // shapes; the row's source arm is the fork.
                    if (batchedRow.source()
                            instanceof no.sikt.graphitron.command.LaunchSource.CorrelatedLookupChain lookupChain) {
                        var lookupTableClass = GeneratorUtils.ResolvedTableNames
                            .of(btf.returnType().table(), btf.returnType().returnTypeName(), outputPackage)
                            .jooqTableClass();
                        builder.addMethod(no.sikt.graphitron.render.LookupRows.buildInputRowsMethod(
                            lookupChain.mapping(), lookupChain.inputRows().methodName(),
                            lookupTableClass, no.sikt.graphitron.render.LookupRows.ArgSource.ENV,
                            btf.name(), outputPackage));
                    }
                }
                // A node fetcher the store states renders from it; the walk's field otherwise.
                case QueryField.QueryNodeField f -> builder.addMethod(
                    launchers.nodeFetcherFor(f.parentTypeName(), f.name())
                        .map(node -> buildQueryNodeFetcher(node.fieldName(), outputPackage))
                        .orElseGet(() -> buildQueryNodeFetcher(f.name(), outputPackage)));
                case QueryField.QueryNodesField f -> builder.addMethod(
                    launchers.nodeFetcherFor(f.parentTypeName(), f.name())
                        .map(node -> buildQueryNodesFetcher(node.fieldName(), outputPackage))
                        .orElseGet(() -> buildQueryNodesFetcher(f.name(), outputPackage)));
                case QueryField.QueryTableInterfaceField f    -> {
                    var interfaceRow = launchers.rowFor(f.parentTypeName(), f.name())
                        .orElseThrow(() -> new IllegalStateException(
                            "Graphitron generator bug (root launcher dispatch): interface root coordinate '"
                            + f.qualifiedName() + "' has no launcher row;"
                            + " the producer's membership and this dispatch have drifted"));
                    builder.addMethod(buildQueryTableFetcher(ctx, f, interfaceRow,
                        rootFrames.frameFor(f.parentTypeName(), f.name()), rootFrames.tenantType(), outputPackage));
                    builder.addMethod(no.sikt.graphitron.render.RootLauncherRenderer
                        .render(interfaceRow, launchers.carrierDsl(), ctx.connections(), ctx.argPathHelpers()));
                }
                case QueryField.QueryInterfaceField f -> {
                    var participantFilters = participantFiltersByTypename(f.participantFilters());
                    var multiTable = launchers.multiTableFor(f.parentTypeName(), f.name());
                    if (multiTable.isPresent()) {
                        storeMultiTableMethods(ctx, multiTable.get(), registry, outputPackage).forEach(builder::addMethod);
                    } else if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitRootConnectionMethods(ctx, f.parentTypeName(), f.name(), f.participants(), participantFilters,
                                f.nodeIdArgDispatches(), registry, conn.defaultPageSize(), f.ordering(), outputPackage,
                                ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitMethods(ctx, f.parentTypeName(), f.name(), f.participants(), participantFilters,
                                f.nodeIdArgDispatches(), registry, f.returnType().wrapper().isList(), f.ordering(),
                                outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                case QueryField.QueryUnionField f -> {
                    var participantFilters = participantFiltersByTypename(f.participantFilters());
                    var multiTable = launchers.multiTableFor(f.parentTypeName(), f.name());
                    if (multiTable.isPresent()) {
                        storeMultiTableMethods(ctx, multiTable.get(), registry, outputPackage).forEach(builder::addMethod);
                    } else if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitRootConnectionMethods(ctx, f.parentTypeName(), f.name(), f.participants(), participantFilters,
                                f.nodeIdArgDispatches(), registry, conn.defaultPageSize(), f.ordering(), outputPackage,
                                ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitMethods(ctx, f.parentTypeName(), f.name(), f.participants(), participantFilters,
                                f.nodeIdArgDispatches(), registry, f.returnType().wrapper().isList(), f.ordering(),
                                outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                // Both @routine-writing shapes render from their store rows, a frame around a body.
                // What rides beside them are per-class collectors (the arg-path helpers, the
                // request-context seam), drains rather than decisions: an
                // emitted call and the helper it names have to land on one class together.
                case MutationField.MutationRoutineWriteField f ->
                    renderRoutineWrite(ctx, builder, f, routineWrites, outputPackage);
                case MutationField.MutationRoutineWriteRecordField f ->
                    renderRoutineWrite(ctx, builder, f, routineWrites, outputPackage);
                // ColumnBackedReferenceField: inline projection via the type's $project unit
                // (plain-value compaction); the read of that aliased projection is reified by
                // FetcherEmitter.bind and collected below. The validator rejects the
                // NodeIdEncodeKeys (every arity) and condition-join shapes ahead of generation;
                // no per-shape carve-out is needed here.
                case ChildField.ColumnBackedReferenceField ignored -> { }
                // ChildField.TableField (lookup-keyed or not): inline projection via
                // the type's $project unit; the alias-pickup read is reified by
                // FetcherEmitter.bind and collected below.
                case ChildField.TableField ignored              -> { }
                case ChildField.TableInterfaceField f           -> builder.addMethod(buildTableInterfaceFieldFetcher(ctx, f, outputPackage));
                case ChildField.BatchedTableInterfaceField f -> {
                    // The batched twin: the plain batched child's entry point verbatim (the
                    // source shape is Table, so the key lift is the wrap-driven column
                    // projection and the prelude is empty) over the launcher's discriminated
                    // correlated rows method.
                    var interfaceBatchedRow = launchers.rowFor(f.parentTypeName(), f.name())
                        .orElseThrow(() -> new IllegalStateException(
                            "Graphitron generator bug (batched interface child dispatch): coordinate '"
                            + f.qualifiedName() + "' has no launcher row;"
                            + " the producer's membership and this dispatch have drifted"));
                    builder.addMethod(buildBatchedDataFetcher(ctx, f, f.returnType(), f.sourceKey(),
                        f.lift(), parentTable, resultType, parentSource, outputPackage,
                        interfaceBatchedRow, CodeBlock.of("")));
                    builder.addMethod(no.sikt.graphitron.render.RootLauncherRenderer.render(
                        interfaceBatchedRow, launchers.carrierDsl(), ctx.connections(),
                        TenantDslEmitter.resolve(ctx, f, outputPackage).declaration(),
                        ctx.argPathHelpers()));
                }
                // ParticipantColumnReferenceField: the value is materialised in the parent record by
                // the enclosing TableInterfaceField fetcher's discriminator-gated correlated
                // subselect; the read of it back is reified by FetcherEmitter.bind into a named
                // source-only method (wrapped in LightFetcher), collected below. No-op arm here.
                case ChildField.ParticipantColumnReferenceField ignored -> { }
                // The @service-carrier ID sibling: the Outcome/source narrowing + node-key
                // read + NodeId encode is likewise reified by FetcherEmitter.bind into a named env
                // method, collected below. No-op arm here.
                case ChildField.SingleRecordIdField ignored -> { }
                // Inline polymorphic children: single cardinality, plus the degenerate
                // all-unbound set at any cardinality (its connection form emits the root
                // fetcher shape with no filters, exactly as before the delivery split).
                case ChildField.InterfaceField f -> {
                    if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitRootConnectionMethods(ctx, f.parentTypeName(), f.name(), f.participants(), Map.of(),
                                List.of(), registry, conn.defaultPageSize(), java.util.Optional.empty(), outputPackage,
                                ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitInlineMethods(ctx, f.name(), f.participants(), f.participantJoinPaths(),
                                f.sourceKey(), f.parentKeyLift(), f.parentKeyOwnerTable(), f.parentResultType(),
                                f.returnType().wrapper().isList(), ErrorArmAnswer.of(f.returnType().wrapper()),
                                parentSource, outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                case ChildField.UnionField f -> {
                    if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitRootConnectionMethods(ctx, f.parentTypeName(), f.name(), f.participants(), Map.of(),
                                List.of(), registry, conn.defaultPageSize(), java.util.Optional.empty(), outputPackage,
                                ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitInlineMethods(ctx, f.name(), f.participants(), f.participantJoinPaths(),
                                f.sourceKey(), f.parentKeyLift(), f.parentKeyOwnerTable(), f.parentResultType(),
                                f.returnType().wrapper().isList(), ErrorArmAnswer.of(f.returnType().wrapper()),
                                parentSource, outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                // Batched polymorphic children: the DataLoader delivery. The rows-method name
                // is a GeneratedUnits ref (the scheme with no row behind it, the orderBy-helper
                // precedent for emitted-but-uncommitted methods); the emitter reads the leaf's
                // minted LoaderRegistration for the load dispatch instead of re-deriving it.
                case ChildField.BatchedInterfaceField f -> {
                    var rowsName = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)
                        .rowsMethod(f.parentTypeName(), f.name()).methodName();
                    if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitBatchedConnectionMethods(ctx, f, rowsName, f.participants(), f.participantJoinPaths(),
                                conn.defaultPageSize(), f.parentKeyLift(), f.parentKeyOwnerTable(),
                                f.parentResultType(), ErrorArmAnswer.of(f.returnType().wrapper()), parentSource,
                                outputPackage, ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitBatchedListMethods(ctx, f, rowsName, f.participants(), f.participantJoinPaths(),
                                f.parentKeyLift(), f.parentKeyOwnerTable(), f.parentResultType(),
                                ErrorArmAnswer.of(f.returnType().wrapper()), parentSource, outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                case ChildField.BatchedUnionField f -> {
                    var rowsName = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)
                        .rowsMethod(f.parentTypeName(), f.name()).methodName();
                    if (f.returnType().wrapper() instanceof no.sikt.graphitron.rewrite.model.FieldWrapper.Connection conn) {
                        MultiTablePolymorphicEmitter
                            .emitBatchedConnectionMethods(ctx, f, rowsName, f.participants(), f.participantJoinPaths(),
                                conn.defaultPageSize(), f.parentKeyLift(), f.parentKeyOwnerTable(),
                                f.parentResultType(), ErrorArmAnswer.of(f.returnType().wrapper()), parentSource,
                                outputPackage, ctx.connectionAt(f.parentTypeName(), f.name()))
                            .forEach(builder::addMethod);
                    } else {
                        MultiTablePolymorphicEmitter
                            .emitBatchedListMethods(ctx, f, rowsName, f.participants(), f.participantJoinPaths(),
                                f.parentKeyLift(), f.parentKeyOwnerTable(), f.parentResultType(),
                                ErrorArmAnswer.of(f.returnType().wrapper()), parentSource, outputPackage)
                            .forEach(builder::addMethod);
                    }
                }
                case ChildField.NestingField ignored            -> { /* source passthrough reified by FetcherEmitter.bind, collected below */ }
                // Inline @pivot: projection via the coordinate's pivot $project unit (the multiset
                // arm); the multiset unwrap read is reified by FetcherEmitter.bind, collected below.
                case ChildField.PivotField ignored              -> { }
                // A projection slot's by-name read is reified by FetcherEmitter.bind on the
                // projection type's own Fetchers class (collectNestedFetcherClasses); no-op here.
                case ChildField.PivotSlotField ignored          -> { }
                case ChildField.BatchedPivotField f -> {
                    var pivotRow = launchers.rowFor(f.parentTypeName(), f.name())
                        .orElseThrow(() -> new IllegalStateException(
                            "Graphitron generator bug (batched pivot child dispatch): coordinate '"
                            + f.qualifiedName() + "' has no launcher row;"
                            + " the producer's membership and this dispatch have drifted"));
                    builder.addMethod(buildPivotBatchedDataFetcher(ctx, f, parentTable, outputPackage, pivotRow.unit().methodName()));
                    builder.addMethod(no.sikt.graphitron.render.RootLauncherRenderer
                        .render(pivotRow, launchers.carrierDsl(), ctx.connections(),
                            TenantDslEmitter.resolve(ctx, f, outputPackage).declaration(),
                            ctx.argPathHelpers()));
                }
                case ChildField.RecordReadField ignored         -> { /* locator read reified by FetcherEmitter.bind, collected below */ }
                // The @service record-composite carrier's data field: the Outcome/source
                // narrowing + verbatim projection of the producer's composite record(s) is reified by
                // FetcherEmitter.bind into a named (DataFetchingEnvironment env) method, collected below.
                case ChildField.RecordCompositeField ignored    -> { /* source passthrough reified by FetcherEmitter.bind, collected below */ }
                case ChildField.ComputedField ignored           -> { /* alias-pickup read reified by FetcherEmitter.bind; projected via the type's $project unit */ }
                case ChildField.ErrorsField ignored             -> { /* the Outcome's error arm, reified by FetcherEmitter.bind */ }
                // Cannot occur — filtered by generateForType before dispatch
                case InputField ignored ->
                    throw new AssertionError("InputField in type dispatch: " + ignored.qualifiedName());
                case GraphitronField.UnclassifiedField _, GraphitronField.StoreOwnedField _ ->
                    throw new AssertionError(field.getClass().getSimpleName() + " in type dispatch: "
                        + field.qualifiedName());
            }
            // Reify the inline / light reads onto this class. A dual-shape coordinate (reached both as a
            // nesting projection and a class-backed accessor) reifies the source-shape dispatch method,
            // paired 1:1 with the reference FetcherRegistrationsEmitter emits from the same bindDualShape
            // call; every other coordinate reifies through bind(), which returns Reified for exactly the
            // variants the switch above handles with a no-method arm (column reads, source passthroughs,
            // the errors transports, the single-record carriers) and Inline for the method-backed ones,
            // so there is no double-emission.
            // A nesting field of a unit the store emits reads the row as that unit writes it, so the store
            // emits its fetcher, under the name the registration refers to. The store says which, so no
            // variant is named here.
            var storeNesting = ctx.projectionFlip().nesting(field.qualifiedName());
            // A nesting field reaching a type a construct builds hands its children the record, built from
            // the slots its unit selects; the generator refused one whose unit the store holds back.
            if (storeNesting.isPresent()) {
                var nesting = storeNesting.get();
                builder.addMethod(ctx.projectionFlip().builds(field.qualifiedName())
                    .map(built -> no.sikt.graphitron.emit.ProjectionEmitter.constructFetcher(outputPackage, nesting,
                        built, nesting.slots()))
                    .orElseGet(() -> no.sikt.graphitron.emit.ProjectionEmitter.nestingFetcher(outputPackage, nesting)));
                continue;
            }
            var binding = dualShapeBinding(graphitronSchema, typeName, field, reifiedFetchersClass,
                resultType, outputPackage, dualWiring);
            if (binding == null) {
                binding = FetcherEmitter.bind(graphitronSchema, field, reifiedFetchersClass, parentTable, resultType,
                    outputPackage, parentSource);
            }
            if (binding instanceof FetcherEmitter.FetcherBinding.Reified reified) {
                builder.addMethod(reified.method());
            }
        }
        });

        // Companion methods declared by field-body emitters drain onto the class before the
        // helper drain below.
        ctx.drainCompanionMethods().forEach(builder::addMethod);

        // Nested-argument descents any @routine dot-path binding on this class registered. Drained
        // after the companion methods, which may themselves register one.
        ctx.argPathHelpers().emit().forEach(builder::addMethod);

        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.GRAPHITRON_CONTEXT)) {
            builder.addMethod(buildGraphitronContextHelper(outputPackage));
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.WITHOUT_GENERATOR)) {
            builder.addMethod(MultiTablePolymorphicEmitter.buildWithoutGeneratorHelper());
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.OUTBOX_JSON_VALUE)) {
            builder.addMethod(no.sikt.graphitron.emit.OutboxEmitter.jsonValueHelper());
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.OCCURRENCE)) {
            builder.addMethod(no.sikt.graphitron.emit.OccurrenceDispatch.helper());
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.HANDED)) {
            builder.addMethod(no.sikt.graphitron.emit.HandedChildEmitter.handedHelper(
                handedRuntime(ctx, new no.sikt.graphitron.plan.GeneratedUnits(outputPackage), outputPackage)));
        }

        // Emit orderBy helper methods for fields with a dynamic @orderBy argument. Covers
        // QueryTableField (root connection + list fetchers) and every list-payload
        // BatchedTableField arm (the per-parent paginated rows method and the plain and
        // lookup-keyed batched lists). The method
        // name derives through the naming vocabulary, the same formula the launcher producer
        // mints onto Ordering.Helper refs, so the helper and its command-side callers cannot
        // disagree (the unmigrated fetcher bodies still spell the call inline through
        // buildOrderByCode until their own migration).
        var namingVocabulary = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        // The method behind each path: sort key this class's orders call: the launcher rows'
        // (minted on the rows) and the @orderBy helpers' (collected as each helper is emitted).
        var sortKeyMethods = launcherSortKeyMethods(typeName, fields, launchers);
        for (var field : fields) {
            if (launchers.rootReadFor(typeName, field.name()).isPresent()) {
                // A root the store renders picks its order by its own dispatch, calling no helper.
                continue;
            } else if (field instanceof QueryField.QueryTableField qtf
                    && qtf.orderBy() instanceof OrderBySpec.Argument arg) {
                var tableRef = qtf.returnType().table();
                var names = GeneratorUtils.ResolvedTableNames.of(tableRef, qtf.returnType().returnTypeName(), outputPackage);
                var sortKeys = sortKeyNames(typeName, qtf.name(), outputPackage);
                builder.addMethod(buildOrderByHelperMethod(
                    namingVocabulary.orderByHelperMethod(typeName, qtf.name()).methodName(),
                    arg, names, tableRef, outputPackage, sortKeys));
                collectSortKeyMethods(sortKeyMethods, helperOrders(arg), sortKeys);
            } else if (field instanceof QueryField.QueryTableInterfaceField qtif
                    && qtif.orderBy() instanceof OrderBySpec.Argument arg) {
                // The interface root's launcher references the same minted helper ref as the
                // table root's; before the launcher migration the legacy body spelled the call
                // inline while nothing emitted the helper, so an @orderBy argument on this
                // coordinate produced uncompilable output. Emitting it here closes that gap.
                var tableRef = qtif.returnType().table();
                var names = GeneratorUtils.ResolvedTableNames.of(tableRef, qtif.returnType().returnTypeName(), outputPackage);
                var sortKeys = sortKeyNames(typeName, qtif.name(), outputPackage);
                builder.addMethod(buildOrderByHelperMethod(
                    namingVocabulary.orderByHelperMethod(typeName, qtif.name()).methodName(),
                    arg, names, tableRef, outputPackage, sortKeys));
                collectSortKeyMethods(sortKeyMethods, helperOrders(arg), sortKeys);
            } else if (field instanceof ChildField.BatchedTableInterfaceField btif
                    && btif.orderBy() instanceof OrderBySpec.Argument arg) {
                // The batched discriminated child orders the whole batch through the launcher's
                // Ordering.Helper arm, which calls the same minted ref; emit it here, exactly as
                // the interface root's arm above does for its own coordinate.
                var tableRef = btif.returnType().table();
                var names = GeneratorUtils.ResolvedTableNames.of(tableRef, btif.returnType().returnTypeName(), outputPackage);
                var sortKeys = sortKeyNames(typeName, btif.name(), outputPackage);
                builder.addMethod(buildOrderByHelperMethod(
                    namingVocabulary.orderByHelperMethod(typeName, btif.name()).methodName(),
                    arg, names, tableRef, outputPackage, sortKeys));
                collectSortKeyMethods(sortKeyMethods, helperOrders(arg), sortKeys);
            } else if (field instanceof ChildField.BatchedTableField btf
                    && !btf.emitsSingleRecordPerKey()
                    && btf.orderBy() instanceof OrderBySpec.Argument arg) {
                // Gated on the predicate the launcher itself forks on, not on the wrapper. Every
                // batched arm whose payload is a list — the connection one and the plain and
                // lookup-keyed list ones alike — projects the coordinate's ordering into its
                // command row, and OrderingBlock.declareSortView spells the helper call for both
                // Ordering arms, so a wrapper gate would leave a batched list carrying an
                // @orderBy argument calling a method this class never wrote. The
                // one-record-per-key arm carries no ordering, so it needs no helper, and reading
                // the same predicate keeps the two sites from disagreeing about which arm it is.
                var tableRef = btf.returnType().table();
                var names = GeneratorUtils.ResolvedTableNames.of(tableRef, btf.returnType().returnTypeName(), outputPackage);
                var sortKeys = sortKeyNames(typeName, btf.name(), outputPackage);
                builder.addMethod(buildOrderByHelperMethod(
                    namingVocabulary.orderByHelperMethod(typeName, btf.name()).methodName(),
                    arg, names, tableRef, outputPackage, sortKeys));
                collectSortKeyMethods(sortKeyMethods, helperOrders(arg), sortKeys);
            }
        }

        for (var sortKey : sortKeyMethods.entrySet()) {
            builder.addMethod(no.sikt.graphitron.render.SortKeyFragments.method(sortKey.getKey(), sortKey.getValue(), outputPackage));
        }

        // Emit list-shape scatterByIdx helper whenever any plain-list-cardinality Split* or
        // record-backed batched field is present that the store does not load. Single-cardinality
        // fields use scatterSingleByIdx; Connection-cardinality fields use scatterConnectionByIdx.
        boolean hasListSplitField = fields.stream().anyMatch(f ->
            (f instanceof ChildField.BatchedTableInterfaceField btif
                && btif.returnType().wrapper() instanceof FieldWrapper.List
            || f instanceof ChildField.BatchedTableField btf
                && (btf.returnType().wrapper() instanceof FieldWrapper.List
                    || (btf.lookup().isKeyed()
                        && btf.sourceShape() == no.sikt.graphitron.rewrite.model.SourceShape.Record)))
                && launchers.childLoadFor(f.parentTypeName(), f.name()).isEmpty());
        if (hasListSplitField) {
            builder.addMethod(SplitRowsMethodEmitter.buildScatterByIdxHelper());
        }

        // Single-cardinality sibling: scatterSingleByIdx returns List<Record> (one slot per key,
        // null where no match) rather than List<List<Record>>. Gated on the BatchKeyField
        // capability emitsSingleRecordPerKey, which folds two structurally unrelated triggers
        // (single-cardinality batched fields, the loadMany accessor-arity dispatch) onto
        // one uniform answer; any variant whose rows method emits one record per key reaches
        // this gate by implementing the capability, with no extra disjunct here.
        boolean hasSingleRecordPerKeyField = fields.stream()
            .anyMatch(f -> f instanceof BatchKeyField bkf && bkf.emitsSingleRecordPerKey());
        if (hasSingleRecordPerKeyField) {
            builder.addMethod(SplitRowsMethodEmitter.buildScatterSingleByIdxHelper());
        }

        // Connection-cardinality sibling: scatterConnectionByIdx hands each per-parent bucket and
        // its count slot to the rows method's builder of the field's connection class.
        boolean hasConnectionSplitField = fields.stream().anyMatch(f ->
            (f instanceof ChildField.BatchedTableField btf
                    && btf.returnType().wrapper() instanceof FieldWrapper.Connection
                || f instanceof ChildField.BatchedTableInterfaceField btif
                    && btif.returnType().wrapper() instanceof FieldWrapper.Connection)
                && launchers.childLoadFor(f.parentTypeName(), f.name()).isEmpty());
        if (hasConnectionSplitField) {
            builder.addMethod(SplitRowsMethodEmitter.buildScatterConnectionByIdxHelper());
        }

        // emptyScatter is needed whenever @lookupKey input can be empty at request time, which
        // is exactly the keyed-lookup batched reads; plain batched fields never use the
        // empty-input short-circuit.
        boolean hasSplitLookupField = fields.stream().anyMatch(f ->
            f instanceof ChildField.BatchedTableField btf
                && btf.lookup().isKeyed());
        if (hasSplitLookupField) {
            builder.addMethod(SplitRowsMethodEmitter.buildEmptyScatterHelper());
        }

        // parentKeyCellValue is the RowN-key scalar extraction used by the parent-input VALUES
        // cells: RowN keys expose their cells only as Fields, so the bind Param's value is
        // recovered through this per-class helper. Emitted iff any field on this class emits a
        // Row-keyed parent-input rows method; RecordN-keyed fields read k.valueN() directly.
        boolean hasRowKeyedParentInput = fields.stream()
            .filter(f -> launchers.childLoadFor(f.parentTypeName(), f.name()).isEmpty())
            .anyMatch(TypeFetcherGenerator::emitsRowKeyedParentInputRowsMethod);
        if (hasRowKeyedParentInput) {
            builder.addMethod(SplitRowsMethodEmitter.buildParentKeyCellValueHelper());
        }

        var typeSpec = builder.build();
        assertNoDuplicateHelperSignatures(className, typeSpec);
        return typeSpec;
    }

    /**
     * Generation-time backstop: assert that no two methods on the assembled {@code <Type>Fetchers}
     * class share a Java signature (name plus parameter-type list). It never fires on valid input; it
     * turns a helper-name collision, which would make the emitted output silently uncompilable, into a
     * loud generator failure, and stays at generation time because it guards a generator naming
     * decision, not a classifier fact.
     */
    private static void assertNoDuplicateHelperSignatures(String className, TypeSpec typeSpec) {
        var seen = new java.util.HashSet<String>();
        for (var method : typeSpec.methodSpecs()) {
            var signature = new StringBuilder(method.name()).append('(');
            for (var param : method.parameters()) {
                signature.append(param.type()).append(',');
            }
            signature.append(')');
            if (!seen.add(signature.toString())) {
                throw new IllegalStateException(
                    "Two helper methods on generated class '" + className + "' share the signature "
                    + signature + "; the emitted output would not compile. Two helper naming sites "
                    + "chose the same name.");
            }
        }
    }

    /**
     * Whether this field's emit includes a rows method that materialises its DataLoader keys
     * into a parent-input {@code VALUES} table from {@code RowN}-shaped keys — the gate for the
     * per-class {@code parentKeyCellValue} helper (see
     * {@link SplitRowsMethodEmitter#buildParentKeyCellValueHelper()}). Mirrors the emission
     * routing above: the four split/record prelude variants always emit the parent-input rows
     * method; the polymorphic child fields only on the batched (list / connection) arms with at
     * least one table-bound participant.
     */
    private static boolean emitsRowKeyedParentInputRowsMethod(GraphitronField field) {
        return switch (field) {
            case ChildField.BatchedTableField f -> f.sourceKey().wrap() instanceof SourceKey.Wrap.Row;
            case ChildField.BatchedPivotField f -> f.sourceKey().wrap() instanceof SourceKey.Wrap.Row;
            case ChildField.BatchedTableInterfaceField f -> f.sourceKey().wrap() instanceof SourceKey.Wrap.Row;
            // Batched delivery and a table-bound participant are both leaf identity after the
            // polymorphic delivery split, so only the key wrap is left to read.
            case ChildField.BatchedInterfaceField f -> f.sourceKey().wrap() instanceof SourceKey.Wrap.Row;
            case ChildField.BatchedUnionField f -> f.sourceKey().wrap() instanceof SourceKey.Wrap.Row;
            default -> false;
        };
    }

    /** The names a store root read calls by, as the units that render them name them. */
    private static no.sikt.graphitron.emit.RootReadEmitter.Names rootReadNames(
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage) {
        return new no.sikt.graphitron.emit.RootReadEmitter.Names() {
            @Override
            public String outputPackage() {
                return outputPackage;
            }

            @Override
            public String launcherMethod(String parentType, String fieldName) {
                return no.sikt.graphitron.emit.FieldHelperNames.rows(fieldName);
            }

            @Override
            public ClassName conditionsClass(String parentType) {
                var unit = units.conditions(parentType);
                return ClassName.get(unit.packageName(), unit.simpleName());
            }

            @Override
            public String conditionMethod(String parentType, String fieldName) {
                return units.conditionMethod(parentType, fieldName).methodName();
            }

            @Override
            public String facetBaseConditionMethod(String parentType, String fieldName) {
                return units.facetBaseConditionMethod(parentType, fieldName).methodName();
            }

            @Override
            public String facetConditionMethod(String parentType, String fieldName, String facet) {
                return units.facetConditionMethod(parentType, fieldName, facet).methodName();
            }

            @Override
            public ClassName projectionUnit(String typeName) {
                var unit = units.typeClass(typeName);
                return ClassName.get(unit.packageName(), unit.simpleName());
            }

            @Override
            public ClassName selectionOccurrences() {
                var unit = units.selectionOccurrences();
                return ClassName.get(unit.packageName(), unit.simpleName());
            }

            @Override
            public ClassName connectionHelper() {
                var unit = units.connectionHelper();
                return ClassName.get(unit.packageName(), unit.simpleName());
            }

        };
    }

    /**
     * Renders the root read at {@code field}'s coordinate where the store reads it whole: the fetcher, a
     * frame around a call to the body, and the body RootReadEmitter renders. Whether it does is the
     * store's answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitRootRead(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            no.sikt.graphitron.plan.LauncherRelation launchers, no.sikt.graphitron.emit.RootFrame.Rows rootFrames,
            GraphitronField field, String outputPackage) {
        var rootRead = launchers.rootReadFor(field.parentTypeName(), field.name());
        if (rootRead.isEmpty()) {
            return false;
        }
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var names = rootReadNames(units, outputPackage);
        var root = rootRead.get();
        var connection = root.pageSize() == null ? null
            : ctx.connections().at(field.parentTypeName(), field.name());
        builder.addMethod(buildRootReadFetcher(ctx, field, root, names,
            connection, rootFrames.frameFor(field.parentTypeName(), field.name()), rootFrames.tenantType(),
            outputPackage));
        var rendered = no.sikt.graphitron.emit.RootReadEmitter.render(root, names, connection);
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
        return true;
    }

    /**
     * Renders the child connection or list at {@code field}'s coordinate where the store loads it: the
     * batched frame around a call to the keyed read {@link no.sikt.graphitron.emit.ChildLoadEmitter}
     * renders, a connection on the connection class the store states for it and a list as its records,
     * and beside it the read's participant helpers. A field read at several occurrences has a frame and
     * a read per occurrence, and its fetcher chooses one by the execution path
     * ({@link no.sikt.graphitron.emit.OccurrenceDispatch}). Whether it renders is the store's answer, so
     * no leaf the walk gave the field is consulted.
     */
    private static boolean emitChildLoad(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            no.sikt.graphitron.plan.LauncherRelation launchers, Optional<String> tenantType, String typeName,
            String fieldName, String outputPackage) {
        var loads = launchers.childLoadsFor(typeName, fieldName);
        if (loads.isEmpty()) {
            return false;
        }
        if (loads.size() == 1) {
            emitChildLoad(ctx, builder, tenantType, typeName, fieldName, loads.getFirst(), fieldName, outputPackage);
            return true;
        }
        var arms = new ArrayList<no.sikt.graphitron.emit.OccurrenceDispatch.Arm>();
        for (var load : loads) {
            String frameName = no.sikt.graphitron.emit.OccurrenceDispatch.methodName(fieldName, load.coordinate());
            emitChildLoad(ctx, builder, tenantType, typeName, fieldName, load, frameName, outputPackage);
            arms.add(new no.sikt.graphitron.emit.OccurrenceDispatch.Arm(load.coordinate(), frameName));
        }
        builder.addMethod(no.sikt.graphitron.emit.OccurrenceDispatch.dispatch(typeName, fieldName, arms));
        ctx.requestOccurrence();
        return true;
    }

    /** One occurrence's frame, named {@code frameName}, and the keyed read it calls. */
    private static void emitChildLoad(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            Optional<String> tenantType, String typeName, String fieldName,
            no.sikt.graphitron.emit.ChildLoadQuery.Load load, String frameName, String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var names = rootReadNames(units, outputPackage);
        var connection = load.shape() == no.sikt.graphitron.emit.ChildLoadQuery.Shape.CONNECTION
            ? ctx.connections().at(typeName, fieldName) : null;
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        var record = ClassName.get("org.jooq", "Record");
        var listOfRecords = ParameterizedTypeName.get(ClassName.get(List.class), record);
        // What the field answers: the one row, the rows, or the connection's page.
        TypeName valueType = load.single() ? record : load.list() ? listOfRecords
            : no.sikt.graphitron.emit.ConnectionConstruction.classOf(names.connectionHelper(), connection);
        var empty = load.single() ? CodeBlock.of("null") : load.list() ? CodeBlock.of("$T.of()", List.class)
            : no.sikt.graphitron.emit.ConnectionConstruction.empty(names.connectionHelper(), connection);
        String bodyName = no.sikt.graphitron.emit.ChildLoadEmitter.bodyName(frameName);
        var call = new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, bodyName);
        var frameConnection = no.sikt.graphitron.emit.FrameConnections.of(load.frame().orElseThrow(), load.connection(), false,
            tenantType, routing(outputPackage), load.coordinate(), Optional.of(empty));
        if (frameConnection instanceof no.sikt.graphitron.emit.FrameEmitter.Connection.Scattered) {
            // Every tenant's rows, each stamped with its tenant, and a marker for each tenant that failed.
            valueType = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(Object.class));
        }
        if (load.manyKeys()) {
            // Each record the parent hands is a key of its own, the answers gathered into the field's value.
            var gather = load.single() ? no.sikt.graphitron.emit.FrameEmitter.Gather.FIRST
                : load.slotted() ? no.sikt.graphitron.emit.FrameEmitter.Gather.ROW_PER_KEY_IN_PLACE
                : no.sikt.graphitron.emit.FrameEmitter.Gather.CONCATENATED;
            builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.renderManyKeys(load.frame().orElseThrow(), frameName, valueType,
                call, frameRuntime(ctx, units), frameConnection,
                new no.sikt.graphitron.emit.FrameEmitter.ManyKeys(
                    no.sikt.graphitron.emit.ChildLoadEmitter.valueType(load, names, connection), gather)));
        } else {
            builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.render(load.frame().orElseThrow(), frameName, valueType, call,
                frameRuntime(ctx, units), true, false, frameConnection));
        }
        var rendered = no.sikt.graphitron.emit.ChildLoadEmitter.render(load, names, connection, bodyName);
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
    }

    /**
     * Renders the routine read at {@code field}'s coordinate where the store states it returning a
     * payload: the frame around a call to the body RoutinePayloadEmitter renders, on the connection the
     * store states for the read, and the body's node id decode helpers. Whether it does is the store's
     * answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitRoutinePayloadRead(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            GraphitronField field, String outputPackage) {
        var rows = ctx.services().routinePayloads();
        var read = rows.readAt(field.parentTypeName(), field.name());
        if (read.isEmpty()) {
            return false;
        }
        var row = read.get();
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        String bodyName = no.sikt.graphitron.emit.FieldHelperNames.call(field.name());
        var rendered = no.sikt.graphitron.emit.RoutinePayloadEmitter.body(row, rows, bodyName,
            new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage));
        var frame = rows.frameFor(row);
        builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.render(frame,
            units.fetcherEntryMethod(ctx.parentTypeName(), field.name()).methodName(),
            rendered.body().returnType(), new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, bodyName),
            frameRuntime(ctx, units), true, false,
            no.sikt.graphitron.emit.FrameConnections.of(frame, rows.connectionFor(row), false,
                rows.tenantType(), routing(outputPackage), row.coordinate())));
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
        return true;
    }

    /**
     * Renders the insert at {@code field}'s coordinate, where the store states one: the frame around a
     * call to the body {@link no.sikt.graphitron.emit.InsertEmitter} renders, on the connection the store
     * states for the insert; beside it the body, the record build and the lifts, the methods the payload's
     * fields read the written rows through, and the {@code @outbox} companions. Around reaching its
     * connection the frame registers the field's failure companion first, and once it has the
     * connection checks the strings the input writes against their columns' declared lengths. Whether
     * it renders is the store's answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitInsert(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            GraphitronField field, String outputPackage) {
        var rows = ctx.services().inserts();
        var found = rows.at(field.parentTypeName(), field.name());
        if (found.isEmpty()) {
            return false;
        }
        var row = found.get();
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        var fieldOutbox = ctx.outboxFor(field.name());
        var outbox = fieldOutbox.withRow(fieldOutbox.row()
            .filter(r -> r.producer() instanceof no.sikt.graphitron.emit.OutboxQuery.Write));
        var rendered = no.sikt.graphitron.emit.InsertEmitter.render(row, fetchers, outbox,
            new no.sikt.graphitron.emit.InsertEmitter.Runtime(outputPackage, className(units.selectionOccurrences()),
                type -> className(units.typeClass(type)),
                new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                    no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage),
                outboxRuntime(outputPackage), rootReadNames(units, outputPackage)));
        rendered.companions().forEach(ctx::addCompanionMethod);
        if (rendered.readsJsonValue()) {
            ctx.requestOutboxJsonValue();
        }
        var frame = rows.frameFor(row);
        var valueType = rendered.body().returnType();
        var steps = new no.sikt.graphitron.emit.FrameEmitter.RootSteps(
            failureRegistration(ctx, field.name(), outputPackage),
            insertLengthCheck(row, frame, valueType, outputPackage));
        builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.render(frame,
            units.fetcherEntryMethod(ctx.parentTypeName(), field.name()).methodName(), valueType,
            new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, rendered.body().name()),
            frameRuntime(ctx, units), true, false,
            no.sikt.graphitron.emit.FrameConnections.of(frame, rows.connectionFor(row.coordinate()), false,
                rows.tenantType(), routing(outputPackage), field.parentTypeName() + "." + field.name()),
            CodeBlock.of(""), steps));
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
        return true;
    }

    /**
     * Renders the delete at {@code field}'s coordinate, where the store states one: the frame around a
     * call to the body {@link no.sikt.graphitron.emit.DeleteEmitter} renders, on the connection the store
     * states for the delete; beside it the body, the record build, the methods the payload's id fields
     * encode the answered rows through, and the {@code @outbox} companions. Around reaching its
     * connection the frame registers the field's failure companion first. Whether it renders is the
     * store's answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitDelete(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            GraphitronField field, String outputPackage) {
        var rows = ctx.services().deletes();
        var found = rows.at(field.parentTypeName(), field.name());
        if (found.isEmpty()) {
            return false;
        }
        var row = found.get();
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        var fieldOutbox = ctx.outboxFor(field.name());
        var outbox = fieldOutbox.withRow(fieldOutbox.row()
            .filter(r -> r.producer() instanceof no.sikt.graphitron.emit.OutboxQuery.Write));
        var rendered = no.sikt.graphitron.emit.DeleteEmitter.render(row, outbox,
            new no.sikt.graphitron.emit.DeleteEmitter.Runtime(outputPackage,
                new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                    no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage),
                outboxRuntime(outputPackage)));
        rendered.companions().forEach(ctx::addCompanionMethod);
        if (rendered.readsJsonValue()) {
            ctx.requestOutboxJsonValue();
        }
        var frame = rows.frameFor(row);
        var valueType = rendered.body().returnType();
        var steps = new no.sikt.graphitron.emit.FrameEmitter.RootSteps(
            failureRegistration(ctx, field.name(), outputPackage), CodeBlock.of(""));
        builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.render(frame,
            units.fetcherEntryMethod(ctx.parentTypeName(), field.name()).methodName(), valueType,
            new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, rendered.body().name()),
            frameRuntime(ctx, units), true, false,
            no.sikt.graphitron.emit.FrameConnections.of(frame, rows.connectionFor(row.coordinate()), false,
                rows.tenantType(), routing(outputPackage), field.parentTypeName() + "." + field.name()),
            CodeBlock.of(""), steps));
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
        return true;
    }

    /**
     * Renders the update at {@code field}'s coordinate, where the store states one: the frame around a
     * call to the body {@link no.sikt.graphitron.emit.UpdateEmitter} renders, on the connection the store
     * states for the update; beside it the body, the record build and the lifts, the methods the
     * payload's fields read the written rows through, and the {@code @outbox} companions. Around
     * reaching its connection the frame registers the field's failure companion first, and once it has
     * the connection checks the strings the input writes against their columns' declared lengths.
     * Whether it renders is the store's answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitUpdate(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            GraphitronField field, String outputPackage) {
        var rows = ctx.services().updates();
        var found = rows.at(field.parentTypeName(), field.name());
        if (found.isEmpty()) {
            return false;
        }
        var row = found.get();
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        var fieldOutbox = ctx.outboxFor(field.name());
        var outbox = fieldOutbox.withRow(fieldOutbox.row()
            .filter(r -> r.producer() instanceof no.sikt.graphitron.emit.OutboxQuery.Write));
        var rendered = no.sikt.graphitron.emit.UpdateEmitter.render(row, outbox,
            new no.sikt.graphitron.emit.UpdateEmitter.Runtime(outputPackage, className(units.selectionOccurrences()),
                type -> className(units.typeClass(type)),
                new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                    no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage),
                outboxRuntime(outputPackage), rootReadNames(units, outputPackage)));
        rendered.companions().forEach(ctx::addCompanionMethod);
        if (rendered.readsJsonValue()) {
            ctx.requestOutboxJsonValue();
        }
        var frame = rows.frameFor(row);
        var valueType = rendered.body().returnType();
        var steps = new no.sikt.graphitron.emit.FrameEmitter.RootSteps(
            failureRegistration(ctx, field.name(), outputPackage),
            lengthCheck(row.argumentName(), row.argumentList(), row.build(), row.lengths(), row.validates(), frame,
                valueType, outputPackage));
        builder.addMethod(no.sikt.graphitron.emit.FrameEmitter.render(frame,
            units.fetcherEntryMethod(ctx.parentTypeName(), field.name()).methodName(), valueType,
            new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, rendered.body().name()),
            frameRuntime(ctx, units), true, false,
            no.sikt.graphitron.emit.FrameConnections.of(frame, rows.connectionFor(row.coordinate()), false,
                rows.tenantType(), routing(outputPackage), field.parentTypeName() + "." + field.name()),
            CodeBlock.of(""), steps));
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
        return true;
    }

    /**
     * An insert's column-length check, run once its frame has its connection and before the body: every
     * input field writing a column of the written table holding text of a declared length is tested on
     * the raw argument, every input of a list before any is written, and any violation returns them all
     * with nothing written. A value that is absent, null or not a string is not checked; a length counts
     * code points, which is what a character-length column counts. Where the violations go is the
     * payload's: as entries of its errors field where that field has a {@code VALIDATION} member, as the
     * field's top-level errors where there is no errors field; a payload whose errors field has no such
     * member is not checked, a {@code DATABASE} handler there perhaps already catching the overflow.
     */
    private static CodeBlock insertLengthCheck(no.sikt.graphitron.emit.InsertQuery.Row row,
            no.sikt.graphitron.emit.FrameQuery.Row frame, TypeName valueType, String outputPackage) {
        return lengthCheck(row.argumentName(), row.argumentList(), row.build(), row.lengths(), row.validates(), frame,
            valueType, outputPackage);
    }

    /**
     * A write's column-length check, as {@link #insertLengthCheck} describes it, for the write whose
     * argument {@code argumentName}, a list where {@code argumentList}, is built by {@code columns}
     * into a record of a table whose text columns {@code lengths} declare, and whose outcome claims
     * validation where {@code validates}.
     */
    private static CodeBlock lengthCheck(String argumentName, boolean argumentList,
            no.sikt.graphitron.emit.BuildQuery.Result.Columns columns,
            List<no.sikt.graphitron.emit.InsertQuery.Length> lengths, boolean validates,
            no.sikt.graphitron.emit.FrameQuery.Row frame, TypeName valueType, String outputPackage) {
        boolean channel = frame.outcome().isPresent();
        if (channel && !validates) {
            return CodeBlock.of("");
        }
        var declared = new java.util.HashMap<String, Integer>();
        lengths.forEach(l -> declared.put(l.columnJavaName(), l.declaredLength()));
        var cells = new ArrayList<Map.Entry<List<String>, Integer>>();
        for (var column : columns.build().columns()) {
            var max = declared.get(column.columnJavaName());
            if (max != null) {
                column.paths().forEach(path -> cells.add(Map.entry(path, max)));
            }
        }
        if (cells.isEmpty()) {
            return CodeBlock.of("");
        }
        var constraintViolations = ClassName.get(outputPackage + ".schema", ConstraintViolationsClassGenerator.CLASS_NAME);
        // Outcome.ErrorList takes List<Object>; a DataFetcherResult's errors take List<GraphQLError>.
        TypeName element = channel ? ClassName.get(Object.class) : ClassName.get("graphql", "GraphQLError");
        var b = CodeBlock.builder();
        b.addStatement("$T lengthArgument = env.getArgument($S)", Object.class, argumentName);
        b.addStatement("$T<$T> violations = new $T<>()", LIST, element, ArrayList.class);
        if (argumentList) {
            b.addStatement("$T<?> lengthRows = lengthArgument instanceof $T<?> l ? l : $T.of()", LIST, LIST, LIST);
            b.beginControlFlow("for (int i = 0; i < lengthRows.size(); i++)");
            b.beginControlFlow("if (lengthRows.get(i) instanceof $T<?, ?> lengthRow)", MAP);
        } else {
            b.beginControlFlow("if (lengthArgument instanceof $T<?, ?> lengthRow)", MAP);
        }
        for (var cell : cells) {
            var argPath = CodeBlock.builder().add("$S", argumentName);
            if (argumentList) {
                argPath.add(", i");
            }
            for (var segment : cell.getKey()) {
                argPath.add(", $S", segment);
            }
            b.beginControlFlow("if ($L instanceof $T lengthValue && lengthValue.codePointCount(0, lengthValue.length()) > $L)",
                ArgCallEmitter.nestedMapValueExpr("lengthRow", cell.getKey()), String.class, cell.getValue());
            b.addStatement("violations.add($T.sizeExceeded(env, $T.of($L), $L))",
                constraintViolations, LIST, argPath.build(), cell.getValue());
            b.endControlFlow();
        }
        b.endControlFlow();
        if (argumentList) {
            b.endControlFlow();
        }
        b.beginControlFlow("if (!violations.isEmpty())");
        b.add(channel
            ? ChannelEarlyReturnEmitter.emit(outcomeOf(valueType, outputPackage), "violations", outputPackage)
            : no.sikt.graphitron.render.FetcherResult.errors(valueType, "violations"));
        b.endControlFlow();
        return b.build();
    }

    /**
     * The fetchers class of a type a {@code @construct} builds, under whatever parents: each field's
     * fetcher reads its component off the record the construct built, as
     * {@link no.sikt.graphitron.emit.ProjectionEmitter#componentFetcher} renders it.
     */
    private static TypeSpec generateConstructType(no.sikt.graphitron.emit.ConstructEmission.Type type,
                                                  String outputPackage) {
        var fetchersRef = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).fetchers(type.name());
        var builder = TypeSpec.classBuilder(fetchersRef.simpleName()).addModifiers(Modifier.PUBLIC);
        for (var read : type.fields()) {
            builder.addMethod(no.sikt.graphitron.emit.ProjectionEmitter.componentFetcher(outputPackage, type, read));
        }
        return builder.build();
    }

    /**
     * The fetchers class of a type the classified model renders none for, whose fields the store renders
     * one by one: each of {@code fieldNames} as a child load or a field reading the records handed
     * without a query, as a field of a classified type would be, and the helpers they call.
     */
    private static TypeSpec generateStoreFieldsType(String typeName, List<String> fieldNames,
            no.sikt.graphitron.plan.LauncherRelation launchers, Optional<String> tenantType,
            no.sikt.graphitron.emit.ServiceEmission services, String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchersRef = units.fetchers(typeName);
        var builder = TypeSpec.classBuilder(fetchersRef.simpleName()).addModifiers(Modifier.PUBLIC);
        var ctx = new TypeFetcherEmissionContext(typeName, null);
        ctx.setServices(services);
        ctx.setConnections(launchers.connections());
        for (var fieldName : fieldNames) {
            if (!emitChildLoad(ctx, builder, launchers, tenantType, typeName, fieldName, outputPackage)
                    && !emitHandedChild(ctx, builder, typeName, fieldName, outputPackage)) {
                throw new IllegalStateException("Graphitron generator bug (store fields): the store renders "
                    + typeName + "." + fieldName + " and states neither a child load nor a read of the records"
                    + " handed for it");
            }
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.GRAPHITRON_CONTEXT)) {
            builder.addMethod(buildGraphitronContextHelper(outputPackage));
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.OCCURRENCE)) {
            builder.addMethod(no.sikt.graphitron.emit.OccurrenceDispatch.helper());
        }
        if (ctx.isRequested(TypeFetcherEmissionContext.HelperKind.HANDED)) {
            builder.addMethod(no.sikt.graphitron.emit.HandedChildEmitter.handedHelper(
                handedRuntime(ctx, units, outputPackage)));
        }
        return builder.build();
    }

    /**
     * Renders {@code field} where it is a field of an object a producer hands its records to that reads
     * them without a query ({@link no.sikt.graphitron.emit.HandedChildQuery}): the fetcher choosing the
     * occurrence it is reached through and each occurrence's method, or the errors read the same under
     * every occurrence, as {@link no.sikt.graphitron.emit.HandedChildEmitter} renders them. Whether it
     * renders is the store's answer, so no leaf the walk gave the field is consulted.
     */
    private static boolean emitHandedChild(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            String typeName, String fieldName, String outputPackage) {
        var occurrences = ctx.services().handedChildren().at(typeName, fieldName);
        if (occurrences.isEmpty()) {
            return false;
        }
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var rendered = no.sikt.graphitron.emit.HandedChildEmitter.render(typeName, fieldName,
            occurrences, handedRuntime(ctx, units, outputPackage));
        rendered.methods().forEach(builder::addMethod);
        if (rendered.dispatches()) {
            ctx.requestOccurrence();
        }
        if (rendered.readsHanded()) {
            ctx.requestHanded();
        }
        return true;
    }

    /** The generated classes a handed child's fetchers call into. */
    private static no.sikt.graphitron.emit.HandedChildEmitter.Runtime handedRuntime(TypeFetcherEmissionContext ctx,
            no.sikt.graphitron.plan.GeneratedUnits units, String outputPackage) {
        return new no.sikt.graphitron.emit.HandedChildEmitter.Runtime(frameRuntime(ctx, units),
            no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage));
    }

    /**
     * The fetcher of a root read RootReadEmitter renders: the frame around a call to that body, on the
     * connection the store states, its value type the body's own. A root the store reads whole always
     * runs in its frame.
     */
    private static MethodSpec buildRootReadFetcher(TypeFetcherEmissionContext ctx,
            GraphitronField field, no.sikt.graphitron.emit.RootQuery.Emitted root,
            no.sikt.graphitron.emit.RootReadEmitter.Names names,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connection,
            Optional<no.sikt.graphitron.emit.RootFrame> rootFrame, Optional<String> tenantType,
            String outputPackage) {
        var framed = rootFrame.orElseThrow(() -> new IllegalStateException(
            "Graphitron generator bug (root read): the store reads " + root.coordinate()
            + " whole and states no frame for it; the queries have drifted"));
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var fetchers = units.fetchers(root.parentType());
        var frameConnection = no.sikt.graphitron.emit.FrameConnections.of(framed.frame(), framed.connection(), false,
            tenantType, routing(outputPackage), field.parentTypeName() + "." + field.name());
        // A scattered root answers every tenant's rows, each stamped with its tenant, and a marker for
        // each tenant that failed.
        TypeName valueType = frameConnection instanceof no.sikt.graphitron.emit.FrameEmitter.Connection.Scattered
            ? ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(Object.class))
            : no.sikt.graphitron.emit.RootReadEmitter.valueTypeOf(root, names, connection);
        return no.sikt.graphitron.emit.FrameEmitter.render(framed.frame(), field.name(), valueType,
            new no.sikt.graphitron.emit.FrameEmitter.Body.LauncherCall(
                ClassName.get(fetchers.packageName(), fetchers.simpleName()),
                names.launcherMethod(root.parentType(), root.fieldName())),
            frameRuntime(ctx, units), true, false, frameConnection);
    }

    /**
     * Generates the thin fetcher entry point for a root-query table field whose composition
     * lives in a launcher command: connection acquisition (the tenancy-forked {@code dsl}
     * declaration), one call to the rendered {@code rows<Field>} launcher unit, and the
     * error-channel framing. The launcher's name is read off the row's minted ref, never
     * recomputed here; the call is class-qualified deliberately, since it is the one edge the
     * emitted-method closure walk cannot see unqualified (both methods share this class) and
     * the entry point is not itself a command row yet.
     *
     * <p>Generated code (list variant):
     * <pre>{@code
     * public static DataFetcherResult<Result<Record>> films(DataFetchingEnvironment env) {
     *     try {
     *         DSLContext dsl = graphitronContext(env).getDslContext(env);
     *         Result<Record> payload = QueryFetchers.rowsFilms(dsl, env);
     *         return DataFetcherResult.<Result<Record>>newResult().data(payload).build();
     *     } catch (Exception e) {
     *         return ErrorRouter.surfaceClientErrorOrRedact(e, env);
     *     }
     * }
     * }</pre>
     */
    private static MethodSpec buildQueryTableFetcher(TypeFetcherEmissionContext ctx,
            no.sikt.graphitron.rewrite.model.OutputField field,
            no.sikt.graphitron.command.LauncherCommand row,
            Optional<no.sikt.graphitron.emit.RootFrame> rootFrame, Optional<String> tenantType,
            String outputPackage) {
        var valueType = no.sikt.graphitron.render.RootLauncherRenderer.valueTypeOf(row, ctx.connections());
        var launcherClass = ClassName.get(row.unit().owner().packageName(), row.unit().owner().simpleName());
        // A root read the store states whole runs in the frame around its launcher, on the connection
        // the store states, rather than on the walk's tenant binding.
        if (rootFrame.isPresent()) {
            var framed = rootFrame.get();
            return no.sikt.graphitron.emit.FrameEmitter.render(framed.frame(), field.name(), valueType,
                new no.sikt.graphitron.emit.FrameEmitter.Body.LauncherCall(launcherClass, row.unit().methodName()),
                frameRuntime(ctx, new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)), true, false,
                no.sikt.graphitron.emit.FrameConnections.of(framed.frame(), framed.connection(), false,
                    tenantType, routing(outputPackage), field.parentTypeName() + "." + field.name()));
        }

        var builder = MethodSpec.methodBuilder(field.name())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(syncResultType(valueType))
            .addParameter(ENV, "env");

        builder.beginControlFlow("try");
        var tenantDsl = TenantDslEmitter.resolve(ctx, field, outputPackage,
            new TenantDslEmitter.EmptyAnswerSite.Renders(value -> CodeBlock.builder()
                .addStatement("$T empty = $L", valueType, TenantDslEmitter.emptyValue(value))
                .add(returnSyncSuccess(valueType, "empty", ConnectionKeyHandDown.none()))
                .build()));
        builder.addCode(tenantDsl.declaration());
        builder.addStatement("$T payload = $T.$L(dsl, env)", valueType, launcherClass, row.unit().methodName());
        builder.addCode(returnSyncSuccess(valueType, "payload", tenantDsl.handDown()));
        builder.nextControlFlow("catch ($T e)", Exception.class);
        builder.addCode(noChannelCatchArm(outputPackage));
        builder.endControlFlow();

        return builder.build();
    }


    /**
     * Generates the fetcher for a {@link ChildField.TableInterfaceField}.
     *
     * <p>Executes a per-parent SQL query: conditions on the single-hop FK join path extracted
     * from {@code env.getSource()}, then projects all columns via {@code table.asterisk()} plus
     * the discriminator column so the {@code TypeResolver} can route the result to the correct
     * concrete type. The classifier guarantees a single-hop FK-derived {@link JoinStep.Hop};
     * multi-hop and condition-join paths are rejected at classification time.
     *
     * <p>Generated code (single-value variant, one-hop FK where child holds the FK):
     * <pre>{@code
     * public static Record filmContent(DataFetchingEnvironment env) {
     *     Record parentRecord = (Record) env.getSource();
     *     ContentTable table = Tables.CONTENT;
     *     DSLContext dsl = graphitronContext(env).getDslContext(env);
     *     Condition condition = DSL.field(DSL.name("FILM_ID")).eq(parentRecord.get(DSL.name("FILM_ID")));
     *     return dsl
     *         .select(table.asterisk(), DSL.field(table.getQualifiedName().append(DSL.name("CONTENT_TYPE")), Object.class))
     *         .from(table)
     *         .where(condition)
     *         .fetchOne();
     * }
     * }</pre>
     */
    private static MethodSpec buildTableInterfaceFieldFetcher(
            TypeFetcherEmissionContext ctx, ChildField.TableInterfaceField tif, String outputPackage) {
        var tableRef = tif.returnType().table();
        var names = GeneratorUtils.ResolvedTableNames.of(tableRef, tif.returnType().returnTypeName(), outputPackage);
        boolean isList = tif.returnType().wrapper().isList();
        var valueType = isList ? (TypeName) ParameterizedTypeName.get(RESULT, RECORD) : RECORD;

        var builder = MethodSpec.methodBuilder(tif.name())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(syncResultType(valueType))
            .addParameter(ENV, "env");

        builder.beginControlFlow("try");
        builder.addStatement("$T parentRecord = ($T) env.getSource()", RECORD, RECORD);
        builder.addCode(GeneratorUtils.declareTableLocal(names, tableRef));
        String tableLocal = names.tableLocalName();

        builder.addCode(TenantDslEmitter.resolve(ctx, tif, outputPackage).declaration());

        // Build join-path condition. Only the single-hop FK-derived shape is supported;
        // multi-hop and condition-join paths are caught at classification time.
        builder.addCode(buildJoinPathCondition(tif.joinPath(), tableRef.tableName()));
        // Shared discriminator-filter + projection + join assembly (see the launcher's
        // discriminated arm).
        builder.addCode(buildTableInterfaceReprojection(ctx, tif.returnType().returnTypeName(), tableRef,
            tif.participants(), tif.discriminatorColumn(),
            tif.knownDiscriminatorValues(), List.of(), tableLocal, outputPackage));

        if (isList) {
            var sortKeys = sortKeyNames(tif.parentTypeName(), tif.name(), outputPackage);
            builder.addCode(buildOrderByCode(tif.orderBy(), tif.name(), tableLocal, sortKeys));
            // This fetcher renders its own fixed order, so the methods its path: keys call are
            // its companions on the same class.
            var sortKeyMethods = new java.util.LinkedHashMap<String, OrderBySpec.SortKey.Path>();
            collectSortKeyMethods(sortKeyMethods, List.of(tif.orderBy()), sortKeys);
            sortKeyMethods.forEach((name, path) ->
                ctx.addCompanionMethod(no.sikt.graphitron.render.SortKeyFragments.method(name, path, outputPackage)));
            builder.addStatement("$T payload = step.where(condition).orderBy(orderBy).fetch()", valueType);
        } else {
            builder.addStatement("$T payload = step.where(condition).fetchOne()", valueType);
        }
        builder.addCode(returnSyncSuccess(valueType, "payload"));
        builder.nextControlFlow("catch ($T e)", Exception.class);
        builder.addCode(noChannelCatchArm(outputPackage));
        builder.endControlFlow();

        return builder.build();
    }

    /**
     * Builds the {@code Condition} declaration from a single-hop FK-derived {@link JoinStep.Hop} path
     * for a {@link ChildField.TableInterfaceField} fetcher.
     *
     * <p>The hop's source side is the parent table, target side the child table — by synthesis-time
     * orientation. The FK-direction question (which end of the catalog FK lives on which side)
     * was answered once in {@code BuildContext.synthesizeFkJoin} and baked into the slot pair, so
     * the emitter reads {@code child.<targetSide> = parentRecord.<sourceSide>} uniformly without
     * re-deriving direction.
     *
     * <p>Precondition: the classifier guarantees exactly one FK-derived {@link JoinStep.Hop}
     * (multi-hop and condition-join paths are rejected at classification time).
     */
    private static CodeBlock buildJoinPathCondition(List<JoinStep> joinPath, String childTableName) {
        var fkJoin = (On.ColumnPairs) ((JoinStep.Hop) joinPath.get(0)).on();
        var slot = fkJoin.slots().get(0);
        String childCol        = slot.targetSide().sqlName();
        String parentRecordCol = slot.sourceSide().sqlName();

        return CodeBlock.builder()
            .addStatement("$T condition = $T.field($T.name($S)).eq(parentRecord.get($T.name($S)))",
                CONDITION, DSL, DSL, childCol, DSL, parentRecordCol)
            .build();
    }

    /**
     * The shared read/projection body of the two discriminated-interface consumers that have not
     * migrated onto the launcher seam ({@link #buildTableInterfaceFieldFetcher} and the service
     * single-table-interface fetcher in {@link MultiTablePolymorphicEmitter}): a
     * thin delegate that derives the
     * {@link no.sikt.graphitron.command.LaunchSource.DiscriminatedTable} arm's data (the
     * residence split off the schema's joined-table reprojection fold, the branches through the
     * launcher producer's one assembly) and renders it through the relocated fragment
     * ({@link no.sikt.graphitron.render.DiscriminatedTableFragments}), so the launcher and the
     * legacy call sites cannot drift on the assembly.
     *
     * <p>Precondition: the caller has declared {@code condition} ({@code Condition}) and
     * {@code dsl} ({@code DSLContext}) locals and a {@code tableLocal} holding the shared
     * {@code @table}'s jOOQ instance; the caller finishes the chain
     * ({@code step.where(condition)…fetch()}).
     */
    static CodeBlock buildTableInterfaceReprojection(
            TypeFetcherEmissionContext ctx, String interfaceTypeName, TableRef tableRef,
            List<ParticipantRef> participants, ColumnRef discriminatorColumn,
            List<String> knownDiscriminatorValues, List<ColumnRef> alwaysProject,
            String tableLocal, String outputPackage) {
        var schema = ctx.graphitronSchema();
        var reprojection = schema == null
            ? no.sikt.graphitron.rewrite.JoinedTableReprojection.EMPTY
            : schema.joinedTableReprojectionOf(interfaceTypeName);
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var source = new no.sikt.graphitron.command.LaunchSource.DiscriminatedTable(
            tableRef, discriminatorColumn, knownDiscriminatorValues, reprojection.baseSlice(),
            no.sikt.graphitron.plan.LauncherCommands.discriminatedBranches(
                participants, discriminatorColumn, reprojection, units),
            no.sikt.graphitron.plan.LauncherCommands.selectionRestriction(
                participants,
                schema == null ? typeName -> java.util.List.of() : schema::fieldsOf,
                units));
        // Neither caller paginates: the child fetcher and the service fetcher return a list or a
        // single record, so the participants' fields are the fetched field's own.
        return no.sikt.graphitron.render.DiscriminatedTableFragments.assembly(
            source, alwaysProject, tableLocal,
            no.sikt.graphitron.emit.ProjectionCalls.SelectionScope.OWN_FIELDS,
            no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass(outputPackage));
    }

    /**
     * Projects a multi-table polymorphic field's per-participant filter carriers into the
     * typename-keyed map the {@link MultiTablePolymorphicEmitter} branch loops consume, mirroring the
 * typename-keyed {@code participantJoinPaths} the same loops already take.
     */
    private static Map<String, List<WhereFilter>> participantFiltersByTypename(
            List<ParticipantFilters> participantFilters) {
        var byTypename = new LinkedHashMap<String, List<WhereFilter>>();
        for (var pf : participantFilters) {
            byTypename.put(pf.participant().typeName(), pf.filters());
        }
        return byTypename;
    }

    private static CodeBlock buildConditionCall(QueryField.QueryTableField qtf, String srcAlias, String outputPackage) {
        return buildConditionCall(qtf.parentTypeName(), qtf.name(), qtf.filters(), srcAlias, outputPackage);
    }

    /**
     * The one-line glue call every fetcher-hosted coordinate with live filters emits:
     * {@code Condition condition = <Parent>Conditions.<field>Condition(<alias>, env.getArguments()[, env]);}.
     * Naming and the env-appending fork live in {@link ConditionGlueCall}; the argument map is
     * the env's coerced arguments ({@code getArgument} is {@code getArguments().get}).
     *
     * <p>A coordinate with no live filters has no condition row and no glue method; its fetcher
     * composes the neutral condition from that absence. (The retired shim emitted a
     * {@code return DSL.noCondition();} method for these; the empty-set shims stop existing, a
     * shape change with no SQL effect.)
     */
    private static CodeBlock buildConditionCall(String parentTypeName, String fieldName,
            java.util.List<WhereFilter> filters, String srcAlias, String outputPackage) {
        if (filters.isEmpty()) {
            return CodeBlock.builder()
                .addStatement("$T condition = $T.noCondition()", CONDITION, DSL)
                .build();
        }
        return CodeBlock.builder()
            .addStatement("$T condition = $L", CONDITION,
                ConditionGlueCall.expression(parentTypeName, fieldName, filters, srcAlias,
                    CodeBlock.of("env.getArguments()"), outputPackage))
            .build();
    }


    /**
     * Adds the fetcher of one {@code @routine}-writing mutation coordinate from the coordinate's
     * store rows: {@link no.sikt.graphitron.emit.FrameEmitter}'s frame under the entry point's name,
     * and beside it the body {@link no.sikt.graphitron.emit.RoutineWriteEmitter} renders, which the
     * frame calls. A records result's body hands its captured keys to its lift,
     * {@link no.sikt.graphitron.emit.ChildLoadEmitter#reread}, added beside the body, as a service's is, and
     * so are the body's node id decode helpers. The frame's outcome and connection are the store's, read beside the
     * routine-write rows; the generated names come from
     * {@link no.sikt.graphitron.plan.GeneratedUnits} like every other reference to them.
     */
    private static void renderRoutineWrite(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
            no.sikt.graphitron.rewrite.model.OutputField field,
            no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites, String outputPackage) {
        var row = routineWrites.rowFor(ctx.parentTypeName(), field.name())
            .orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug (routine-write dispatch): coordinate '"
                + ctx.parentTypeName() + "." + field.name() + "' has no routine-write row;"
                + " the store's membership and this dispatch have drifted. The rows are read"
                + " from the fact store, so a caller that generated without one has no row for"
                + " any routine write and reaches this by construction"));
        var frame = routineWrites.frameFor(row)
            .orElseThrow(() -> new IllegalStateException(
                "Graphitron generator bug (routine-write frame): coordinate '"
                + ctx.parentTypeName() + "." + field.name() + "' has a routine-write row read with"
                + " no frame beside it; the rows reach emission framed"));
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var coordinate = graphql.schema.FieldCoordinates.coordinates(ctx.parentTypeName(), field.name());
        String bodyName = no.sikt.graphitron.emit.FieldHelperNames.call(field.name());
        var fetchers = className(units.fetchers(ctx.parentTypeName()));
        Optional<no.sikt.graphitron.emit.CallEmitter.Lift> liftRef = Optional.empty();
        var lift = routineWrites.liftFor(row);
        if (lift.isPresent()) {
            var load = lift.get();
            String liftName = no.sikt.graphitron.emit.FieldHelperNames.lift(field.name());
            // The rows the routine returns re-read by their keys, every row in one statement.
            var reread = no.sikt.graphitron.emit.ChildLoadEmitter.reread(load, rootReadNames(units, outputPackage),
                liftName, no.sikt.graphitron.emit.ChildLoadEmitter.Handed.of(true, load.list()));
            builder.addMethod(reread.body());
            reread.helpers().forEach(builder::addMethod);
            liftRef = Optional.of(new no.sikt.graphitron.emit.CallEmitter.Lift(fetchers, liftName, load.list()));
        }
        var rendered = no.sikt.graphitron.emit.RoutineWriteEmitter.render(row, routineWrites, bodyName, liftRef,
            new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage),
            new no.sikt.graphitron.emit.RoutineWriteEmitter.Transaction(ctx.outboxFor(field.name()), outputPackage,
                outboxRuntime(outputPackage)));
        rendered.companions().forEach(ctx::addCompanionMethod);
        if (rendered.readsJsonValue()) {
            ctx.requestOutboxJsonValue();
        }
        var entry = no.sikt.graphitron.emit.FrameEmitter.render(frame,
            units.fetcherEntryMethod(ctx.parentTypeName(), field.name()).methodName(),
            rendered.body().returnType(), new no.sikt.graphitron.emit.FrameEmitter.Body.Call(fetchers, bodyName),
            frameRuntime(ctx, units), true, false,
            no.sikt.graphitron.emit.FrameConnections.of(frame, routineWrites.connectionFor(row), true,
                Optional.empty(), routing(outputPackage), coordinate.toString()));
        builder.addMethod(entry);
        builder.addMethod(rendered.body());
        rendered.helpers().forEach(builder::addMethod);
    }

    /**
     * The generated classes a routed fetcher calls into, which the store's connection names: which
     * calls are routed is the store's to say, so a graph with no tenant column states no connection and
     * names none of them.
     */
    private static no.sikt.graphitron.emit.FrameConnections.Routing routing(String outputPackage) {
        return new no.sikt.graphitron.emit.FrameConnections.Routing(
            TenantDslEmitter.ownedConnectionsClass(outputPackage),
            no.sikt.graphitron.emit.ConnectionKeyShape.className(outputPackage),
            ClassName.get(outputPackage + ".schema",
                no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.CLASS_NAME),
            no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage),
            TenantDslEmitter.ownedConnectionsClass(outputPackage).nestedClass(
                no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator.VOUCHED_SET_CLASS_NAME),
            ClassName.get(outputPackage + ".util",
                no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.CLASS_NAME),
            no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator::admitVoucherMethodName);
    }

    private static ClassName className(no.sikt.graphitron.command.UnitRef unit) {
        return ClassName.get(unit.packageName(), unit.simpleName());
    }


    /**
     * Adds {@code field}'s fetcher as the store emits it, where the store owns the field, and says
     * whether it did: the frame under the field's name, its body and fill helpers, and its lift. An
     * owned field the store's parts do
     * not emit throws.
     */
    private static boolean emitFromStore(TypeFetcherEmissionContext ctx, TypeSpec.Builder builder,
                                         GraphitronField field, String outputPackage) {
        // A @construct under a service's object builds its record from the parent object's
        // accessors; the construct field is the store's whole.
        var objectConstruct = ctx.projectionFlip().constructs().objectConstructs().get(field.qualifiedName());
        if (objectConstruct != null) {
            var constructs = ctx.projectionFlip().constructs();
            builder.addMethod(no.sikt.graphitron.emit.ObjectConstructEmitter.fetcher(outputPackage, objectConstruct,
                constructs.types().get(objectConstruct.type()),
                className(new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).outcome())));
            return true;
        }
        // A service's @outbox row, and its begin message, where the store states one: a mutation
        // writer has a begin message with or without an @outbox.
        var fieldOutbox = ctx.outboxFor(field.name());
        var serviceOutbox = fieldOutbox.withRow(fieldOutbox.row()
            .filter(row -> row.producer() instanceof no.sikt.graphitron.emit.OutboxQuery.Service));
        var outbox = serviceOutbox.row().isEmpty() && serviceOutbox.begin().isEmpty()
            ? java.util.Optional.<no.sikt.graphitron.emit.ServiceEmission.Outbox>empty()
            : java.util.Optional.of(new no.sikt.graphitron.emit.ServiceEmission.Outbox(serviceOutbox,
                outboxRuntime(outputPackage), outputPackage, no.sikt.graphitron.emit.OwnedScope.provider(outputPackage),
                TenantDslEmitter.ownedConnectionsClass(outputPackage)));
        var emitted = ctx.services().emit(field.qualifiedName(), field.name(), storeRuntime(ctx, outputPackage),
            outbox);
        if (emitted.isEmpty()) {
            return false;
        }
        if (outbox.isPresent()) {
            ctx.requestOutboxJsonValue();
        }
        if (emitted.get().dispatches()) {
            ctx.requestOccurrence();
        }
        emitted.get().methods().forEach(builder::addMethod);
        emitted.get().constants().forEach(builder::addField);
        return true;
    }

    /** The generated classes a frame in this type's fetchers class calls into. */
    private static no.sikt.graphitron.emit.FrameEmitter.Runtime frameRuntime(TypeFetcherEmissionContext ctx,
                                                                             no.sikt.graphitron.plan.GeneratedUnits units) {
        return new no.sikt.graphitron.emit.FrameEmitter.Runtime(
            className(units.errorRouter()), className(units.outcome()), className(units.errorMappings()),
            no.sikt.graphitron.plan.GeneratedUnits::mappingsConstant,
            // The batched frame reads the context off the batch's first environment, so the seam is
            // registered here and spelled with the variable the frame hands in.
            env -> {
                ctx.graphitronContextCall();
                return CodeBlock.of("graphitronContext($L).getDslContext($L)", env, env);
            });
    }

    /** The generated classes a store-emitted fetcher in this type's fetchers class calls into. */
    private static no.sikt.graphitron.emit.ServiceEmission.Runtime storeRuntime(TypeFetcherEmissionContext ctx,
                                                                                String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var ownedConnections = TenantDslEmitter.ownedConnectionsClass(outputPackage);
        var frame = frameRuntime(ctx, units);
        var fill = new no.sikt.graphitron.emit.FillEmitter.Runtime(
            key -> CodeBlock.of("$L.getContextArgument(env, $S)", ctx.graphitronContextCall(), key),
            coordinate -> CodeBlock.of("$T.sessionHandle(dsl, $S)", ownedConnections, coordinate),
            (member, coordinate) -> CodeBlock.of("$T.$L(dsl, $S)", ownedConnections,
                no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator.sessionMemberMethod(member),
                coordinate),
            new no.sikt.graphitron.emit.NodeIdDecodeEmitter.Runtime(
                no.sikt.graphitron.render.NodeIdEncoderRef.of(outputPackage), outputPackage));
        var validation = new no.sikt.graphitron.emit.ValidationEmitter.Runtime(className(units.outcome()),
            no.sikt.graphitron.rewrite.generators.schema.ConstraintViolationsClassGenerator.pathsClass(outputPackage)
                .enclosingClassName(),
            env -> CodeBlock.of("$L.getValidator($L)", ctx.graphitronContextCall(), env), ownedConnections);
        var routing = routing(outputPackage);
        return new no.sikt.graphitron.emit.ServiceEmission.Runtime(frame, fill, validation,
            className(units.fetchers(ctx.parentTypeName())),
            no.sikt.graphitron.render.ProjectionCall.selectionOccurrencesClass(outputPackage),
            typeName -> className(units.typeClass(typeName)), routing, rootReadNames(units, outputPackage));
    }

    /** {@code Outcome<X>} in the run's schema-support package, boxing primitive {@code X}.*/
    private static TypeName outcomeOf(TypeName valueType, String outputPackage) {
        return ParameterizedTypeName.get(
            ClassName.get(outputPackage + ".schema", OutcomeClassGenerator.CLASS_NAME), boxed(valueType));
    }

    // ---- Nested-input wire-access helpers ----------------------------------------------------
    //
    // A leaf flattened out of a NestingField carries a CallSiteExtraction.NestedInputField whose
    // path() is the SDL key chain from the @table argument root to the leaf. A top-level leaf
    // carries its plain extraction (Direct / NodeIdDecodeKeys) and the access path is just its own
    // SDL field name, so every emit site below collapses to byte-identical output for the
    // non-nested case.

    /**
     * Builds the {@code orderBy} variable declaration for a fetcher body.
     *
     * <p>When {@code fieldName} is non-null and {@code orderBy} is an {@link OrderBySpec.Argument},
     * emits a call to the {@code <fieldName>OrderBy} helper method. Otherwise, inlines the
     * fixed or empty list.
     */
    private static CodeBlock buildOrderByCode(OrderBySpec orderBy, String fieldName, String srcAlias,
                                              java.util.function.IntFunction<String> sortKeys) {
        var code = CodeBlock.builder();
        switch (orderBy) {
            case OrderBySpec.Fixed fixed -> {
                if (fixed.entries().isEmpty()) {
                    code.addStatement("$T<$T<?>> orderBy = $T.of()", LIST, SORT_FIELD, LIST);
                } else {
                    code.addStatement("$T<$T<?>> orderBy = $T.of($L)", LIST, SORT_FIELD, LIST,
                        no.sikt.graphitron.render.OrderByFragments.fixedSortParts(fixed, srcAlias, sortKeys));
                }
            }
            case OrderBySpec.Argument arg -> {
                if (fieldName != null) {
                    // Helper now returns OrderByResult; extract just the sort fields for non-connection fetchers.
                    // Pass srcAlias so the helper's column refs bind to the caller's aliased Table instance.
                    code.addStatement("$T orderBy = $LOrderBy(env, $L).sortFields()", SORT_FIELD_LIST, fieldName, srcAlias);
                } else {
                    code.add(buildOrderByCode(arg.base(), null, srcAlias, sortKeys));
                }
            }
            case OrderBySpec.None none ->
                code.addStatement("$T<$T<?>> orderBy = $T.of()", LIST, SORT_FIELD, LIST);
        }
        return code.build();
    }

    /**
     * The emitted name of each {@code path:} sort key of the coordinate's orders, by ordinal,
     * through the naming vocabulary the launcher producer mints the same names from.
     */
    private static java.util.function.IntFunction<String> sortKeyNames(String typeName, String fieldName,
                                                                        String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var owner = units.fetchers(typeName);
        return ordinal -> units.sortKeyMethod(owner, fieldName, ordinal).methodName();
    }

    /**
     * The {@code path:} sort-key methods this fetchers class's launcher rows call, by emitted
     * name: the producer mints one onto the row's fixed order per path entry, on the class that
     * renders the row. An inline child list renders its order in its projection unit, which hosts
     * its own methods.
     */
    private static java.util.Map<String, OrderBySpec.SortKey.Path> launcherSortKeyMethods(String typeName,
            List<? extends GraphitronField> fields, no.sikt.graphitron.plan.LauncherRelation launchers) {
        var methods = new java.util.LinkedHashMap<String, OrderBySpec.SortKey.Path>();
        for (var field : fields) {
            var row = launchers.rowFor(typeName, field.name());
            if (row.isEmpty()) continue;
            var ordering = switch (row.get().result()) {
                case no.sikt.graphitron.command.ResultShape.RecordList list -> list.ordering();
                case no.sikt.graphitron.command.ResultShape.Connection connection -> connection.ordering();
                default -> null;
            };
            if (ordering instanceof no.sikt.graphitron.command.Ordering.Columns columns) {
                for (var sortKey : columns.sortKeyMethods()) {
                    methods.putIfAbsent(sortKey.method().methodName(),
                        (OrderBySpec.SortKey.Path) sortKey.entry().key());
                }
            }
        }
        return methods;
    }

    /**
     * The {@code path:} sort-key methods an order rendered on this class calls, under the names
     * {@link #sortKeyNames} gives them: every path entry of {@code specs}.
     */
    private static void collectSortKeyMethods(java.util.Map<String, OrderBySpec.SortKey.Path> into,
            List<OrderBySpec> specs, java.util.function.IntFunction<String> names) {
        for (var spec : specs) {
            if (!(spec instanceof OrderBySpec.Fixed fixed)) continue;
            for (var key : fixed.sortKeys()) {
                if (key.key() instanceof OrderBySpec.SortKey.Path path) {
                    into.putIfAbsent(names.apply(key.ordinal()), path);
                }
            }
        }
    }

    /** The orders an {@code @orderBy} helper renders: its base and every named order. */
    private static List<OrderBySpec> helperOrders(OrderBySpec.Argument arg) {
        var specs = new ArrayList<OrderBySpec>();
        specs.add(arg.base());
        arg.namedOrders().forEach(named -> specs.add(named.order()));
        return specs;
    }

    // -----------------------------------------------------------------------
    // OrderBy helper method generation
    // -----------------------------------------------------------------------

    /**
     * Generates the private static {@code <fieldName>OrderBy(DataFetchingEnvironment env, <Table> aliased)}
     * helper.
     *
     * <p>The helper reads the {@code @orderBy} argument from {@code env}, dispatches over the
     * sort-field name via a switch expression, and returns an {@code OrderByResult}. Fetcher bodies call this helper instead of
     * inlining the dispatch logic.
     *
     * <p>The aliased table instance is a parameter rather than a locally-declared Table, so
     * callers with different aliasing schemes share one helper. Root connection fetchers pass
     * their canonical {@code tableLocal} (the un-aliased {@code Tables.FILM}); Split+Connection
     * rows methods pass the FK-chain terminal alias (e.g. {@code Tables.ACTOR.as("actorsConnection_a1")}).
     *
     * <p>{@code methodName} arrives from the caller, derived through the naming vocabulary
     * ({@code GeneratedUnits.orderByHelperMethod}), so the helper's name has one formula with
     * the launcher rows that reference it.
     */
    private static MethodSpec buildOrderByHelperMethod(
            String methodName,
            OrderBySpec.Argument arg,
            GeneratorUtils.ResolvedTableNames names,
            TableRef tableRef, String outputPackage,
            java.util.function.IntFunction<String> sortKeys) {

        var orderByResultClass = ClassName.get(
            outputPackage + ".util", OrderByResultClassGenerator.CLASS_NAME);

        String tableLocal = names.tableLocalName();
        var builder = MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(orderByResultClass)
            .addParameter(ENV, "env")
            .addParameter(names.jooqTableClass(), tableLocal);

        var baseExpr = buildBaseReturnExpr(arg.base(), tableLocal, outputPackage, sortKeys);
        builder.addCode(buildSingleArgOrderByBody(arg, baseExpr, tableLocal, outputPackage, sortKeys));

        return builder.build();
    }

    /**
     * Returns the fallback expression ({@code new OrderByResult(List.of(table.COL.asc()), List.of(table.COL))}
     * or {@code new OrderByResult(List.of(), List.of())}) used when no {@code @orderBy} argument is
     * supplied at runtime.
     */
    private static CodeBlock buildBaseReturnExpr(OrderBySpec base, String srcAlias, String outputPackage,
                                                 java.util.function.IntFunction<String> sortKeys) {
        var orderByResultClass = ClassName.get(
            outputPackage + ".util", OrderByResultClassGenerator.CLASS_NAME);
        return switch (base) {
            case OrderBySpec.Fixed fixed when !fixed.entries().isEmpty() ->
                CodeBlock.of("new $T($T.of($L), $T.of($L))",
                    orderByResultClass, LIST,
                    no.sikt.graphitron.render.OrderByFragments.fixedSortParts(fixed, srcAlias, sortKeys),
                    LIST,
                    no.sikt.graphitron.render.OrderByFragments.fixedColumnParts(fixed, srcAlias, sortKeys));
            default -> CodeBlock.of("new $T($T.of(), $T.of())", orderByResultClass, LIST, LIST);
        };
    }

    /**
     * Builds the body for an orderBy helper where the argument is a single map
     * ({@code Map<String, Object>}).
     *
     * <pre>{@code
     * Map<String, Object> orderArg = env.getArgument("order");
     * if (orderArg == null) return List.of(table.FILM_ID.asc());
     * String field = (String) orderArg.get("field");
     * String dir   = (String) orderArg.get("direction");
     * return switch (field) {
     *     case "TITLE" -> List.of("DESC".equals(dir) ? table.TITLE.desc() : table.TITLE.asc());
     *     default -> List.of(table.FILM_ID.asc());
     * };
     * }</pre>
     */
    private static CodeBlock buildSingleArgOrderByBody(OrderBySpec.Argument arg, CodeBlock baseExpr, String srcAlias, String outputPackage,
                                                       java.util.function.IntFunction<String> sortKeys) {
        var code = CodeBlock.builder();
        var orderByResultClass = ClassName.get(
            outputPackage + ".util", OrderByResultClassGenerator.CLASS_NAME);
        code.addStatement("$T<$T, $T> orderArg = env.getArgument($S)", MAP, String.class, Object.class, arg.name());
        code.add("if (orderArg == null) return $L;\n", baseExpr);
        code.addStatement("$T field = ($T) orderArg.get($S)", String.class, String.class, arg.sortFieldName());
        code.addStatement("$T dir = ($T) orderArg.get($S)", String.class, String.class, arg.directionFieldName());
        code.add("return switch (field) {\n");
        code.indent();
        for (var namedOrder : arg.namedOrders()) {
            var cols = namedOrder.order().entries();
            var sortParts = CodeBlock.builder();
            var colParts = CodeBlock.builder();
            for (int i = 0; i < cols.size(); i++) {
                if (i > 0) { sortParts.add(", "); colParts.add(", "); }
                var col = cols.get(i);
                // A descending request turns each entry from its written direction.
                sortParts.add(no.sikt.graphitron.render.OrderByFragments.sortTerm(
                    no.sikt.graphitron.render.OrderByFragments.sortExpression(col, srcAlias, sortKeys),
                    col.direction(), col.nullable(), CodeBlock.of("$S.equals(dir)", "DESC")));
                colParts.add(no.sikt.graphitron.render.OrderByFragments.cursorColumn(col, srcAlias, sortKeys));
            }
            code.add("case $S -> new $T($T.of($L), $T.of($L));\n",
                namedOrder.name(), orderByResultClass, LIST, sortParts.build(), LIST, colParts.build());
        }
        code.add("default -> $L;\n", baseExpr);
        code.unindent();
        code.add("};\n");
        return code.build();
    }

    /**
     * A node fetcher's root method named {@code name}, handing the request to the node dispatcher. The
     * dispatcher answers the field's envelope itself, which in a multi-tenant build carries the node's
     * tenant down; only a throw is routed here, so the envelope is never wrapped again.
     */
    private static MethodSpec buildQueryNodeFetcher(String name, String outputPackage) {
        return buildNodeDispatch(name, RECORD, outputPackage,
            no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator.DISPATCH_METHOD);
    }

    /**
     * A plural node fetcher's root method named {@code name}, handing the request to the node
     * dispatcher, which answers the list's result itself, each element null with an error at its own
     * path when its id is malformed or its batch failed; only a throw outside every slot is routed here.
     */
    private static MethodSpec buildQueryNodesFetcher(String name, String outputPackage) {
        return buildNodeDispatch(name, ParameterizedTypeName.get(LIST, ClassName.get(Object.class)), outputPackage,
            no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator.DISPATCH_NODES_METHOD);
    }

    private static MethodSpec buildNodeDispatch(String name, TypeName valueType, String outputPackage,
                                                String dispatchMethod) {
        var queryNodeFetcher = ClassName.get(outputPackage + ".fetchers",
            no.sikt.graphitron.rewrite.generators.util.QueryNodeFetcherClassGenerator.CLASS_NAME);
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(asyncResultType(valueType))
            .addParameter(ENV, "env")
            .addCode(CodeBlock.builder()
                .add("return $T.$L(env)\n", queryNodeFetcher, dispatchMethod)
                .add("    .exceptionally(t -> ").add(asyncRouterCall(outputPackage, "t")).add(");\n")
                .build())
            .build();
    }

    /**
     * The registration of {@code fieldName}'s failure companion, for a write site to place before it
     * acquires a connection, rendering the companion on the class; empty where the field carries no
     * {@code @outbox(on: ERROR)}. The same store row the success hook reads, so a field's two
     * outcomes come from one seam.
     */
    private static CodeBlock failureRegistration(TypeFetcherEmissionContext ctx, String fieldName,
            String outputPackage) {
        return ctx.outboxFor(fieldName).row()
            .filter(row -> row.producer() instanceof no.sikt.graphitron.emit.OutboxQuery.Write)
            .filter(row -> !row.failureMessages().isEmpty())
            .map(row -> {
                no.sikt.graphitron.emit.OutboxEmitter.renderFailed(row, outputPackage, outboxRuntime(outputPackage))
                    .forEach(ctx::addCompanionMethod);
                ctx.requestOutboxJsonValue();
                return no.sikt.graphitron.emit.OutboxEmitter.registration(row,
                    TenantDslEmitter.ownedConnectionsClass(outputPackage));
            })
            .orElse(CodeBlock.of(""));
    }

    /**
     * What an outbox companion takes from the generated runtime: its exception, the session read,
     * and the reads of a claimed error, its type through {@code ErrorMappings} and each of its fields
     * through its type's fetchers class.
     */
    private static no.sikt.graphitron.emit.OutboxEmitter.Runtime outboxRuntime(String outputPackage) {
        var units = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        return new no.sikt.graphitron.emit.OutboxEmitter.Runtime(
            ErrorRouterClassGenerator.routerClass(outputPackage)
                .nestedClass(ErrorRouterClassGenerator.OUTBOX_EMIT_EXCEPTION),
            (member, coordinate) -> CodeBlock.of("$T.$L(tx, $S)",
                TenantDslEmitter.ownedConnectionsClass(outputPackage),
                no.sikt.graphitron.command.SessionAccessors.memberMethod(member), coordinate),
            new no.sikt.graphitron.emit.OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    return CodeBlock.of("$T.$L($L, $L.getGraphQlContext())",
                        ErrorRouterClassGenerator.mappingsClass(outputPackage),
                        ErrorMappingsEmitter.typeChoiceMethodName(containerName),
                        sourceLocal, envLocal);
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    var fetchers = units.fetchers(memberType);
                    return CodeBlock.of("$T.$L($L, $L)", ClassName.get(fetchers.packageName(), fetchers.simpleName()),
                        no.sikt.graphitron.rewrite.generators.util.ErrorTypeFetcherClassGenerator.readMethodName(field),
                        sourceLocal, envLocal);
                }
            });
    }

    private static MethodSpec stub(GraphitronField field) {
        var reason = Objects.requireNonNull(
            STUBBED_VARIANTS.get(field.getClass()),
            () -> "No stub reason registered for " + field.getClass().getSimpleName()
                  + " — either implement a real generator branch or add an entry to STUBBED_VARIANTS").message();
        // Stubs are unreachable in practice: the validator rejects unimplemented variants at
        // build time. The throw is here only to make the gap loud if a stub ever does fire,
        // which would mean a validator gap. Routing through ErrorRouter.redact would mask that
        // bug as a UUID-keyed redaction; the privacy contract is for thrown exceptions inside
        // real fetcher bodies, not for "we forgot to wire the variant".
        return MethodSpec.methodBuilder(field.name())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(ENV, "env")
            .addStatement("throw new $T($S)", UnsupportedOperationException.class, reason)
            .build();
    }

    // -----------------------------------------------------------------------
    // The batched leaf (BatchedTableField, lookup-keyed or not): one DataLoader-registering
    // fetcher builder for both source shapes; flat correlated-batch rows methods in
    // SplitRowsMethodEmitter.
    // -----------------------------------------------------------------------

    /**
     * The one batched-field DataFetcher builder: both source shapes of the merged
     * batched leaves share the framing — loader
     * registration, batch lambda, dispatch, async wrap/catch tails — and the stored source-shape
     * fact gates exactly the two facts it owns:
     *
     * <ul>
     *   <li><b>Key lift.</b> A {@link SourceShape#Table} parent holds its own projected table
     *       row; the key read is the wrap-driven column projection
     *       ({@link GeneratorUtils#buildKeyExtraction}), with the NULL-FK short-circuit on single
     *       cardinality (a {@code NULL} FK can never match under ANSI semantics — skip the
     *       loader round-trip). A {@link SourceShape#Record} parent holds a producer-handed
     *       backing object; the key read consumes the stored {@link KeyLift}
     *       ({@link GeneratorUtils#buildRecordParentKeyExtraction}).</li>
     *   <li><b>Prelude.</b> Only the record arms participate in the Outcome transport, and both
     *       halves come from the per-type {@link ParentSourceBinding}: under a flipped Outcome
     *       payload the binding's prelude narrows {@code env.getSource()} to
     *       {@code Outcome.Success} before touching the loader registry and its source
     *       expression repoints the key extraction at {@code success.value()}; otherwise the
     *       prelude short-circuits a null source. The {@code TableRow} arm's
     *       source is never null mid-query and never Outcome-wrapped: empty prelude.</li>
     * </ul>
     *
     * <p>The loader's per-key value is the row's per-key view
     * ({@link no.sikt.graphitron.render.BatchedRowsFragments#perKeyValueTypeOf}, whose
     * {@code List} lift is the launcher's own batch container, so the two ends cannot
     * disagree). The fetcher's overall result follows the field's GraphQL cardinality
     * regardless of dispatch, a different axis from the row's per-key shape and deliberately
     * entry-local; its connection leg reads the same row facts as the per-key view.
     */
    private static <T extends ChildField & BatchKeyField> MethodSpec
            buildBatchedDataFetcher(TypeFetcherEmissionContext ctx, T field,
                    ReturnTypeRef.TableBoundReturnType returnType,
                    SourceKey sourceKey, KeyLift lift,
                    TableRef parentTable,
                    GraphitronType.ResultType resultType, ParentSourceBinding parentSource,
                    String outputPackage, no.sikt.graphitron.command.LauncherCommand row,
                    CodeBlock collapse) {

        boolean isList = returnType.wrapper().isList();
        String rowsMethodName = row.unit().methodName();

        TypeName valueType = no.sikt.graphitron.render.BatchedRowsFragments.perKeyValueTypeOf(row, ctx.connections());
        TypeName resultValueType = row.result() instanceof no.sikt.graphitron.command.ResultShape.Connection conn
            ? no.sikt.graphitron.emit.ConnectionConstruction.classOf(
                ClassName.get(conn.helper().packageName(), conn.helper().simpleName()),
                ctx.connectionAt(row.coordinate().getTypeName(), row.coordinate().getFieldName()))
            : isList ? ParameterizedTypeName.get(LIST, RECORD) : RECORD;

        TypeName keyType = sourceKey.keyElementType();
        LoaderRegistration registration = field.loaderRegistration();

        CodeBlock prelude;
        CodeBlock keyExtraction;
        var envSource = CodeBlock.of("env.getSource()");
        var parentRow = TenantDslEmitter.parentRowBinding(ctx, field.name());
        if (parentRow != null) {
            // The parent row names the tenant: the key extraction reads every key column into a
            // local (a null one means the reference points nowhere, so it answers the empty value
            // without creating a loader or taking a connection), the tenant is declared from the
            // slot's local, and the loader name partitions on it, so it follows the extraction.
            if (!(parentSource instanceof ParentSourceBinding.TableRow)) {
                throw new IllegalStateException(
                    "Graphitron generator bug (tenant routing): '" + field.parentTypeName() + "."
                    + field.name() + "' is ParentRowBound but its parent is not a table row");
            }
            int slotIndex = sourceKey.columns().indexOf(parentRow.slot().sourceSide());
            var handDown = TenantDslEmitter.parentRowHandDown(
                ctx, GeneratorUtils.keyColumnLocal(slotIndex), outputPackage);
            keyExtraction = CodeBlock.builder()
                .add(GeneratorUtils.buildKeyExtractionThroughLocals(sourceKey, parentTable,
                    GeneratorUtils.SOURCE_FROM_ENV, emptyBatchedResult(ctx, row, resultValueType)))
                .add(handDown.declaration())
                .build();
            return DataLoaderFetcherEmitter.buildKeyFirst(
                field.name(),
                keyType, valueType, asyncResultType(resultValueType),
                registration,
                RowsMethodCall.batchLoaderLambda(rowsMethodName, keyType, registration),
                CodeBlock.of(""),
                keyExtraction,
                CodeBlock.builder().add(collapse)
                    .add(asyncWrapTail(resultValueType, outputPackage, handDown.handDown()))
                    .build(),
                dataLoaderSyncCatchBody(resultValueType, outputPackage),
                TenantDslEmitter.loaderNameDeclaration(ctx, field.name(), "name", outputPackage),
                ErrorRouterClassGenerator.routerClass(outputPackage));
        }
        if (TenantDslEmitter.routesByVoucher(ctx, field.name())) {
            // The parent entity's voucher routes the field: per parent, the voucher its slot carries is
            // verified and admitted into its root field's vouched-for set before the load, the loader is
            // named for that set, and the batch reads on the set's key; a parent carrying none answers null without a loader or a
            // connection. The admission throws inside the fetcher's guard, so a failed check rejects
            // the request and a value past the cap fails this field alone, as the dispatch's do.
            if (!(parentSource instanceof ParentSourceBinding.TableRow)) {
                throw new IllegalStateException(
                    "Graphitron generator bug (voucher routing): '" + field.parentTypeName() + "."
                    + field.name() + "' is routed by its entity's voucher but its parent is not a table row");
            }
            keyExtraction = CodeBlock.builder()
                .add(TenantDslEmitter.voucherAdmission(field.parentTypeName(), outputPackage))
                .add(isList
                    ? GeneratorUtils.buildKeyExtraction(sourceKey, parentTable)
                    : GeneratorUtils.buildKeyExtractionWithNullCheck(sourceKey, parentTable))
                .build();
            return DataLoaderFetcherEmitter.buildKeyFirst(
                field.name(),
                keyType, valueType, asyncResultType(resultValueType),
                registration,
                RowsMethodCall.batchLoaderLambda(rowsMethodName, keyType, registration),
                CodeBlock.of(""),
                keyExtraction,
                CodeBlock.builder().add(collapse)
                    .add(asyncWrapTail(resultValueType, outputPackage,
                        TenantDslEmitter.vouchedKeyHandDown(outputPackage)))
                    .build(),
                dataLoaderSyncCatchBody(resultValueType, outputPackage),
                TenantDslEmitter.vouchedLoaderNameDeclaration(field.parentTypeName(), "name", outputPackage),
                ErrorRouterClassGenerator.routerClass(outputPackage));
        }
        if (parentSource instanceof ParentSourceBinding.TableRow) {
            prelude = CodeBlock.of("");
            keyExtraction = isList
                ? GeneratorUtils.buildKeyExtraction(sourceKey, parentTable)
                : GeneratorUtils.buildKeyExtractionWithNullCheck(sourceKey, parentTable);
        } else {
            // Record arms: the binding's prelude runs ahead of the loader registration (narrowing
            // Outcome.Success, or short-circuiting a null source) and its source
            // expression repoints the field's own key extraction — the same backing object the
            // non-wrapped source would have been (the Success.value() invariant). The escape's
            // async envelope is the one emptyBatchedResult renders its empty values in.
            prelude = parentSource.prelude(envSource, field.qualifiedName(),
                ErrorArmAnswer.of(returnType.wrapper()),
                new ParentSourceBinding.EscapeForm.Async(resultValueType));
            keyExtraction = GeneratorUtils.buildRecordParentKeyExtraction(
                sourceKey, lift, returnType.table(), resultType, parentSource.sourceExpr(envSource));
        }

        return DataLoaderFetcherEmitter.build(
            field.name(),
            keyType, valueType, asyncResultType(resultValueType),
            registration,
            RowsMethodCall.batchLoaderLambda(rowsMethodName, keyType, registration),
            prelude,
            keyExtraction,
            CodeBlock.builder().add(collapse)
                .add(asyncWrapTail(resultValueType, outputPackage))
                .build(),
            dataLoaderSyncCatchBody(resultValueType, outputPackage),
            TenantDslEmitter.loaderNameDeclaration(ctx, field.name(), "name", outputPackage),
            ErrorRouterClassGenerator.routerClass(outputPackage));
    }

    /**
     * The null-contract step of a nullable single {@code @splitQuery} child, a
     * {@code .thenApply(row -> ...)} ahead of the async wrap tail that collapses an absent object
     * to {@code null} over the presence columns and probe its rows method selected beside the
     * projection ({@link no.sikt.graphitron.command.LaunchSource.Correlated.Projected#presence()}).
     * It runs in this field's own continuation, not in the rows method or the shared scatter, so
     * a loader serving both a nullable and a non-null site never collapses the non-null one.
     * Empty for a list, a record-sourced field, a contract that never collapses, and a
     * schema-free assembly, whose rows method carries no presence columns either. Fan-out never
     * meets it: {@code @tenantFanOut} rejects non-list fields.
     */
    private static CodeBlock presenceCollapse(TypeFetcherEmissionContext ctx, ChildField.BatchedTableField btf) {
        if (btf.returnType().wrapper().isList()
                || ctx.graphitronSchema() == null
                || !(ctx.graphitronSchema().nullContractOf(btf)
                    instanceof no.sikt.graphitron.rewrite.model.Presence.NullContract.CollapsesWhenAbsent c)) {
            return CodeBlock.of("");
        }
        return CodeBlock.builder()
            .add(".thenApply(row -> {\n")
            .indent()
            .add("if (row == null) return null;\n")
            .add(FetcherEmitter.presenceCheck(btf.returnType().table(), c, btf, "row"))
            .unindent()
            .add("})\n")
            .build();
    }

    /**
     * The completed future a batched fetcher answers when its key cannot match: the field's empty
     * value, read off the launcher row's result shape. {@code null} for a single record, an empty
     * list for a record list, and an empty page for a connection, whose {@code totalCount} is 0: the
     * parent's result set is provably empty, as it is for a parent whose query found nothing.
     */
    private static CodeBlock emptyBatchedResult(TypeFetcherEmissionContext ctx,
                                                no.sikt.graphitron.command.LauncherCommand row,
                                                TypeName resultValueType) {
        CodeBlock empty = switch (row.result()) {
            case no.sikt.graphitron.command.ResultShape.SingleRecord ignored -> null;
            case no.sikt.graphitron.command.ResultShape.RecordList ignored -> CodeBlock.of("$T.of()", LIST);
            // Only a tenant-routed parent reaches here, its tenant read off the parent row; the empty
            // page counts 0 without a statement, so it needs no context.
            case no.sikt.graphitron.command.ResultShape.Connection conn ->
                no.sikt.graphitron.emit.ConnectionConstruction.empty(
                    ClassName.get(conn.helper().packageName(), conn.helper().simpleName()),
                    ctx.connectionAt(row.coordinate().getTypeName(), row.coordinate().getFieldName()));
        };
        var form = new ParentSourceBinding.EscapeForm.Async(resultValueType);
        return empty == null ? form.nullValue() : form.wrap(empty);
    }

    /**
     * The {@code @pivot} sibling of {@link #buildBatchedDataFetcher}, specialised to the pivot's
     * invariants: the parent is always table-backed (empty prelude), the loader value is always
     * one {@code Record} per key, and — unlike the single-cardinality table arm — the key read
     * deliberately skips the NULL-key short-circuit. One projection record exists per parent,
     * always: a parent whose key column is NULL simply matches no attribute rows, and the rows
     * method's key-preserving left join scatters it a record of null slots, matching inline
     * delivery instead of resolving the field to null.
     */
    private static MethodSpec buildPivotBatchedDataFetcher(TypeFetcherEmissionContext ctx,
            ChildField.BatchedPivotField field, TableRef parentTable, String outputPackage,
            String rowsMethodName) {
        TypeName keyType = field.sourceKey().keyElementType();
        LoaderRegistration registration = field.loaderRegistration();
        return DataLoaderFetcherEmitter.build(
            field.name(),
            keyType, RECORD, asyncResultType(RECORD),
            registration,
            RowsMethodCall.batchLoaderLambda(rowsMethodName, keyType, registration),
            CodeBlock.of(""),
            GeneratorUtils.buildKeyExtraction(field.sourceKey(), parentTable),
            asyncWrapTail(RECORD, outputPackage),
            dataLoaderSyncCatchBody(RECORD, outputPackage),
            TenantDslEmitter.loaderNameDeclaration(ctx, field.name(), "name", outputPackage),
            ErrorRouterClassGenerator.routerClass(outputPackage));
    }

    // -----------------------------------------------------------------------
    // GraphitronContext helper
    // -----------------------------------------------------------------------

    private static MethodSpec buildGraphitronContextHelper(String outputPackage) {
        var ctxType = graphitronContext(outputPackage);
        return MethodSpec.methodBuilder("graphitronContext")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ctxType)
            .addParameter(ENV, "env")
            .addStatement("return env.getGraphQlContext().get($T.class)", ctxType)
            .build();
    }

    private static String capitalize(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    // -----------------------------------------------------------------------
    // Fetcher try/catch wrap helpers.
    //
    // Every emitted fetcher returns DataFetcherResult<P> (sync) or
    // CompletableFuture<DataFetcherResult<P>> (async). The success arm wraps the
    // produced payload; the catch arm forks on the field's ErrorChannel:
    //   - present  -> the Outcome wrapper's error arm, the channel's claim
    //   - empty    -> ErrorRouter.surfaceClientErrorOrRedact(e, env)
    // The no-channel disposition is uniform across sync catch arms and async
    // .exceptionally arms; its one definition lives on
    // ErrorRouterClassGenerator.noChannelRouterCall.
    // -----------------------------------------------------------------------

    /** See {@link no.sikt.graphitron.render.FetcherResult#boxed}. */
    private static TypeName boxed(TypeName valueType) {
        return no.sikt.graphitron.render.FetcherResult.boxed(valueType);
    }

    /** See {@link no.sikt.graphitron.render.FetcherResult#syncResultType}. */
    private static TypeName syncResultType(TypeName valueType) {
        return no.sikt.graphitron.render.FetcherResult.syncResultType(valueType);
    }

    /** {@code CompletableFuture<DataFetcherResult<P>>}; primitives box. */
    private static TypeName asyncResultType(TypeName valueType) {
        return ParameterizedTypeName.get(COMPLETABLE_FUTURE, syncResultType(valueType));
    }

    private static ClassName errorRouterClass(String outputPackage) {
        return ClassName.get(
            outputPackage + ".schema",
            no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator.CLASS_NAME);
    }

    private static ClassName errorMappingsClass(String outputPackage) {
        return ErrorRouterClassGenerator.mappingsClass(outputPackage);
    }

    /**
     * Builds the standard catch arm for a synchronous fetcher without a typed-error channel: route
     * the throw through {@code ErrorRouter.surfaceClientErrorOrRedact} (emitted at
     * {@code <outputPackage>.schema.ErrorRouter}). A {@code GraphitronClientException} (e.g. a
     * malformed/wrong-type {@code @nodeId} filter id) surfaces its real message; every other
     * throwable redacts to a correlation id.
     */
    private static CodeBlock noChannelCatchArm(String outputPackage) {
        return CodeBlock.of("return $L;\n",
            no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator
                .noChannelRouterCall(outputPackage, "e"));
    }

    /**
     * Builds the success-path return statement for a synchronous fetcher: wraps the named
     * payload local in a {@code DataFetcherResult<P>}. Caller is responsible for declaring
     * the local first.
     */
    private static CodeBlock returnSyncSuccess(TypeName valueType, String payloadLocal) {
        return returnSyncSuccess(valueType, payloadLocal, ConnectionKeyHandDown.none());
    }

    /**
     * {@link #returnSyncSuccess(TypeName, String)} with a hand-down: routed tenant sites pass
     * {@code TenantDslEmitter.Resolution#handDown()} so the divined tenant key rides down the
     * subtree ({@link ConnectionKeyHandDown#none()} everywhere else, keeping the single-tenant form
     * byte-identical).
     */
    private static CodeBlock returnSyncSuccess(TypeName valueType, String payloadLocal, ConnectionKeyHandDown handDown) {
        return no.sikt.graphitron.render.FetcherResult.success(valueType, payloadLocal, handDown);
    }

    /**
     * Async tail for fetchers whose body ends with a {@code CompletableFuture<P>} expression
     * (typically {@code loader.load(key, env)}). Adds {@code .thenApply(...)} to lift the
     * payload into a {@code DataFetcherResult<P>}, then {@code .exceptionally(...)} to route
     * any exception that escapes past the synchronous wrapper (DataLoader bookkeeping, etc.),
     * the disposition {@link #noChannelCatchArm} is for sync fetchers.
     */
    private static CodeBlock asyncWrapTail(TypeName valueType, String outputPackage) {
        return asyncWrapTail(valueType, outputPackage, ConnectionKeyHandDown.none());
    }

    /**
     * {@link #asyncWrapTail(TypeName, String)} with {@code handDown} riding the
     * result, so a fetcher that divined a tenant hands it down to the loaded value's subtree.
     */
    private static CodeBlock asyncWrapTail(TypeName valueType, String outputPackage,
                                           ConnectionKeyHandDown handDown) {
        return CodeBlock.builder()
            .add(".thenApply(payload -> $T.<$T>newResult().data(payload)$L.build())\n",
                DATA_FETCHER_RESULT, boxed(valueType), handDown.builderTail())
            .add(".exceptionally(t -> ").add(asyncRouterCall(outputPackage, "t")).add(")")
            .build();
    }

    /**
     * The ErrorRouter disposition for an async DataLoader-registering fetcher, as a bare expression
     * over the throwable local named {@code throwableVar}. One definition, shared by both arms that
     * can route an async fetcher's throw: the {@code .exceptionally(t -> …)}
     * tail in {@link #asyncWrapTail} (an escaped <em>async</em> throw) and the synchronous
     * {@code try}/{@code catch (Throwable e)} guard {@link DataLoaderFetcherEmitter} wraps the
     * key extraction + dispatch in (a throw <em>before</em> loader dispatch, e.g. an
     * {@code into(...)} / accessor failure during key extraction). Threading the router call rather
     * than the whole tail keeps the disposition from drifting between the two arms. It redacts
     * via {@code surfaceClientErrorOrRedact}, which walks the cause chain so a DataLoader-wrapped
     * {@code CompletionException} still unwraps to the client-error marker.
     */
    private static CodeBlock asyncRouterCall(String outputPackage, String throwableVar) {
        return no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator
            .noChannelRouterCall(outputPackage, throwableVar);
    }

    /**
     * The synchronous {@code catch (Throwable e)} body for a DataLoader-registering fetcher: routes
     * the pre-dispatch throw through the same {@link #asyncRouterCall} disposition the async
     * {@code .exceptionally} arm uses, then lifts the resulting {@code DataFetcherResult<P>} into a
     * completed future so it satisfies the fetcher's {@code CompletableFuture<DataFetcherResult<P>>}
     * return type, so the sync catch and the async tail cannot disagree on the disposition.
     */
    private static CodeBlock dataLoaderSyncCatchBody(TypeName valueType, String outputPackage) {
        return CodeBlock.builder()
            .add("return $T.<$T>completedFuture(", COMPLETABLE_FUTURE, syncResultType(valueType))
            .add(asyncRouterCall(outputPackage, "e"))
            .add(");\n")
            .build();
    }

}

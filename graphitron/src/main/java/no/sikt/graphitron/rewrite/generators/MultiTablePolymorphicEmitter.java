package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.render.CompositeDecodeHelperRegistry;
import no.sikt.graphitron.render.ProjectionCall;
import no.sikt.graphitron.emit.KeyedValues;
import no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.model.NodeIdArgDispatch;
import no.sikt.graphitron.rewrite.model.OrderBySpec;
import no.sikt.graphitron.rewrite.model.ParticipantRef;
import no.sikt.graphitron.rewrite.model.PolymorphicOrdering;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.model.WhereFilter;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static no.sikt.graphitron.rewrite.generators.GeneratorUtils.*;

/**
 * Emits the two-stage fetcher methods for {@link QueryField.QueryInterfaceField} and
 * {@link QueryField.QueryUnionField} (multi-table polymorphism).
 *
 * <p>Stage 1 is one SQL statement: a narrow UNION ALL across participant tables projecting
 * {@code (__typename, __pk0__, ..., __pkN__)} per branch, plus any order slots. The database
 * orders the union in one shot, on plain columns: any declared order slots, then the key columns,
 * then {@code __typename}, which every dialect compares the same way. Stage 2 dispatches per {@code __typename} over a {@link KeyedValues} table (the same
 * shape the federation {@code _entities} dispatcher uses): one
 * {@code SELECT <Type>.$project(...) FROM t JOIN VALUES(...) ON t.PK = input.PK ORDER BY __idx__} per
 * non-empty group. Result records carry the synthetic {@code __typename} column projected as a
 * literal so the schema-class TypeResolver routes each row to the correct concrete GraphQL type.
 *
 * <p>Scope: PK-bearing participants with uniform PK arity per interface or union. The store's
 * {@code PARTICIPANT_WITHOUT_PRIMARY_KEY} and {@code PARTICIPANT_KEYS_DIFFER_IN_ARITY} refuse the rest
 * before code generation runs.
 */
public final class MultiTablePolymorphicEmitter {

    // Synthetic SQL column aliases for the stage-1 projection. The double-underscore wrapping
    // (__name__) is collision avoidance: these names live in the result-set column namespace
    // alongside real table columns, which the consumer's DB schema controls, so the wrapping keeps
    // a synthetic alias from colliding with a real column named `sort`, `idx`, `typename`, etc.
    // They reach generated code only as string literals (.as("__pk0__"), r.get("__typename")),
    // never as Java identifiers, so DunderFreeEmissionPipelineTest (which scans for
    // dunder-prefixed identifiers) leaves them alone.

    /**
     * Synthetic stage-1 projection column carrying the participant typename literal. The
     * literal's one home is {@link no.sikt.graphitron.command.ReservedAliases#TYPENAME} (its
     * readers span packages: this emitter's dispatchers, the emitted schema class's
     * {@code TypeResolver}, the federation entity dispatcher, and the node fetcher); this
     * constant is this emitter's read of it.
     */
    public static final String TYPENAME_COLUMN = no.sikt.graphitron.command.ReservedAliases.TYPENAME;
    /**
     * Synthetic projection alias carrying the discriminator value for a single-table discriminated
     * interface ({@code @table @discriminate}). The discriminated {@code TypeResolver} routes off this
     * alias rather than the raw discriminator column name: when the interface also exposes the
     * discriminator as a queryable field, the real column is projected by the participant {@code $project}
     * too, and a bare read of the unaliased name matches both projections ambiguously (jOOQ logs
     * {@code Ambiguous match found} and resolves to the first by luck). Same {@code __}-wrapping
     * collision-avoidance rationale as {@link #TYPENAME_COLUMN}; reaches generated code only as a string
     * literal (a {@code .as("__discriminator__")} projection and a {@code record.get(DSL.name(...))} read).
     * The literal's one home is {@link no.sikt.graphitron.command.ReservedAliases} (the
     * discriminated assembly now renders in {@code render}, which may not import this package);
     * this constant is the legacy tree's read of it.
     */
    public static final String DISCRIMINATOR_COLUMN =
        no.sikt.graphitron.command.ReservedAliases.DISCRIMINATOR;
    /**
     * Stage-1 parent-index column alias; drives the Java-side scatter back to the originating
     * parent row. The literal's one home is
     * {@link no.sikt.graphitron.command.ReservedAliases#IDX} (the batched launcher family
     * writes the same scatter key); this constant is this emitter's read of it.
     */
    public static final String IDX_COLUMN = no.sikt.graphitron.command.ReservedAliases.IDX;
    /**
     * Stage-1 windowed row-number alias; the outer SELECT filters {@code RN_COLUMN <= page.limit()}
     * for the per-partition limit. One home:
     * {@link no.sikt.graphitron.command.ReservedAliases#ROW_NUMBER}.
     */
    public static final String RN_COLUMN = no.sikt.graphitron.command.ReservedAliases.ROW_NUMBER;
    /**
     * Stage-1 key projection alias prefix; the key position is appended ({@code __pk0__},
     * {@code __pk1__}, …). Stage 2 dispatches on these columns, and the union orders and seeks on
     * them; see {@link #keyAlias}.
     */
    public static final String PK_COLUMN_PREFIX = "__pk";
    /** Stage-1 PK projection alias suffix. */
    public static final String PK_COLUMN_SUFFIX = "__";
    /**
     * Order-slot projection alias prefix; the slot's ordinal and {@link #PK_COLUMN_SUFFIX} are
     * appended ({@code __ord0__}, {@code __ord1__}, …). One alias per
     * {@link PolymorphicOrdering.Slot}, projected into every stage-1 branch and, on the connection
     * arm, re-projected on each stage-2 record so the per-edge cursor can read it back.
     */
    public static final String ORDER_SLOT_PREFIX = "__ord";

    private static String slotAlias(PolymorphicOrdering.Slot slot) {
        return ORDER_SLOT_PREFIX + slot.ordinal() + PK_COLUMN_SUFFIX;
    }

    /** The alias a branch projects its key column at {@code position} under. */
    private static String keyAlias(int position) {
        return PK_COLUMN_PREFIX + position + PK_COLUMN_SUFFIX;
    }

    /** The emitted local holding the typed key field at {@code position}. */
    private static String keyLocal(int position) {
        return "key" + position;
    }

    private static final ClassName ARRAY_LIST          = ClassName.get("java.util", "ArrayList");
    private static final ClassName LINKED_HASH_MAP     = ClassName.get("java.util", "LinkedHashMap");
    private static final ClassName COLLECTIONS         = ClassName.get("java.util", "Collections");
    private static final ClassName MAP                 = ClassName.get("java.util", "Map");
    private static final ClassName FIELD               = ClassName.get("org.jooq", "Field");
    private static final ClassName SORT_FIELD          = ClassName.get("org.jooq", "SortField");
    private static final ClassName TABLE               = ClassName.get("org.jooq", "Table");
    private static final ClassName DSL_CONTEXT         = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName ROW1                = ClassName.get("org.jooq", "Row1");
    private static final ClassName ROW2                = ClassName.get("org.jooq", "Row2");
    private static final ClassName RECORD2             = ClassName.get("org.jooq", "Record2");
    private static final ClassName DATA_LOADER         = ClassName.get("org.dataloader", "DataLoader");
    private static final ClassName BATCH_LOADER_ENV    = ClassName.get("org.dataloader", "BatchLoaderEnvironment");
    private static final ClassName COMPLETABLE_FUTURE  = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName DATA_FETCHER_RESULT = ClassName.get("graphql.execution", "DataFetcherResult");
    /** Stage-1 derived-table alias used by the connection-mode UNION-ALL wrapper. */
    private static final String CONNECTION_PAGES_ALIAS = "pages";
    /** Local variable name carrying the UNION-ALL derived table — referenced by both the page query and the carrier's {@code totalCount} count source. */
    private static final String CONNECTION_PAGES_LOCAL = "pagesTable";
    /** The env-dependent subject every fetcher here hands the {@link ParentSourceBinding}. */
    private static final CodeBlock ENV_SOURCE = CodeBlock.of("env.getSource()");

    private MultiTablePolymorphicEmitter() {}

    /**
     * Root-fetcher overload: emits the public main fetcher plus one private
     * {@code select<Participant>For<Field>} helper per table-bound participant. Stage 1's
     * UNION ALL has no per-branch WHERE; the SELECT spans the full participant tables.
     * {@code parentTypeName} names the coordinate's parent (the root operation type), from which
     * each filtered branch derives its participant glue method through the shared naming
     * vocabulary.
     */
    public static List<MethodSpec> emitMethods(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName,
            List<ParticipantRef> participants,
            Map<String, List<WhereFilter>> participantFilters,
            List<NodeIdArgDispatch> nodeIdArgDispatches,
            CompositeDecodeHelperRegistry registry,
            boolean isList,
            Optional<PolymorphicOrdering> ordering,
            String outputPackage) {
        return emitMethods(ctx, parentTypeName, fieldName, participants,
            BranchWhere.ofFilters(parentTypeName, fieldName, participantFilters, outputPackage),
            nodeIdArgDispatches, registry, isList, ordering, outputPackage);
    }

    /** The root fetcher with each branch's filter as {@code branchWhere} states it. */
    public static List<MethodSpec> emitMethods(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName,
            List<ParticipantRef> participants,
            BranchWhere branchWhere,
            List<NodeIdArgDispatch> nodeIdArgDispatches,
            CompositeDecodeHelperRegistry registry,
            boolean isList,
            Optional<PolymorphicOrdering> ordering,
            String outputPackage) {
        var tableBoundParticipants = participants.stream()
            .filter(p -> p instanceof ParticipantRef.TableBound)
            .map(p -> (ParticipantRef.TableBound) p)
            .toList();
        var methods = new ArrayList<MethodSpec>();
        methods.add(buildMainFetcher(ctx, parentTypeName, fieldName, tableBoundParticipants, branchWhere,
            nodeIdArgDispatches, registry, isList, ordering, outputPackage));
        for (var participant : tableBoundParticipants) {
            methods.add(buildPerTypenameSelect(fieldName, participant, false, List.of(), outputPackage));
        }
        if (ordering.isPresent() && !tableBoundParticipants.isEmpty()) {
            methods.add(buildOrderingHelper(ctx, parentTypeName, fieldName, ordering.get(), outputPackage));
        }
        return methods;
    }

    /**
     * Root connection-fetcher entry point. Emits the public main fetcher plus one private
     * {@code select<Participant>For<Field>} helper per table-bound participant. The main
     * fetcher returns a {@code DataFetcherResult} of the field's connection class; stage 1 wraps the
     * UNION-ALL of per-branch projections in a derived table {@code pages} so cursor decode +
     * seek + LIMIT N+1 apply uniformly across the union; stage 2 reuses the VALUES-JOIN
     * dispatch and projects the key columns as {@code __pk0__..__pkN__} on each typed Record so
     * {@code ConnectionHelper.encodeCursor} reads the cursor values by the names the seek uses.
     * {@code totalCount} runs a
     * polymorphic {@code SELECT count(*) FROM (UNION ALL) AS pages} via the same UNION-ALL
     * derived table the page query uses, lazy on selection.
     *
     * <p>Also serves the degenerate all-unbound child connection (nothing to batch: the inline
     * leaves' connection cardinality), whose emission is the root fetcher with no filters.
     *
     * <p>Scope: forward/backward pagination ({@code first}/{@code last}/{@code after}/
     * {@code before}) over participant keys of any arity.
     */
    public static List<MethodSpec> emitRootConnectionMethods(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName,
            List<ParticipantRef> participants,
            Map<String, List<WhereFilter>> participantFilters,
            List<NodeIdArgDispatch> nodeIdArgDispatches,
            CompositeDecodeHelperRegistry registry,
            int defaultPageSize,
            Optional<PolymorphicOrdering> ordering,
            String outputPackage,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connection) {
        return emitRootConnectionMethods(ctx, parentTypeName, fieldName, participants,
            BranchWhere.ofFilters(parentTypeName, fieldName, participantFilters, outputPackage), nodeIdArgDispatches,
            registry, defaultPageSize, ordering, outputPackage, connection);
    }

    /** The root connection with each branch's filter as {@code branchWhere} states it. */
    public static List<MethodSpec> emitRootConnectionMethods(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName,
            List<ParticipantRef> participants,
            BranchWhere branchWhere,
            List<NodeIdArgDispatch> nodeIdArgDispatches,
            CompositeDecodeHelperRegistry registry,
            int defaultPageSize,
            Optional<PolymorphicOrdering> ordering,
            String outputPackage,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connection) {
        var tableBoundParticipants = participants.stream()
            .filter(p -> p instanceof ParticipantRef.TableBound)
            .map(p -> (ParticipantRef.TableBound) p)
            .toList();
        var slots = ordering.map(PolymorphicOrdering::slots).orElse(List.of());
        var methods = new ArrayList<MethodSpec>();
        methods.add(buildRootConnectionFetcher(ctx, parentTypeName, fieldName, tableBoundParticipants,
            branchWhere, nodeIdArgDispatches, registry, defaultPageSize, ordering, outputPackage, connection));
        for (var participant : tableBoundParticipants) {
            methods.add(buildPerTypenameSelect(fieldName, participant, true, slots,
                outputPackage));
        }
        if (ordering.isPresent() && !tableBoundParticipants.isEmpty()) {
            methods.add(buildOrderingHelper(ctx, parentTypeName, fieldName, ordering.get(), outputPackage));
        }
        return methods;
    }

    // ===== Matches-none guard for per-participant @nodeId dispatch =====

    /**
     * The field-level client error a dispatching {@code @nodeId} argument keeps alive.
     *
     * <p>When the participants of a multitable root resolve different node types for one
     * {@code @nodeId} argument, each branch prunes itself on a decode miss
     * ({@link no.sikt.graphitron.rewrite.model.CallSiteExtraction.PruneOnMismatch}), so exactly the
     * branch owning the supplied id contributes rows. Nothing in that lowering distinguishes
     * "belongs to a sibling branch" from "belongs to no branch at all": without this guard an id of
     * an unrelated node type, or a right-prefix-wrong-arity id, would prune every branch and degrade
     * to an empty result instead of the client error every other {@code @nodeId} argument surfaces.
     * So the fetcher checks each present wire id against every branch's decoder before stage 1 runs,
     * and throws the generated {@code GraphitronClientException} naming the candidate types when none
     * of them accepts it. {@code NodeIdEncoder.peekTypeId} is read only to word the message.
     *
     * <p>The decoders are the ones the branches consume, minted here as this class's own private
     * helpers through {@code registry}: the branch copies live on the participant
     * {@code <Type>Conditions} classes, which a fetcher body cannot reach.
     *
     * <p>Emitted by both root fetchers. {@code @asConnection} over this shape is admitted (with a
     * lint advisory) rather than rejected, and its per-branch WHERE carries the prune for free, so
     * without the guard there the no-branch-matches case would degrade to a silently empty page.
     */
    private static CodeBlock nodeIdDispatchGuard(List<NodeIdArgDispatch> dispatches,
            CompositeDecodeHelperRegistry registry, String outputPackage) {
        if (dispatches.isEmpty()) return CodeBlock.of("");
        var b = CodeBlock.builder();
        for (var dispatch : dispatches) {
            String wireLocal = dispatch.argName() + "NodeIdWire";
            b.addStatement("$T $L = env.getArguments().get($S)",
                Object.class, wireLocal, dispatch.argName());
            if (dispatch.list()) {
                String listLocal = dispatch.argName() + "NodeIdList";
                String elementLocal = dispatch.argName() + "NodeId";
                b.beginControlFlow("if ($L instanceof $T<?> $L)", wireLocal, LIST, listLocal);
                b.beginControlFlow("for ($T $L : $L)", Object.class, elementLocal, listLocal);
                // A null element is no id at all, so no branch owes it a decode: each branch's
                // prune-mode helper drops it, and [null] matches nothing rather than failing.
                b.beginControlFlow("if ($L != null && $L)",
                    elementLocal, noBranchDecodes(dispatch, registry, elementLocal));
                b.add(dispatchFailureThrow(dispatch, outputPackage, elementLocal));
                b.endControlFlow();
                b.endControlFlow();
                b.endControlFlow();
            } else {
                b.beginControlFlow("if ($L != null && $L)",
                    wireLocal, noBranchDecodes(dispatch, registry, wireLocal));
                b.add(dispatchFailureThrow(dispatch, outputPackage, wireLocal));
                b.endControlFlow();
            }
        }
        return b.build();
    }

    /** {@code decode<A>Key(wire) == null && decode<B>Key(wire) == null && ...} over every branch. */
    private static CodeBlock noBranchDecodes(NodeIdArgDispatch dispatch,
            CompositeDecodeHelperRegistry registry, String wireLocal) {
        var b = CodeBlock.builder();
        boolean first = true;
        for (var decode : dispatch.decodeByParticipant().values()) {
            if (!first) b.add(" && ");
            first = false;
            // Scalar mode whatever the argument's shape: the guard walks a list element by element,
            // and the list helper's all-mismatched-collapses-to-empty return cannot name the element.
            b.add("$L($L) == null",
                registry.register(decode, CompositeDecodeHelperRegistry.Mode.SKIP, false), wireLocal);
        }
        return b.build();
    }

    /**
     * The throw: peek the wire prefix, then raise the client error with the two-branch message. A
     * prefix matching one of the candidates means the id is that type's but its key arity is wrong,
     * which reads as malformed rather than as a wrong type.
     *
     * <p>The message itself lives on {@link no.sikt.graphitron.render.NodeIdDecodeFailure} beside its
     * single-candidate sibling, because a {@code @service} slot's polymorphic decode raises the same
     * failure at a different grain and one bad id must fail the same way at both.
     */
    private static CodeBlock dispatchFailureThrow(NodeIdArgDispatch dispatch,
            String outputPackage, String wireLocal) {
        var encoderClass = dispatch.decodeByParticipant().firstEntry().getValue().encoderClass();
        return no.sikt.graphitron.render.NodeIdDecodeFailure.multiCandidateThrowStatement(
            outputPackage, encoderClass,
            dispatch.decodeByParticipant().values().stream()
                .map(no.sikt.graphitron.rewrite.model.HelperRef.Decode::typeId).toList(),
            String.join(", ", dispatch.candidateNodeTypeNames()), wireLocal);
    }

    /**
     * Root-side fetcher (no parent-FK WHERE, no batching). Runs stage 1 (narrow UNION ALL of
     * per-branch {@code (typename, pk0..pkN)} projections), groups results by
     * {@code __typename} into binding tuples, dispatches per typename to the per-branch stage-2
     * helper, and merges the typed Records back in stage-1 order via the {@code Object[] result}
     * scatter pattern shared with the federation dispatcher.
     *
     * <p>Used for {@link QueryField.QueryInterfaceField} / {@link QueryField.QueryUnionField}'s
     * non-connection arm; child cases fork off in {@link #emitMethods}'s child overload.
     */
    private static MethodSpec buildMainFetcher(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName, List<ParticipantRef.TableBound> participants,
            BranchWhere branchWhere,
            List<NodeIdArgDispatch> nodeIdArgDispatches, CompositeDecodeHelperRegistry registry,
            boolean isList, Optional<PolymorphicOrdering> ordering, String outputPackage) {

        var listOfRecord = ParameterizedTypeName.get(LIST, RECORD);
        TypeName valueType = isList ? listOfRecord : RECORD;

        var builder = MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(syncResultType(valueType))
            .addParameter(ENV, "env");

        builder.beginControlFlow("try");
        // Routed per the field's classified arm; a polymorphic root whose participant filters
        // bind the tenant column divines and hands the key down like any ArgumentBound fetcher.
        var tenantDsl = TenantDslEmitter.resolveByName(ctx, fieldName, outputPackage);
        builder.addCode(tenantDsl.declaration());

        if (participants.isEmpty()) {
            // The store refuses a field over a union or interface with no table-bound participant
            // (FIELD_WITHOUT_FETCHER), an interface's own @table not counting, so the generator
            // never reaches one.
            throw new IllegalStateException("Graphitron generator bug: '" + fieldName + "' is fetched per"
                + " table-bound participant but has none; FIELD_WITHOUT_FETCHER refuses it before generation");
        }

        // Ahead of stage 1: an id no branch can decode is a client mistake, not an empty result.
        builder.addCode(nodeIdDispatchGuard(nodeIdArgDispatches, registry, outputPackage));

        // The outer order: the lowered ordering's sort list when the read has one (a list), else
        // the key columns; either way __typename follows as the cross-participant tiebreaker.
        int pkArity = participants.get(0).table().primaryKeyColumns().size();
        CodeBlock outerOrder;
        if (ordering.isPresent()) {
            builder.addStatement("$T ordering = $L(env)", orderByResultClass(outputPackage),
                orderingHelperName(parentTypeName, fieldName, outputPackage));
            outerOrder = CodeBlock.of("ordering.sortFields()");
        } else {
            outerOrder = keyOrderReferences(pkArity, true);
        }
        builder.addCode(buildStage1Block(participants, branchWhere,
            ordering.map(PolymorphicOrdering::slots).orElse(List.of()), outerOrder));

        builder.addStatement("Object[] result = new Object[stage1.size()]");
        builder.addCode(buildPerTypenameDispatcher(participants, fieldName, pkArity));

        if (isList) {
            builder.addStatement("$T payload = new $T<>(stage1.size())", listOfRecord, ARRAY_LIST);
            builder.beginControlFlow("for (Object o : result)");
            builder.addStatement("if (o instanceof $T r) payload.add(r)", RECORD);
            builder.endControlFlow();
        } else {
            builder.addStatement("$T payload = result.length == 0 ? null : ($T) result[0]", RECORD, RECORD);
        }
        builder.addCode(returnSyncSuccess(valueType, "payload", tenantDsl.handDown()));
        builder.nextControlFlow("catch ($T e)", Exception.class);
        builder.addCode(noChannelCatchArm(outputPackage));
        builder.endControlFlow();
        return builder.build();
    }

    /**
     * Shared per-typename dispatch helper. Groups stage-1 rows by {@code __typename} into
     * {@code (idx, pks)} bindings, then dispatches per typename to the stage-2 helper that
     * scatters typed Records back into {@code result[idx]}. Used by {@link #buildMainFetcher}
     * (root); the windowed-CTE
     * connection-rows arm has a structurally different stage-2 over the ranked CTE and stays
     * inline.
     */
    private static CodeBlock buildPerTypenameDispatcher(
            List<ParticipantRef.TableBound> participants, String fieldName, int pkArity) {
        var b = CodeBlock.builder();
        var listOfObjArray = ParameterizedTypeName.get(LIST, ArrayTypeName.of(ClassName.get(Object.class)));
        var byTypeMap = ParameterizedTypeName.get(MAP, ClassName.get(String.class), listOfObjArray);
        b.addStatement("$T byType = new $T<>()", byTypeMap, LINKED_HASH_MAP);
        b.beginControlFlow("for (int i = 0; i < stage1.size(); i++)");
        b.addStatement("$T r = stage1.get(i)", RECORD);
        b.addStatement("String tn = r.get($S, String.class)", TYPENAME_COLUMN);
        var pksBuilder = CodeBlock.builder().add("new Object[]{");
        for (int s = 0; s < pkArity; s++) {
            if (s > 0) pksBuilder.add(", ");
            pksBuilder.add("r.get($S)", keyAlias(s));
        }
        pksBuilder.add("}");
        b.addStatement("Object[] pks = $L", pksBuilder.build());
        b.addStatement("byType.computeIfAbsent(tn, k -> new $T<>()).add(new Object[]{i, pks})", ARRAY_LIST);
        b.endControlFlow();
        for (var participant : participants) {
            String typeName = participant.typeName();
            b.beginControlFlow("if (byType.containsKey($S))", typeName);
            b.addStatement("$L(byType.get($S), env, dsl, result)",
                perTypenameMethodName(fieldName, typeName), typeName);
            b.endControlFlow();
        }
        return b.build();
    }

    /**
     * Root connection main fetcher. Mirrors {@link #buildMainFetcher} for the
     * list path but returns a {@code DataFetcherResult} of the field's connection class: stage 1 wraps the
     * per-branch UNION ALL in a derived table {@code pages} and applies
     * {@code .orderBy/.seek/.limit} from a {@code ConnectionHelper.PageRequest} so cursor
     * decoding and page-size + 1 over-fetch happen against the union as a whole; stage 2
     * dispatches per-typename and the resulting typed Records carry both {@code __typename}
     * (for the schema-class TypeResolver) and the {@code __pk0__..__pkN__} key columns (for
     * {@code ConnectionHelper.encodeCursor}).
     *
     * <p>The connection's count closure counts {@code (pagesTable, DSL.noCondition())}, so the
     * same UNION-ALL derived table backs both the page query and the count's
     * {@code SELECT count(*)}; the count stays lazy on selection (it runs only when the client
     * picks the field). A field with no table-bound participant is refused before generation
     * ({@code FIELD_WITHOUT_FETCHER}).
     *
     * <p>The order and the cursor columns come from the field's lowered ordering. The one caller
     * without an ordering is the degenerate all-unbound child connection, which lowers none; it
     * orders by the key columns, typed by the first participant's, then {@code __typename}, which
     * is the order the primary-key fallback lowers to on a root.
     */
    private static MethodSpec buildRootConnectionFetcher(
            TypeFetcherEmissionContext ctx,
            String parentTypeName,
            String fieldName, List<ParticipantRef.TableBound> participants,
            BranchWhere branchWhere,
            List<NodeIdArgDispatch> nodeIdArgDispatches, CompositeDecodeHelperRegistry registry,
            int defaultPageSize, Optional<PolymorphicOrdering> ordering, String outputPackage,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connection) {

        var connectionHelperClass = ClassName.get(outputPackage + ".util",
            no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.CLASS_NAME);
        var pageRequestClass = ClassName.get(outputPackage + ".util",
            "ConnectionHelper", "PageRequest");

        TypeName valueType = no.sikt.graphitron.emit.ConnectionConstruction.classOf(connectionHelperClass,
            connection);

        var builder = MethodSpec.methodBuilder(fieldName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(syncResultType(valueType))
            .addParameter(ENV, "env");

        builder.beginControlFlow("try");
        // Routed per the field's classified arm (see buildMainFetcher's non-connection twin).
        var tenantDsl = TenantDslEmitter.resolveByName(ctx, fieldName, outputPackage);
        builder.addCode(tenantDsl.declaration());

        if (participants.isEmpty()) {
            // The store refuses a field over a union or interface with no table-bound participant
            // (FIELD_WITHOUT_FETCHER), an interface's own @table not counting, so the generator
            // never reaches one.
            throw new IllegalStateException("Graphitron generator bug: '" + fieldName + "' is fetched per"
                + " table-bound participant but has none; FIELD_WITHOUT_FETCHER refuses it before generation");
        }

        // Ahead of stage 1, exactly as the list twin: without it a no-branch-matches id would
        // silently page empty instead of surfacing the client error.
        builder.addCode(nodeIdDispatchGuard(nodeIdArgDispatches, registry, outputPackage));

        // The key fields, typed by DataType: the stage-1 outer select reads them, and on the
        // ordering-less arm they are the order and the cursor columns as well.
        var keyTyping = ordering.map(MultiTablePolymorphicEmitter::keyTypingColumns)
            .orElseGet(() -> firstParticipantKeyTypingColumns(participants,
                participants.get(0).table().primaryKeyColumns().size()));
        int pkArity = keyTyping.size();
        builder.addCode(declareKeyFields(ctx, keyTyping));
        var listOfSortField = ParameterizedTypeName.get(LIST, ParameterizedTypeName.get(SORT_FIELD,
            WildcardTypeName.subtypeOf(Object.class)));
        var fieldWildcard = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        var listOfFieldWildcard = ParameterizedTypeName.get(LIST, fieldWildcard);

        // __typename ASC follows the key as a secondary sort and as a seek tiebreaker so rows with
        // identical keys across participants (e.g. Film(1) and Actor(1)) order deterministically
        // and a cursor at a tie resolves consistently across pages. Without it, ties resolve
        // undefined-order on the database side, and pagination at a tie boundary can
        // double-count or skip rows depending on the planner.
        if (ordering.isPresent()) {
            // The lowered ordering chooses the page order and the cursor columns together: the
            // seek derives from extraFields positionally, so the two lists must never diverge.
            // The helper appends the key fields and __typename after the author's slots.
            builder.addStatement("$T ordering = $L(env)", orderByResultClass(outputPackage),
                orderingHelperName(parentTypeName, fieldName, outputPackage));
            builder.addStatement("$T orderBy = ordering.sortFields()", listOfSortField);
            builder.addStatement("$T extraFields = new $T<>(ordering.columns())",
                listOfFieldWildcard, ARRAY_LIST);
        } else {
            builder.addCode(declareTieField());
            var keyAndTie = keyAndTieLocals(pkArity);
            builder.addStatement("$T orderBy = $T.of($L)", listOfSortField, LIST,
                CodeBlock.join(keyAndTie.stream().map(l -> CodeBlock.of("$L.asc()", l)).toList(), ", "));
            builder.addStatement("$T extraFields = new $T<>($T.<$T>of($L))",
                listOfFieldWildcard, ARRAY_LIST, LIST, fieldWildcard, String.join(", ", keyAndTie));
        }

        builder.addStatement("$T first = env.getArgument($S)", ClassName.get(Integer.class), "first");
        builder.addStatement("$T last = env.getArgument($S)", ClassName.get(Integer.class), "last");
        builder.addStatement("String after = env.getArgument($S)", "after");
        builder.addStatement("String before = env.getArgument($S)", "before");

        builder.addStatement("$T page = $T.pageRequest(first, last, after, before, $L,\n"
            + "        orderBy, extraFields, $T.of())",
            pageRequestClass, connectionHelperClass, defaultPageSize, LIST);

        // Stage 1: UNION ALL of branches as derived table; outer SELECT applies .orderBy/.seek/.limit.
        builder.addCode(buildStage1ConnectionBlock(participants, branchWhere,
            parentTypeName, fieldName, outputPackage,
            ordering.map(PolymorphicOrdering::slots).orElse(List.of()), pkArity,
            connectionHelperClass, connection));

        // Stage 1.5: group stage-1 rows by __typename into (idx, pks) bindings. Reads all
        // {@code __pk0__..__pkN__} columns per row so the per-typename helper has the full PK
        // tuple for its keyed VALUES table.
        builder.addStatement("Object[] result = new Object[stage1.size()]");
        var listOfObjArray = ParameterizedTypeName.get(LIST, ArrayTypeName.of(ClassName.get(Object.class)));
        var byTypeMap = ParameterizedTypeName.get(MAP, ClassName.get(String.class), listOfObjArray);
        builder.addStatement("$T byType = new $T<>()", byTypeMap, LINKED_HASH_MAP);
        builder.beginControlFlow("for (int i = 0; i < stage1.size(); i++)");
        builder.addStatement("$T r = stage1.get(i)", RECORD);
        builder.addStatement("String tn = r.get($S, String.class)", TYPENAME_COLUMN);
        var pksBuilder = CodeBlock.builder().add("new Object[]{");
        for (int s = 0; s < pkArity; s++) {
            if (s > 0) pksBuilder.add(", ");
            pksBuilder.add("r.get($S)", keyAlias(s));
        }
        pksBuilder.add("}");
        builder.addStatement("Object[] pks = $L", pksBuilder.build());
        builder.addStatement("byType.computeIfAbsent(tn, k -> new $T<>()).add(new Object[]{i, pks})", ARRAY_LIST);
        builder.endControlFlow();

        // Stage 2: per-typename dispatch.
        for (var participant : participants) {
            String typeName = participant.typeName();
            builder.beginControlFlow("if (byType.containsKey($S))", typeName);
            builder.addStatement("$L(byType.get($S), env, dsl, result, page.extraFields())",
                perTypenameMethodName(fieldName, typeName), typeName);
            builder.endControlFlow();
        }

        // Merge: walk result[] in stage-1 order; each non-null entry is a typed Record carrying
        // __typename and the key columns. The connection is built over the page trimmed to pageSize.
        var listOfRecord = ParameterizedTypeName.get(LIST, RECORD);
        builder.addStatement("$T payload = new $T<>(stage1.size())", listOfRecord, ARRAY_LIST);
        builder.beginControlFlow("for (Object o : result)");
        builder.addStatement("if (o instanceof $T r) payload.add(r)", RECORD);
        builder.endControlFlow();

        // The count closure counts the same UNION-ALL derived table {@code pagesTable}, issuing
        // {@code SELECT count(*) FROM (UNION ALL) AS pages} lazily on selection.
        var count = no.sikt.graphitron.emit.ConnectionConstruction.countOf(CodeBlock.of(
            "new $T($L, $T.noCondition()).count($L)",
            connectionHelperClass.nestedClass(
                no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.SCOPED_CLASS_NAME),
            CONNECTION_PAGES_LOCAL, DSL,
            no.sikt.graphitron.emit.ConnectionConstruction.closureDsl(connectionHelperClass,
                TenantDslEmitter.isMultiTenant(ctx) || TenantDslEmitter.readsHandedDownKey(ctx),
                no.sikt.graphitron.emit.ConnectionConstruction.COUNT_ENV)));
        builder.addStatement("$T cr = $L", valueType, no.sikt.graphitron.emit.ConnectionConstruction.build(
            connectionHelperClass, connection, "payload", count, null));
        builder.addCode(returnSyncSuccess(valueType, "cr", tenantDsl.handDown()));
        builder.nextControlFlow("catch ($T e)", Exception.class);
        builder.addCode(noChannelCatchArm(outputPackage));
        builder.endControlFlow();
        return builder.build();
    }

    /**
     * Connection-mode stage 1: emits the per-branch UNION ALL of {@code (typename, pk0..pkN)}
     * projections (plus any order slots) as a derived table {@code pages} held in a local variable
     * {@code pagesTable} (typed {@code Table<?>}); the page query then runs
     * {@code dsl.select(...).from(pagesTable).orderBy().seek().limit().fetch()} so cursor
     * decoding and page-size + 1 over-fetch happen uniformly across the union.
     *
     * <p>Materialising the derived table as a local lets the connection fetcher pass the
     * <em>same</em> {@code Table<?>} reference into the connection's count closure, so
     * {@code totalCount} issues {@code SELECT count(*) FROM pagesTable} lazily on selection.
     * The count's condition is {@code DSL.noCondition()}; root
     * connections have no parent restriction.
     *
     * <p>The outer select reads the {@code key<I>} fields {@link #declareKeyFields} declared, so
     * the key columns it fetches are typed exactly as the seek binds them.
     */
    private static CodeBlock buildStage1ConnectionBlock(
            List<ParticipantRef.TableBound> participants,
            BranchWhere filterWhere,
            String parentTypeName, String fieldName, String outputPackage,
            List<PolymorphicOrdering.Slot> slots, int pkArity, ClassName connectionHelperClass,
            no.sikt.graphitron.emit.ConnectionsQuery.FieldConnection connection) {
        var b = CodeBlock.builder();

        for (var participant : participants) {
            var jooqTableClass = CatalogRefs.tableClass(participant.table());
            String alias = "stage1_" + participant.typeName();
            b.addStatement("$T $L = $T.$L", jooqTableClass, alias, CatalogRefs.constantsClass(participant.table()), participant.table().javaFieldName());
        }

        var tableWildcard = ParameterizedTypeName.get(TABLE, WildcardTypeName.subtypeOf(Object.class));
        b.add("$T $L =\n", tableWildcard, CONNECTION_PAGES_LOCAL);
        for (int p = 0; p < participants.size(); p++) {
            var participant = participants.get(p);
            String alias = "stage1_" + participant.typeName();
            // Root connection has no parent-FK restriction, so the branch WHERE is the @field
            // filter predicate alone.
            CodeBlock branchWhere = filterWhere.on(participant, alias);
            if (p == 0) {
                b.add("    dsl.select($L)\n", branchProjection(participant, alias, slots));
                b.add("        .from($L)\n", alias);
                if (branchWhere != null) {
                    b.add("        .where($L)\n", branchWhere);
                }
            } else {
                b.add("    .unionAll(dsl.select($L)\n", branchProjection(participant, alias, slots));
                if (branchWhere != null) {
                    b.add("        .from($L)\n", alias);
                    b.add("        .where($L))\n", branchWhere);
                } else {
                    b.add("        .from($L))\n", alias);
                }
            }
        }
        b.add("    .asTable($S);\n", CONNECTION_PAGES_ALIAS);

        var resultBound = ParameterizedTypeName.get(RESULT, WildcardTypeName.subtypeOf(RECORD));
        var fetch = CodeBlock.builder();
        fetch.add("dsl\n");
        fetch.add(".select(\n");
        fetch.add("    $T.field($T.name($S), $T.class)", DSL, DSL, TYPENAME_COLUMN, ClassName.get(String.class));
        for (int s = 0; s < pkArity; s++) {
            fetch.add(",\n    $L", keyLocal(s));
        }
        fetch.add(")\n");
        fetch.add(".from($L)\n", CONNECTION_PAGES_LOCAL);
        fetch.add(".orderBy(page.effectiveOrderBy())\n");
        fetch.add(".seek(page.seekFields())\n");
        fetch.add(".limit(page.limit())\n");
        fetch.add(".fetch()");
        // Nothing selected reads the page: stage 1 stays empty, so byType does too and no
        // per-typename statement runs.
        b.add(no.sikt.graphitron.emit.ConnectionConstruction.fetchPage(connectionHelperClass, connection,
            resultBound, "stage1", fetch.build()));
        return b.build();
    }

    /**
     * Emits the stage-1 SELECT chain: one branch per participant, glued by {@code .unionAll(...)}.
     * Each branch projects {@code DSL.inline("<TypeName>").as("__typename")} plus the participant's
     * PK columns aliased to {@code __pk0__..__pkN__}, plus any order slots; {@code outerOrder}
     * orders the union by those aliases. This is the root form: a branch is filtered by the
     * field's own filters only, a child over participants on tables of their own being the store's
     * load.
     *
     * <p>The result is declared as {@code Result<? extends Record>} so jOOQ's typed
     * {@code Result<RecordN<...>>} inference (one type-arg per projected column) widens to a
     * uniform Record-iterable shape that the dispatch loop can consume without raw types.
     */
    private static CodeBlock buildStage1Block(
            List<ParticipantRef.TableBound> participants,
            BranchWhere filterWhere,
            List<PolymorphicOrdering.Slot> slots,
            CodeBlock outerOrder) {
        var b = CodeBlock.builder();

        for (var participant : participants) {
            declareBranchAlias(b, participant);
        }

        var resultBound = ParameterizedTypeName.get(RESULT,
            WildcardTypeName.subtypeOf(RECORD));
        b.add("$T stage1 = ", resultBound);
        for (int p = 0; p < participants.size(); p++) {
            var participant = participants.get(p);
            String alias = "stage1_" + participant.typeName();
            CodeBlock bridging = CodeBlock.of("");
            CodeBlock branchWhere = filterWhere.on(participant, alias);
            if (p == 0) {
                b.add("dsl.select($L)\n", branchProjection(participant, alias, slots));
                b.add("    .from($L)\n", alias);
                b.add("$L", bridging);
                if (branchWhere != null) {
                    b.add("    .where($L)\n", branchWhere);
                }
            } else {
                b.add("    .unionAll(dsl.select($L)\n", branchProjection(participant, alias, slots));
                b.add("        .from($L)\n", alias);
                b.add("$L", bridging);
                if (branchWhere != null) {
                    b.add("        .where($L))\n", branchWhere);
                } else {
                    b.add("    )\n");
                }
            }
        }
        b.add("    .orderBy($L)\n", outerOrder);
        b.add("    .fetch();\n");
        return b.build();
    }

    /**
     * Declares the participant's FROM alias {@code stage1_<Type>}, a plain unaliased table constant
     * whose columns the projection reads directly.
     */
    private static void declareBranchAlias(CodeBlock.Builder b, ParticipantRef.TableBound participant) {
        b.addStatement("$T $L = $T.$L", CatalogRefs.tableClass(participant.table()), "stage1_" + participant.typeName(),
            CatalogRefs.constantsClass(participant.table()), participant.table().javaFieldName());
    }

    /**
     * One stage-1 branch's filter predicate on its alias {@code stage1_<Type>}, or {@code null} where
     * the participant has none: one call of the participant's own condition method
     * ({@code <Parent>Conditions.<field>Participant_<Type>Condition}), handed the branch alias and
     * the fetcher's own {@code env.getArguments()}. Each participant's filters bind its own table, so
     * the branch call hands its own alias; the extraction plumbing (decode helpers, converter
     * coercions, shared-outer lifts) lives in the condition method's body.
     */
    @FunctionalInterface
    public interface BranchWhere {
        CodeBlock on(ParticipantRef.TableBound participant, String alias);

        /** No branch filters: a child's stage 1 is restricted by its parent correlation alone. */
        BranchWhere NONE = (participant, alias) -> null;

        /** Each branch's call as the walk's lowered filters shape it, the context handed where one reads it. */
        static BranchWhere ofFilters(String parentTypeName, String fieldName,
                Map<String, List<WhereFilter>> participantFilters, String outputPackage) {
            return (participant, alias) -> {
                var filters = participantFilters.getOrDefault(participant.typeName(), List.of());
                if (filters.isEmpty()) return null;
                var glue = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)
                    .participantConditionMethod(parentTypeName, fieldName, participant.typeName());
                return ConditionGlueCall.expression(glue, filters, alias, CodeBlock.of("env.getArguments()"));
            };
        }

        /** Each branch's call as its condition method's stored signature states it, by participant type. */
        static BranchWhere ofGlue(Map<String, no.sikt.graphitron.command.GlueCall> byParticipant) {
            return (participant, alias) -> {
                var glue = byParticipant.get(participant.typeName());
                if (glue == null) return null;
                var call = CodeBlock.builder().add("$T.$L($L, env.getArguments()",
                    ClassName.get(glue.method().owner().packageName(), glue.method().owner().simpleName()),
                    glue.method().methodName(), alias);
                if (glue.takesEnv()) call.add(", env");
                if (glue.takesDsl()) call.add(", dsl");
                return call.add(")").build();
            };
        }
    }

    /**
     * Builds the per-branch projection list (typename literal + key columns + order slots) used
     * inside one {@code dsl.select(...)} clause of the stage-1 union. Each slot
     * projects this participant's own column under the slot's alias, so every branch carries the
     * same slots in the same positions.
     */
    private static CodeBlock branchProjection(ParticipantRef.TableBound participant, String tableAlias,
            List<PolymorphicOrdering.Slot> slots) {
        var pks = participant.table().primaryKeyColumns();
        var b = CodeBlock.builder();
        b.add("$T.inline($S).as($S)", DSL, participant.typeName(), TYPENAME_COLUMN);
        for (int s = 0; s < pks.size(); s++) {
            b.add(", $L.$L.as($S)", tableAlias, pks.get(s).javaName(), keyAlias(s));
        }
        for (var slot : slots) {
            b.add(", $L.$L.as($S)", tableAlias, slotColumn(slot, participant).javaName(), slotAlias(slot));
        }
        return b.build();
    }

    private static ColumnRef slotColumn(PolymorphicOrdering.Slot slot, ParticipantRef.TableBound participant) {
        var column = slot.columnByParticipant().get(participant);
        if (column == null) {
            throw new IllegalStateException("Graphitron generator bug: order slot " + slot.ordinal()
                + " carries no column for participant '" + participant.typeName() + "'");
        }
        return column;
    }

    /**
     * Stage-2 per-typename SELECT helper: takes the stage-1 binding tuples for one typename,
     * issues the {@code VALUES (idx, pk0, ..., pkN) JOIN <table> ON t.PK = input.pk0 ... ORDER BY idx}
     * SELECT over a {@link KeyedValues} table, and scatters each typed Record back into
     * {@code result[idx]}.
     */
    private static MethodSpec buildPerTypenameSelect(
            String fieldName, ParticipantRef.TableBound participant,
            boolean includeKey,
            List<PolymorphicOrdering.Slot> slots,
            String outputPackage) {
        var jooqTableClass = CatalogRefs.tableClass(participant.table());
        var typeClass = ClassName.get(outputPackage + ".types", participant.typeName());

        var listOfBindings = ParameterizedTypeName.get(LIST, ArrayTypeName.of(ClassName.get(Object.class)));
        String tableLocal = "t";
        String inputAlias = decap(participant.typeName()) + "Input";
        List<ColumnRef> columns = participant.table().primaryKeyColumns();
        var input = new KeyedValues(inputAlias, CodeBlock.of("$L", tableLocal), columns);

        var b = CodeBlock.builder();
        b.addStatement("if (bindings.isEmpty()) return");
        b.addStatement("$T $L = $T.$L", jooqTableClass, tableLocal, CatalogRefs.constantsClass(participant.table()), participant.table().javaFieldName());

        // Each binding is its slot in the result and the participant's key values.
        b.addStatement("$T<$T> keys = new $T<>(bindings.size())", LIST, input.keyRowType(), ARRAY_LIST);
        b.beginControlFlow("for ($T binding : bindings)", ArrayTypeName.of(ClassName.get(Object.class)));
        b.addStatement("Object[] cols = (Object[]) binding[1]");
        var values = new java.util.ArrayList<CodeBlock>();
        for (int j = 0; j < columns.size(); j++) {
            values.add(CodeBlock.of("cols[$L]", j));
        }
        b.addStatement("keys.add($L)", input.keyRow(values));
        b.endControlFlow();
        b.add(input.declare("input", CodeBlock.of("bindings.size()"), CodeBlock.of("(int) bindings.get(i)[0]"), "keys"));

        // Field projection: <TypeName>.$project(...) plus the synthetic __typename literal so
        // the schema-class TypeResolver routes each row back to its concrete GraphQL type.
        // The fetched field's selection, scoped to the participants' level (the node level for a
        // connection, which is exactly when the key columns ride along), is restricted to this
        // participant's occurrences via SelectionOccurrences.restrictTo, so the per-typename
        // SELECT projects only columns actually requested for this variant and a key another
        // participant's fragment reuses for a different field never reaches this one.
        var fieldWildcard = ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class));
        var arrayListOfField = ParameterizedTypeName.get(ARRAY_LIST, fieldWildcard);
        var occurrences = ProjectionCall.selectionOccurrencesClass(outputPackage);
        b.addStatement("$T fields = new $T($L)",
            arrayListOfField, arrayListOfField,
            ProjectionCall.fromGrouped(typeClass,
                CodeBlock.of("$T.restrictTo($L, $S)", occurrences,
                    ProjectionCall.envSelection(occurrences, no.sikt.graphitron.emit.ProjectionCalls.SelectionScope.of(includeKey)),
                    participant.typeName()),
                CodeBlock.of("$L", tableLocal), no.sikt.graphitron.emit.ProjectionCalls.NO_ROW_GATE));
        b.addStatement("fields.add($T.inline($S).as($S))", DSL, participant.typeName(), TYPENAME_COLUMN);

        // Connection mode: the participant's own column standing at each name an order column of
        // the page carries, held in one map. Each key column (and each of the lowered ordering's
        // slots, empty on every path but the root connection) is projected from it under its
        // stage-1 alias, so {@code ConnectionHelper.encodeCursor} reads the cursor values by the
        // names the seek uses; and the database's text of every order column the database writes
        // is cast from it, so the edge carries its own cursor text. The order columns arrive as
        // the page's extraFields and are matched by name, since a root's ordering is chosen per
        // request. The VALUES input is aliased by the key columns' SQL names, so nothing collides.
        if (includeKey) {
            var mapOfField = ParameterizedTypeName.get(MAP, ClassName.get(String.class), fieldWildcard);
            b.addStatement("$T byName = new $T<>()", mapOfField, LINKED_HASH_MAP);
            var pks = participant.table().primaryKeyColumns();
            for (int i = 0; i < pks.size(); i++) {
                b.addStatement("byName.put($S, $L.$L)", keyAlias(i), tableLocal, pks.get(i).javaName());
            }
            for (var slot : slots) {
                b.addStatement("byName.put($S, $L.$L)", slotAlias(slot), tableLocal, slotColumn(slot, participant).javaName());
            }
            b.addStatement("byName.forEach((name, column) -> fields.add(column.as(name)))");
            b.addStatement("byName.put($S, $T.inline($S))", TYPENAME_COLUMN, DSL, participant.typeName());
            b.addStatement("$T sources = new $T<>(extraFields.size())", arrayListOfField, ARRAY_LIST);
            b.beginControlFlow("for ($T orderColumn : extraFields)", fieldWildcard);
            b.addStatement("$T source = byName.get(orderColumn.getName())", fieldWildcard);
            b.beginControlFlow("if (source == null)");
            b.addStatement("throw new $T($S + orderColumn.getName() + $S)", IllegalStateException.class,
                "Graphitron generator bug: order column '", "' names no column of participant '"
                    + participant.typeName() + "'");
            b.endControlFlow();
            b.addStatement("sources.add(source)");
            b.endControlFlow();
            b.addStatement("fields.addAll($T.cursorTexts(extraFields, sources))", ClassName.get(outputPackage + ".util",
                no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator.CLASS_NAME));
        } else if (!slots.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug: order slots reach the stage-2 select of '"
                + fieldName + "' outside connection mode");
        }

        // idx column from the input derived table — needed both for the projection and the
        // ORDER BY, so materialise once.
        var fieldOfInteger = ParameterizedTypeName.get(FIELD, ClassName.get(Integer.class));
        b.addStatement("$T idxCol = $L", fieldOfInteger, KeyedValues.index("input"));
        b.addStatement("fields.add(idxCol)");

        b.beginControlFlow("for ($T r : dsl.select(fields).from($L).join(input).on($L).orderBy(idxCol).fetch())",
            RECORD, tableLocal, input.on("input"));
        b.addStatement("int outIdx = r.get(idxCol)");
        b.addStatement("result[outIdx] = r");
        b.endControlFlow();

        var method = MethodSpec.methodBuilder(perTypenameMethodName(fieldName, participant.typeName()))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(listOfBindings, "bindings")
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(ArrayTypeName.of(ClassName.get(Object.class)), "result");
        if (includeKey) {
            method.addParameter(ParameterizedTypeName.get(LIST, fieldWildcard), "extraFields");
        }
        return method.addCode(b.build()).build();
    }

    /** The batched arms' parent input local, the batch's keys as a {@link KeyedValues} table. */
    private static final String PARENT_INPUT = "parentInput";

    // ===== Lowered ordering =====

    /**
     * The typing column of each key slot, in key order. The validator rejects every field whose
     * lowered key is empty, so an empty one reaching the emitter is a generator bug.
     */
    private static List<Map.Entry<ParticipantRef.TableBound, ColumnRef>> keyTypingColumns(
            PolymorphicOrdering ordering) {
        if (ordering.key().isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug: a lowered multitable ordering"
                + " reached the emitter with no key slots; the validator rejects key-less and"
                + " mixed-arity participants");
        }
        return ordering.key().stream().map(PolymorphicOrdering.Slot::typingColumn).toList();
    }

    /**
     * The first participant's first {@code arity} key columns as typing columns, for the paths that
     * carry no lowered ordering and so no key slots.
     */
    private static List<Map.Entry<ParticipantRef.TableBound, ColumnRef>> firstParticipantKeyTypingColumns(
            List<ParticipantRef.TableBound> participants, int arity) {
        var first = participants.get(0);
        return first.table().primaryKeyColumns().subList(0, arity).stream()
            .map(column -> Map.entry(first, column))
            .toList();
    }

    /**
     * Declares one {@code Field<?> key<I>} local per key position, named by the {@code __pk<I>__}
     * alias every branch projects and typed by the position's typing column {@code DataType} less
     * its generator ({@link #typedFieldDeclaration}), the typing {@link #buildOrderingHelper} gives
     * declared slots: a converter on a key column rides the cursor decode, and the seek binds the
     * database type.
     */
    private static CodeBlock declareKeyFields(TypeFetcherEmissionContext ctx,
            List<Map.Entry<ParticipantRef.TableBound, ColumnRef>> typingColumns) {
        var b = CodeBlock.builder();
        for (int i = 0; i < typingColumns.size(); i++) {
            b.add(typedFieldDeclaration(ctx, keyLocal(i), keyAlias(i), typingColumns.get(i)));
        }
        return b.build();
    }

    /**
     * {@code Field<?> <local> = DSL.field(DSL.name("<alias>"), withoutGenerator(<Table>.<COLUMN>.getDataType()))}.
     *
     * <p>The declared field belongs to no table: it names an alias of the derived table. The
     * column's {@code DataType} is kept for its converter and binding, but a client-side computed
     * column's {@code DataType} also carries its generator, which jOOQ would run against the
     * field's owning table when it renders the field, and there is none. So the type goes through
     * the per-class {@link #buildWithoutGeneratorHelper() withoutGenerator} helper, which drops the
     * generator and is an equivalent copy for every other column. The branch projections keep the
     * generator, since each one renders against its own table.
     */
    private static CodeBlock typedFieldDeclaration(TypeFetcherEmissionContext ctx, String local, String alias,
            Map.Entry<ParticipantRef.TableBound, ColumnRef> typing) {
        var table = typing.getKey().table();
        var dataType = CodeBlock.of("$T.$L.$L.getDataType()",
            CatalogRefs.constantsClass(table), table.javaFieldName(), typing.getValue().javaName());
        return CodeBlock.builder().addStatement("$T $L = $T.field($T.name($S), $L)",
            ParameterizedTypeName.get(FIELD, WildcardTypeName.subtypeOf(Object.class)), local, DSL, DSL, alias,
            ctx.withoutGeneratorCall(dataType)).build();
    }

    /** The name of the per-class helper {@link #buildWithoutGeneratorHelper()} emits. */
    static final String WITHOUT_GENERATOR = "withoutGenerator";

    /**
     * The per-fetcher-class helper every {@link #typedFieldDeclaration} calls: the column's
     * {@code DataType} without a client-side generator. The cast picks the {@code Generator}
     * overload of {@code generatedAlwaysAs} without spelling the column's Java type, which a cast
     * at each call site would have to. The call records the helper on the class's
     * {@link TypeFetcherEmissionContext}, and class assembly drains it, so the helper is emitted
     * exactly when some declaration on the class calls it.
     *
     * <pre>{@code
     * private static <T> DataType<T> withoutGenerator(DataType<T> type) {
     *     return type.generatedAlwaysAs((Generator<?, ?, T>) null);
     * }
     * }</pre>
     */
    public static MethodSpec buildWithoutGeneratorHelper() {
        var t = TypeVariableName.get("T");
        var dataType = ParameterizedTypeName.get(ClassName.get("org.jooq", "DataType"), t);
        var generator = ParameterizedTypeName.get(ClassName.get("org.jooq", "Generator"),
            WildcardTypeName.subtypeOf(Object.class), WildcardTypeName.subtypeOf(Object.class), t);
        return MethodSpec.methodBuilder(WITHOUT_GENERATOR)
            .addJavadoc("The column's type without a client-side generator, which jOOQ would run with no owning table.\n")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(dataType)
            .addParameter(dataType, "type")
            .addStatement("return type.generatedAlwaysAs(($T) null)", generator)
            .build();
    }

    /** {@code Field<String> tieField}, the {@code __typename} tiebreaker. */
    private static CodeBlock declareTieField() {
        return CodeBlock.builder().addStatement("$T tieField = $T.field($T.name($S), $T.class)",
            ParameterizedTypeName.get(FIELD, ClassName.get(String.class)), DSL, DSL, TYPENAME_COLUMN,
            String.class).build();
    }

    /** {@code key0, ..., key<arity-1>, tieField}: the key fields then the type-name tiebreaker. */
    private static List<String> keyAndTieLocals(int arity) {
        var locals = new ArrayList<String>();
        for (int i = 0; i < arity; i++) locals.add(keyLocal(i));
        locals.add("tieField");
        return locals;
    }

    /**
     * The key columns as untyped name references, optionally followed by {@code __typename}: the
     * order of a stage-1 union that seeks nothing, and so binds no value that would need a
     * {@code DataType}. The aliases are the ones {@link #branchProjection} projects.
     */
    private static CodeBlock keyOrderReferences(int arity, boolean withTypename) {
        var refs = new ArrayList<CodeBlock>();
        for (int i = 0; i < arity; i++) {
            refs.add(CodeBlock.of("$T.field($T.name($S))", DSL, DSL, keyAlias(i)));
        }
        if (withTypename) {
            refs.add(CodeBlock.of("$T.field($T.name($S))", DSL, DSL, TYPENAME_COLUMN));
        }
        return CodeBlock.join(refs, ", ");
    }

    private static ClassName orderByResultClass(String outputPackage) {
        return ClassName.get(outputPackage + ".util",
            no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator.CLASS_NAME);
    }

    private static String orderingHelperName(String parentTypeName, String fieldName, String outputPackage) {
        return new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)
            .orderByHelperMethod(parentTypeName, fieldName).methodName();
    }

    /**
     * The per-field ordering helper of a multi-table polymorphic root, the sibling of the
     * single-table {@code <field>OrderBy} helper: it returns the {@code OrderByResult} the root
     * fetcher orders its stage-1 union by and, on the connection arm, encodes and seeks its cursor
     * on. Where the single-table helper orders an aliased table's columns, this one orders the
     * union's slot fields, so the choice among named orders happens at runtime while every branch's
     * projection stays fixed.
     *
     * <p>Each slot field, the key slots included, is typed by its first participant's column
     * {@code DataType} less its generator ({@link #typedFieldDeclaration}), never by a class, so a
     * converter rides the cursor decode and the seek binds the database type; the classifier's
     * agreement rules are what make that one column's type right for every branch. The key fields and {@code __typename} follow the author's columns as
     * the deterministic tiebreaker, and flip with a runtime {@code direction:} as the order's own
     * keys do, each from its written direction, so a descending request is the exact reverse of an
     * ascending one, ties included. Collation is carried on the model and, as
     * on every other ordering path, not emitted.
     */
    private static MethodSpec buildOrderingHelper(TypeFetcherEmissionContext ctx, String parentTypeName,
            String fieldName, PolymorphicOrdering ordering, String outputPackage) {
        var resultClass = orderByResultClass(outputPackage);
        var builder = MethodSpec.methodBuilder(orderingHelperName(parentTypeName, fieldName, outputPackage))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(resultClass)
            .addParameter(ENV, "env");
        int keyArity = keyTypingColumns(ordering).size();
        builder.addCode(declareKeyFields(ctx, keyTypingColumns(ordering)));
        builder.addCode(declareTieField());
        for (var slot : ordering.slots()) {
            builder.addCode(typedFieldDeclaration(ctx, slotLocal(slot), slotAlias(slot), slot.typingColumn()));
        }
        var base = orderResultExpr(ordering.base(), null, resultClass, ordering.slots(), keyArity);
        switch (ordering.surface()) {
            case PolymorphicOrdering.Surface.Fixed _ -> builder.addStatement("return $L", base);
            case PolymorphicOrdering.Surface.Argument arg -> {
                builder.addStatement("$T<$T, $T> orderArg = env.getArgument($S)", MAP, String.class, Object.class, arg.name());
                builder.addCode("if (orderArg == null) return $L;\n", base);
                builder.addStatement("$T field = ($T) orderArg.get($S)", String.class, String.class, arg.sortFieldName());
                builder.addStatement("boolean desc = $S.equals(orderArg.get($S))", "DESC", arg.directionFieldName());
                builder.addCode("return switch (field) {\n");
                builder.addCode("$>");
                for (var order : ordering.namedOrders()) {
                    builder.addCode("case $S -> $L;\n", order.name(),
                        orderResultExpr(order, CodeBlock.of("desc"), resultClass, ordering.slots(), keyArity));
                }
                builder.addCode("default -> $L;\n", base);
                builder.addCode("$<");
                builder.addCode("};\n");
            }
        }
        return builder.build();
    }

    private static String slotLocal(PolymorphicOrdering.Slot slot) {
        return "slot" + slot.ordinal();
    }

    /** One sort term and the cursor column it reads. */
    private record OrderedPart(CodeBlock sort, CodeBlock column) {}

    /**
     * The sort terms of one declared order, followed by the key-field / {@code __typename}
     * tiebreakers. {@code flip} is the runtime-descending expression when the
     * order is flipped by a runtime direction, else {@code null}. A declared slot sorts through
     * {@link no.sikt.graphitron.render.OrderByFragments#sortTerm}, so a nullable one sorts
     * {@code NULLS LAST}; the key and {@code __typename} tiebreakers are never {@code NULL} and state
     * no null placement.
     */
    private static List<OrderedPart> orderedParts(PolymorphicOrdering.SlotOrder order, CodeBlock flip,
            List<PolymorphicOrdering.Slot> slots, int keyArity) {
        var parts = new ArrayList<OrderedPart>();
        switch (order) {
            case PolymorphicOrdering.SlotOrder.OnSlots onSlots -> {
                for (var entry : onSlots.entries()) {
                    String local = "slot" + entry.slotOrdinal();
                    parts.add(new OrderedPart(no.sikt.graphitron.render.OrderByFragments.sortTerm(CodeBlock.of("$L", local),
                        entry.direction(), slots.get(entry.slotOrdinal()).nullable(), flip), CodeBlock.of("$L", local)));
                }
                for (int i = 0; i < keyArity; i++) {
                    parts.add(new OrderedPart(sortTerm(keyLocal(i), OrderBySpec.SortDirection.ASC, flip),
                        CodeBlock.of("$L", keyLocal(i))));
                }
            }
            case PolymorphicOrdering.SlotOrder.OnPrimaryKey key -> {
                for (int i = 0; i < keyArity; i++) {
                    parts.add(new OrderedPart(sortTerm(keyLocal(i), key.direction(), flip),
                        CodeBlock.of("$L", keyLocal(i))));
                }
            }
        }
        parts.add(new OrderedPart(sortTerm("tieField", OrderBySpec.SortDirection.ASC, flip),
            CodeBlock.of("tieField")));
        return parts;
    }

    private static CodeBlock sortTerm(String local, OrderBySpec.SortDirection direction, CodeBlock flip) {
        return no.sikt.graphitron.render.OrderByFragments.sortTerm(CodeBlock.of("$L", local), direction, false, flip);
    }

    /**
     * {@code new OrderByResult(List.of(<sort terms>), List.of(<cursor columns>))} for one declared
     * order with its tiebreakers. {@code flip}, where a request's {@code direction:} reverses the order,
     * turns each term from its written direction.
     */
    private static CodeBlock orderResultExpr(PolymorphicOrdering.SlotOrder order, CodeBlock flip,
            ClassName resultClass, List<PolymorphicOrdering.Slot> slots, int keyArity) {
        var parts = orderedParts(order, flip, slots, keyArity);
        var sorts = CodeBlock.join(parts.stream().map(OrderedPart::sort).toList(), ", ");
        var cols = CodeBlock.join(parts.stream().map(OrderedPart::column).toList(), ", ");
        return CodeBlock.of("new $T($T.of($L), $T.of($L))", resultClass, LIST, sorts, LIST, cols);
    }

    private static String perTypenameMethodName(String fieldName, String typeName) {
        return "select" + typeName + "For" + cap(fieldName);
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String decap(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    // -- Mirror of TypeFetcherGenerator's private helpers; copied to keep this emitter
    // -- self-contained.

    private static TypeName syncResultType(TypeName valueType) {
        return ParameterizedTypeName.get(
            ClassName.get("graphql.execution", "DataFetcherResult"),
            valueType.isPrimitive() ? valueType.box() : valueType);
    }

    private static CodeBlock returnSyncSuccess(TypeName valueType, String payloadLocal) {
        return returnSyncSuccess(valueType, payloadLocal, no.sikt.graphitron.render.ConnectionKeyHandDown.none());
    }

    /**
     * {@link #returnSyncSuccess(TypeName, String)} with a hand-down: routed tenant sites pass
     * {@code TenantDslEmitter.Resolution#handDown()} so a divined key rides down the subtree
     * ({@code ConnectionKeyHandDown.none()} everywhere else).
     */
    private static CodeBlock returnSyncSuccess(TypeName valueType, String payloadLocal,
            no.sikt.graphitron.render.ConnectionKeyHandDown handDown) {
        return no.sikt.graphitron.render.FetcherResult.success(valueType, payloadLocal, handDown);
    }

    private static CodeBlock noChannelCatchArm(String outputPackage) {
        // Route through surfaceClientErrorOrRedact so a GraphitronClientException (e.g. a
        // malformed/wrong-type @nodeId filter id) surfaces its real message while internal faults
        // still redact; uniform with TypeFetcherGenerator's no-channel arm via the shared
        // ErrorRouterClassGenerator.noChannelRouterCall definition.
        return CodeBlock.of("return $L;\n",
            no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator
                .noChannelRouterCall(outputPackage, "e"));
    }

}

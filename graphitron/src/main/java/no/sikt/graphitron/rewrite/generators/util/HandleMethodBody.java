package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.emit.EntityKeyQuery;
import no.sikt.graphitron.rewrite.model.TenantBinding;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Emits the decode of one federation representation for {@link EntityFetcherDispatchClassGenerator},
 * shared by both of its read paths ({@link #emitAlternativeCascade}), and the per-type
 * {@code handle<TypeName>} grouping body a multi-tenant build reads entities through.
 *
 * <p>The decode, per representation:
 * <ol>
 *   <li>Walk alternatives in priority order and pick the first resolvable alternative whose
 *       {@code requiredFields} are all present in the rep (excluding {@code __typename}). A voucher
 *       alternative comes first, so a representation carrying a voucher is verified or rejected and
 *       never resolved past it by plain key fields; the rest go most-specific first. No match: the
 *       slot stays {@code null}.</li>
 *   <li>Decode the rep into a column-value row: DIRECT coerces each rep field value through
 *       {@code ColumnValues.coerce}; NODE_ID passes {@code rep.id} through
 *       {@code NodeIdEncoder.decodeColumns}. A value that is not a value of its column skips the
 *       rep, so its slot stays {@code null} and nothing reaches SQL for it.</li>
 *   <li>Build a per-rep DFE (rebinding {@code arguments} to the rep's contents) so any in-rep
 *       argument reads inside the dispatched alternative resolve against the individual rep.</li>
 * </ol>
 *
 * <p>A build without a tenant column hands the decoded row to the loader for its (type,
 * alternative, connection key). A multi-tenant build groups it instead:
 * <ol>
 *   <li>Group bindings by alternative-index into a {@link java.util.LinkedHashMap}. Over a
 *       tenant-scoped entity ({@link TenantRouting#bound()}), the grouping widens to
 *       {@code Map<Integer, Map<Object, List<Object[]>>>}: each rep's tenant is read from its
 *       alternative's classified source, the decoded key at the tenant column's position
 *       (canonicalised through {@code OwnedConnections.tenantKeyOrNull}, a value that names no
 *       tenant leaving the rep ungrouped), so one batch spanning tenants splits into
 *       tenant-homogeneous groups instead of erroring or leaking.</li>
 *   <li>For each group, dispatch to {@code select<TypeName>Alt<N>(bindings, groupEnv, dsl, result)}
 *       with the group's own {@code DSLContext}: per-tenant acquisition through
 *       {@code OwnedConnections.dslForIfPermitted} for a bound entity (a tenant the source
 *       refuses leaves its group's slots {@code null}), and the key whose tenant part is empty for
 *       a global entity.</li>
 *   <li>Wrap each filled slot as a {@code DataFetcherResult<Record>}: a per-tenant group's rows
 *       carry the tenant the group was routed on as {@code localContext}, so the subtree below
 *       each row inherits it; a global entity's rows carry none.</li>
 * </ol>
 *
 * <p>Order preservation: result positions come from the rep's original index in the outer
 * representations list (passed in via {@code indices}); SQL ordering by the {@code idx} column
 * happens in {@link SelectMethodBody}.
 */
final class HandleMethodBody {

    private static final ClassName MAP             = ClassName.get("java.util", "Map");
    private static final ClassName LIST            = ClassName.get("java.util", "List");
    private static final ClassName ARRAY_LIST      = ClassName.get("java.util", "ArrayList");
    private static final ClassName LINKED_HASH_MAP = ClassName.get("java.util", "LinkedHashMap");
    private static final ClassName ENV             = ClassName.get("graphql.schema", "DataFetchingEnvironment");
    private static final ClassName ENV_IMPL        = ClassName.get("graphql.schema", "DataFetchingEnvironmentImpl");
    private static final ClassName DSL_CONTEXT     = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD          = ClassName.get("org.jooq", "Record");
    private static final ClassName DATA_FETCHER_RESULT = ClassName.get("graphql.execution", "DataFetcherResult");

    private HandleMethodBody() {}

    /**
     * The dispatch surface's tenant routing for one entity type, in a multi-tenant build (the only
     * build this grouping is emitted in; a build without a tenant column reads entities through
     * loaders). {@code bound} carries the per-alternative tenant sources for a tenant-scoped entity,
     * or {@code null} for a global entity (a global read, acquired through {@code dslDefault}, the
     * key whose tenant part is empty). {@code tenantKey} is the boxed tenant column type, the type
     * each tenant group's key is held in.
     */
    record TenantRouting(ClassName ownedConnections, Map<EntityKeyQuery.Identity, EntityTenantRouting.Source> bound,
                         TypeName tenantKey) {
        TenantRouting {
            java.util.Objects.requireNonNull(ownedConnections, "ownedConnections");
            java.util.Objects.requireNonNull(tenantKey, "tenantKey");
        }
    }

    static CodeBlock emit(EntityKeyQuery.Entity entity, ClassName nodeIdEncoder, TenantRouting routing) {
        java.util.Objects.requireNonNull(routing, "routing");
        var b = CodeBlock.builder();
        boolean perTenant = routing.bound() != null;
        emitGroupingMaps(b, perTenant);
        emitPerRepLoop(b, entity, nodeIdEncoder, routing);
        emitGroupDispatch(b, entity, routing);
        return b.build();
    }

    private static void emitGroupingMaps(CodeBlock.Builder b, boolean perTenant) {
        var objectArray = com.palantir.javapoet.ArrayTypeName.of(ClassName.get(Object.class));
        var listOfBindings = ParameterizedTypeName.get(LIST, objectArray);
        if (perTenant) {
            var byTenant = ParameterizedTypeName.get(MAP, ClassName.get(Object.class), listOfBindings);
            var outer = ParameterizedTypeName.get(MAP, ClassName.get(Integer.class), byTenant);
            b.addStatement("$T groups = new $T<>()", outer, LINKED_HASH_MAP);
        } else {
            var outer = ParameterizedTypeName.get(MAP, ClassName.get(Integer.class), listOfBindings);
            b.addStatement("$T groups = new $T<>()", outer, LINKED_HASH_MAP);
        }
    }

    private static void emitPerRepLoop(CodeBlock.Builder b, EntityKeyQuery.Entity entity,
                                       ClassName nodeIdEncoder, TenantRouting routing) {
        b.beginControlFlow("for (int idx : indices)");
        b.addStatement("$T<String, Object> rep = reps.get(idx)", MAP);
        emitAlternativeCascade(b, entity, nodeIdEncoder, CodeBlock.of("continue"),
            (arm, alt, altIndex) -> emitGroup(arm, entity, alt, altIndex, routing));
        b.endControlFlow();
    }

    /**
     * What an arm of {@link #emitAlternativeCascade} does with a representation it decoded: with
     * {@code rep}, {@code cols} (the alternative's key values in key order) and {@code repEnv} (the
     * per-representation environment) in scope.
     */
    @FunctionalInterface
    interface DecodedArm {
        void emit(CodeBlock.Builder b, EntityKeyQuery.Alternative alt, int altIndex);
    }

    /**
     * What an arm of {@link #emitAlternativeCascade} does with a representation that carries a voucher:
     * with {@code rep} in scope, the whole arm, its verification, decode and load included. Only the
     * entity loaders read a voucher alternative.
     */
    @FunctionalInterface
    interface VoucherArm {
        void emit(CodeBlock.Builder b, EntityKeyQuery.Alternative.Voucher voucher);
    }

    /**
     * The tenanted grouping's voucher arm, which is a generator fault: {@code @accept} in a
     * {@code <tenantColumn>} build is refused, so the grouping never meets a voucher alternative.
     */
    private static final VoucherArm NO_VOUCHERS = (b, voucher) -> {
        throw EntityKeys.voucherHasNoSelect(voucher);
    };

    /**
     * The one decode of a representation {@code rep} in scope, shared by the entity loaders and the
     * tenanted grouping: the resolvable alternative whose required fields {@code rep} carries, as an
     * if-else cascade in priority order (a voucher alternative first, then most-specific first); its key
     * values decoded into {@code cols} (DIRECT through {@code ColumnValues.coerce}, NODE_ID through
     * {@code NodeIdEncoder.decodeColumns}); the per-representation {@code repEnv}; then {@code decoded}.
     * A representation whose value is not a value of its column runs {@code skip}, a statement, and
     * nothing reaches SQL for it. A representation no alternative matches falls out of the cascade. A
     * voucher alternative's arm is {@code voucherArm}'s whole.
     */
    static void emitAlternativeCascade(CodeBlock.Builder b, EntityKeyQuery.Entity entity, ClassName nodeIdEncoder,
                                       CodeBlock skip, DecodedArm decoded) {
        emitAlternativeCascade(b, entity, nodeIdEncoder, skip, decoded, NO_VOUCHERS);
    }

    /** {@link #emitAlternativeCascade(CodeBlock.Builder, EntityKeyQuery.Entity, ClassName, CodeBlock, DecodedArm)}, with the voucher arm. */
    static void emitAlternativeCascade(CodeBlock.Builder b, EntityKeyQuery.Entity entity, ClassName nodeIdEncoder,
                                       CodeBlock skip, DecodedArm decoded, VoucherArm voucherArm) {
        var prioritized = priorityOrder(entity.alternatives());
        boolean any = false;
        for (var p : prioritized) {
            var alt = p.alt();
            if (!alt.resolvable()) continue;
            String cond = matchCondition(alt);
            if (any) {
                b.nextControlFlow("else if (" + cond + ")", matchArgs(alt));
            } else {
                b.beginControlFlow("if (" + cond + ")", matchArgs(alt));
                any = true;
            }
            if (alt instanceof EntityKeyQuery.Alternative.Voucher voucher) {
                voucherArm.emit(b, voucher);
                continue;
            }
            emitDecode(b, entity, alt, nodeIdEncoder, skip);
            decoded.emit(b, alt, p.declarationIndex());
        }
        if (any) {
            b.endControlFlow();
        }
    }

    private static String matchCondition(EntityKeyQuery.Alternative alt) {
        var sb = new StringBuilder();
        for (int i = 0; i < EntityKeys.requiredFields(alt).size(); i++) {
            if (i > 0) sb.append(" && ");
            sb.append("rep.containsKey($S)");
        }
        return sb.toString();
    }

    private static Object[] matchArgs(EntityKeyQuery.Alternative alt) {
        return EntityKeys.requiredFields(alt).toArray();
    }

    private static void emitDecode(
        CodeBlock.Builder b, EntityKeyQuery.Entity entity, EntityKeyQuery.Alternative alt,
        ClassName nodeIdEncoder, CodeBlock skip
    ) {
        // Exhaustive sealed switch with no default arm: a future third key shape is a compile
        // error at this fork rather than a silent runtime gap.
        switch (alt) {
            case EntityKeyQuery.Alternative.NodeId nodeId -> {
                // expectedTypeId: the resolved wire prefix (NodeType.typeId(), defaulted to the
                // type name at classify time; differs only when the consumer set an explicit
                // typeId). The builder resolved it; passing the raw typename here would silently
                // fail decode for typeId-overridden types.
                b.addStatement("Object idObj = rep.get($S)", "id");
                b.addStatement("if (!(idObj instanceof String idStr)) $L", skip);
                // decodeColumns refuses a malformed id, a wrong arity (an under-arity id would trip
                // AIOOBE inside select<Type>Alt<N>, an over-arity one resolve the wrong row) and a
                // key value that is not a value of its column (a wrapped number would resolve
                // another row). Each becomes a skipped rep (null slot), matching the
                // null-not-error contract.
                b.addStatement("Object[] cols = $T.decodeColumns($S, idStr, $L)",
                    nodeIdEncoder, nodeId.typeId(), columnRefs(entity, EntityKeys.columns(nodeId)));
                b.addStatement("if (cols == null) $L", skip);
            }
            case EntityKeyQuery.Alternative.Voucher voucher -> throw EntityKeys.voucherHasNoSelect(voucher);
            case EntityKeyQuery.Alternative.Direct direct -> {
                var bindings = direct.fields();
                var bindingColumns = EntityKeys.columns(direct);
                b.addStatement("Object[] cols = new Object[$L]", bindings.size());
                // Each authored key value takes the column's documented coercion, minus a wrap: a
                // value that binds as no value of its column skips the rep rather than reaching SQL.
                // ColumnValues lives beside the encoder in the util package.
                var columnValues = ClassName.get(nodeIdEncoder.packageName(), ColumnValuesClassGenerator.CLASS_NAME);
                for (int i = 0; i < bindings.size(); i++) {
                    b.addStatement("cols[$L] = $T.coerce($L.getDataType(), rep.get($S))", i, columnValues,
                        columnRef(entity, bindingColumns.get(i)), bindings.get(i).fieldName());
                    b.addStatement("if (cols[$L] == null) $L", i, skip);
                }
            }
        }
        // Per-rep DFE: carries arguments(rep) for any in-rep argument reads inside the
        // dispatched alternative. Built per-rep (not per-group) so a single representation's
        // rep map is the one the dispatched fetcher's env sees.
        b.addStatement("$T repEnv = $T.newDataFetchingEnvironment(env).arguments(rep).build()",
            ENV, ENV_IMPL);
    }

    private static void emitGroup(CodeBlock.Builder b, EntityKeyQuery.Entity entity, EntityKeyQuery.Alternative alt,
                                  int altIndex, TenantRouting routing) {
        TenantBinding.EntityRepBound.TenantSource source = routing.bound() != null
            ? tenantSource(entity, routing.bound(), alt, altIndex)
            : null;
        if (source != null) {
            // Each rep's tenant comes from the alternative's classified source, its own decoded
            // key. Grouping per (alternative, tenant) keeps every dispatched SELECT
            // tenant-homogeneous.
            // The group key is the canonical tenant, so the dispatch routes on it as it stands. A
            // decoded tenant slot that names no tenant skips the rep: a null slot, exactly like any
            // malformed id, rather than a throw that would fail the whole batch.
            CodeBlock tenantOfRep = switch (source) {
                case TenantBinding.EntityRepBound.TenantSource.KeyColumn key -> {
                    b.addStatement("$T tenantOfRep = $T.tenantKeyOrNull(cols[$L])",
                        routing.tenantKey(), routing.ownedConnections(), key.decodedPosition());
                    b.addStatement("if (tenantOfRep == null) continue");
                    yield CodeBlock.of("tenantOfRep");
                }
            };
            b.addStatement("groups.computeIfAbsent($L, k -> new $T<>())"
                + ".computeIfAbsent($L, k -> new $T<>())"
                + ".add(new Object[]{idx, cols, repEnv})",
                altIndex, LINKED_HASH_MAP, tenantOfRep, ARRAY_LIST);
        } else {
            b.addStatement("groups.computeIfAbsent($L, k -> new $T<>())"
                + ".add(new Object[]{idx, cols, repEnv})",
                altIndex, ARRAY_LIST);
        }
    }

    /** {@code Tables.<TABLE>.<COLUMN>} for one of the entity table's columns. */
    static CodeBlock columnRef(EntityKeyQuery.Entity entity, ColumnRef column) {
        return CodeBlock.of("$T.$L.$L", CatalogRefs.className(EntityKeys.tablesClass(entity)),
            entity.tableField(), column.javaName());
    }

    /** {@link #columnRef} for each column, comma-separated, in key order. */
    private static CodeBlock columnRefs(EntityKeyQuery.Entity entity, List<ColumnRef> columns) {
        return columns.stream().map(c -> columnRef(entity, c)).collect(CodeBlock.joining(", "));
    }

    /** Where {@code altIndex}'s representations read their tenant. */
    static TenantBinding.EntityRepBound.TenantSource tenantSource(
            EntityKeyQuery.Entity entity, Map<EntityKeyQuery.Identity, EntityTenantRouting.Source> bound,
            EntityKeyQuery.Alternative alt, int altIndex) {
        // A routed entity has a source for every resolvable alternative, so a miss here means the
        // routing and this emitter disagree. A key column source names its column, found here
        // among the columns the alternative selects by.
        var source = bound.get(alt.identity());
        if (source == null) {
            throw new IllegalStateException("Entity '" + entity.typeName() + "' is tenant-bound but key"
                + " alternative #" + altIndex + " carries no tenant source; classification and emission disagree.");
        }
        return switch (source) {
            case EntityTenantRouting.Source.KeyColumn key -> new TenantBinding.EntityRepBound.TenantSource.KeyColumn(
                EntityTenantRouting.positionOf(entity.typeName(), key, EntityKeys.columns(alt)));
        };
    }

    private static void emitGroupDispatch(CodeBlock.Builder b, EntityKeyQuery.Entity entity, TenantRouting routing) {
        var listOfBindings = ParameterizedTypeName.get(LIST,
            com.palantir.javapoet.ArrayTypeName.of(ClassName.get(Object.class)));
        boolean perTenant = routing.bound() != null;
        if (perTenant) {
            var byTenant = ParameterizedTypeName.get(MAP, ClassName.get(Object.class), listOfBindings);
            var outerEntry = ParameterizedTypeName.get(
                ClassName.get(java.util.Map.Entry.class),
                ClassName.get(Integer.class), byTenant);
            var innerEntry = ParameterizedTypeName.get(
                ClassName.get(java.util.Map.Entry.class),
                ClassName.get(Object.class), listOfBindings);
            b.beginControlFlow("for ($T altEntry : groups.entrySet())", outerEntry);
            b.addStatement("int altIdx = altEntry.getKey()");
            b.beginControlFlow("for ($T tenantEntry : altEntry.getValue().entrySet())", innerEntry);
            b.addStatement("$T bindings = tenantEntry.getValue()", listOfBindings);
            b.addStatement("Object[] first = bindings.get(0)");
            b.addStatement("$T groupEnv = ($T) first[2]", ENV, ENV);
            // One tenant-homogeneous SELECT per group. The group key was canonicalised while
            // grouping, so a rep naming no tenant never reached a group.
            b.addStatement("$T tenantKey = ($T) tenantEntry.getKey()", routing.tenantKey(), routing.tenantKey());
            // A tenant the source refuses, now or earlier in the request: skip the group, so its
            // positions stay null, exactly how node/nodes/_entities answer an id that does not
            // exist. The other groups resolve normally. The carrier remembers the refusal, so a
            // refused tenant is never asked again; a refused id reads like a nonexistent one, so the
            // lookups cannot be used to probe tenants.
            b.addStatement("$T dsl = $T.dslForIfPermitted(groupEnv, tenantKey)",
                DSL_CONTEXT, routing.ownedConnections());
            b.beginControlFlow("if (dsl == null)");
            b.addStatement("continue");
            b.endControlFlow();
            emitAltSwitch(b, entity);
            // Each filled slot carries the tenant its group was routed on, so the row's subtree
            // (an Inherited child, a @splitQuery below it) reads that tenant back.
            emitSlotWrap(b, CodeBlock.of("$T.$L($L, $L)", routing.ownedConnections(),
                ConnectionRuntimeClassGenerator.HAND_DOWN_METHOD,
                CodeBlock.of("($T) result[slot]", RECORD), "tenantKey"));
            b.endControlFlow();
            b.endControlFlow();
            return;
        }
        var outerEntry = ParameterizedTypeName.get(
            ClassName.get(java.util.Map.Entry.class),
            ClassName.get(Integer.class), listOfBindings);
        b.beginControlFlow("for ($T altEntry : groups.entrySet())", outerEntry);
        b.addStatement("int altIdx = altEntry.getKey()");
        b.addStatement("$T bindings = altEntry.getValue()", listOfBindings);
        b.addStatement("Object[] first = bindings.get(0)");
        b.addStatement("$T groupEnv = ($T) first[2]", ENV, ENV);
        // Global entity table: every group is a global read, served on the key whose tenant part is
        // empty.
        b.addStatement("$T dsl = $T.dslDefault(groupEnv)",
            DSL_CONTEXT, routing.ownedConnections());
        emitAltSwitch(b, entity);
        // One slot shape per build: every slot is an envelope. A global entity hands no tenant
        // down; the classifier seeds it no-context, so nothing below reads one.
        emitSlotWrap(b, CodeBlock.of("$T.<$T>newResult().data(($T) result[slot]).build()",
            DATA_FETCHER_RESULT, RECORD, RECORD));
        b.endControlFlow();
    }

    /**
     * Replaces each slot the group's SELECT filled with {@code wrapped}, an expression over
     * {@code result[slot]}. A slot the SELECT left {@code null} (no such row) stays {@code null}.
     */
    private static void emitSlotWrap(CodeBlock.Builder b, CodeBlock wrapped) {
        b.beginControlFlow("for (Object[] binding : bindings)");
        b.addStatement("int slot = (Integer) binding[0]");
        b.beginControlFlow("if (result[slot] != null)");
        b.addStatement("result[slot] = $L", wrapped);
        b.endControlFlow();
        b.endControlFlow();
    }

    private static void emitAltSwitch(CodeBlock.Builder b, EntityKeyQuery.Entity entity) {
        // Switch over altIdx; one arm per resolvable alternative. The default arm is an empty
        // block (no trailing semicolon) since arrow-case + statement-vs-block is finicky in
        // JavaPoet's addStatement.
        b.beginControlFlow("switch (altIdx)");
        for (int i = 0; i < entity.alternatives().size(); i++) {
            var alt = entity.alternatives().get(i);
            if (!alt.resolvable()) continue;
            b.addStatement("case $L -> select$L$L(bindings, groupEnv, dsl, result)",
                i, entity.typeName(), "Alt" + i);
        }
        b.add("default -> {\n}\n");
        b.endControlFlow();
    }

    private record Prioritized(EntityKeyQuery.Alternative alt, int declarationIndex) {}

    private static List<Prioritized> priorityOrder(List<EntityKeyQuery.Alternative> alternatives) {
        var indexed = new java.util.ArrayList<Prioritized>(alternatives.size());
        for (int i = 0; i < alternatives.size(); i++) {
            indexed.add(new Prioritized(alternatives.get(i), i));
        }
        // A voucher first, so a representation carrying one is verified or rejected and never resolved
        // past it by plain key fields; then most required fields first; ties broken by declaration order.
        indexed.sort(Comparator
            .comparingInt((Prioritized p) -> p.alt() instanceof EntityKeyQuery.Alternative.Voucher ? 0 : 1)
            .thenComparingInt((Prioritized p) -> -EntityKeys.requiredFields(p.alt()).size())
            .thenComparingInt(Prioritized::declarationIndex));
        return indexed;
    }
}

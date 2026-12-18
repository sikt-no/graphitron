package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import no.sikt.graphitron.emit.ConnectionKeyShape;
import no.sikt.graphitron.render.ConnectionKeyHandDown;
import no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.rewrite.model.TenantBinding;
import no.sikt.graphitron.rewrite.model.TenantScopes;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits the per-field {@code DSLContext dsl = ...} declaration at every fetcher site, forked on
 * the field's {@link TenantBinding} arm. Single-tenant builds (no configured tenant scopes, or a
 * schema-free emission context) keep the exact {@code graphitronContext(env).getDslContext(env)}
 * form; multi-tenant builds route each acquisition through the generated
 * {@code OwnedConnections} carrier:
 *
 * <ul>
 *   <li>{@link TenantBinding.ArgumentBound}: reads every bound slot's runtime value with the
 *       exact build-time-computed read (top-level argument or nested path; never a name search),
 *       folds them through the generated {@code divinedTenant} guard (collections flatten, all
 *       values must agree, absent is a request-level error), and acquires via {@code dslFor(key)}.
 *       The divined key is additionally handed down the subtree as graphql-java
 *       {@code localContext} (see {@link Resolution#handsDownTenant()}), which is what the
 *       {@link TenantBinding.Inherited} arm reads.</li>
 *   <li>{@link TenantBinding.Inherited}: the binding ancestor divined the tenant and handed it
 *       down as {@code localContext}; the field re-acquires the same tenant's connection through
 *       {@code dslFor}. Within a tenant-homogeneous execution context this is a value hand-down,
 *       not a per-row re-read.</li>
 *   <li>{@link TenantBinding.ParentRowBound}: the parent row names the tenant at the first
 *       hop's slot. The fetcher declares the divined key from the key extraction's local for
 *       that column ({@link #parentRowHandDown}), partitions its loader on it and hands it down;
 *       the rows method re-reads the same column off its batch's environment
 *       ({@link #resolve}), which the partitioned loader makes agree across the batch.</li>
 *   <li>{@link TenantBinding.Untenanted.GlobalRead}: graphitron's own read of global reference
 *       data; acquires via {@code dslDefault()}, the key whose tenant part is empty, whose pool the
 *       source picks, and deliberately never consults {@code localContext} (a global table under a
 *       bound ancestor reads the empty key, not the ancestor's tenant).</li>
 *   <li>{@link TenantBinding.Untenanted.DefaultSource}: a global statement that writes or calls a
 *       service; acquires the same empty key via {@code dslDefault()}.</li>
 * </ul>
 *
 * <p>An {@link TenantBinding.ArgumentBound} field's {@link TenantBinding.WhenNoTenant} arm says what
 * a request whose slots name no tenant gets, and each site says through {@link EmptyAnswerSite}
 * whether it can return that answer early, has had it returned by a dominating caller, or has no
 * rendering for it.
 *
 * <p>The per-row {@link TenantBinding.EntityRepBound} partitions at its dispatch surface
 * ({@code EntityFetcherDispatchClassGenerator}), not here; a per-row-bound coordinate reaching one
 * of these sites falls back to the inherited-value read, which fails loudly rather than routing
 * to a default connection. {@code Query.node} has no binding and reaches none of these sites.
 */
final class TenantDslEmitter {

    /** The local holding the divined tenant key when {@link Resolution#handsDownTenant()}. */
    static final String TENANT_KEY_LOCAL = "_divinedTenant";

    private static final ClassName DSL_CONTEXT = ClassName.get("org.jooq", "DSLContext");
    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");

    private TenantDslEmitter() {}

    /**
     * One site's resolved declaration. {@code declaration} is the full statement block the site
     * pastes where its {@code DSLContext dsl = ...} line goes. {@code handDown} is the divined key's
     * connection key exactly when the declaration bound the {@value #TENANT_KEY_LOCAL} local, and
     * {@link ConnectionKeyHandDown#none()} otherwise: the site's success return carries it, so
     * descendant fields' {@link TenantBinding.Inherited} reads see the divined key.
     */
    record Resolution(CodeBlock declaration, ConnectionKeyHandDown handDown) {

        /** No hand-down: the site divined no key. */
        Resolution(CodeBlock declaration) {
            this(declaration, ConnectionKeyHandDown.none());
        }

        /** Whether the declaration bound the {@value #TENANT_KEY_LOCAL} local, which the hand-down carries. */
        boolean handsDownTenant() {
            return handDown != ConnectionKeyHandDown.none();
        }
    }

    /** The generated {@code ConnectionKey} beside the carrier {@code ownedConnections}. */
    private static ClassName connectionKeyOf(ClassName ownedConnections) {
        return ClassName.get(ownedConnections.packageName(), ConnectionKeyShape.CLASS_NAME);
    }

    /** The hand-down of the divined key held in {@value #TENANT_KEY_LOCAL}, for a carrier in {@code ownedConnections}' package. */
    private static ConnectionKeyHandDown divinedHandDown(ClassName ownedConnections) {
        return ConnectionKeyHandDown.divined(TENANT_KEY_LOCAL,
            ClassName.get(ownedConnections.packageName(), ConnectionKeyShape.CLASS_NAME));
    }

    /**
     * What one routing site does with a request whose slots name no tenant, for an
     * {@link TenantBinding.WhenNoTenant.AnswerEmpty} field. {@link TenantBinding.WhenNoTenant.Unreachable}
     * and {@link TenantBinding.WhenNoTenant.Refuse} render the same at every site, since neither
     * returns early.
     */
    sealed interface EmptyAnswerSite {

        /**
         * The site can return early: {@code early} renders the statements that return the empty
         * value from the site's method (wrapped as a success where the field has an error
         * channel). {@code AnswerEmpty} renders the absent-tolerant fold and this return when the
         * fold names no tenant, ahead of any acquisition and hand-down.
         */
        record Renders(java.util.function.Function<TenantBinding.EmptyValue, CodeBlock> early)
            implements EmptyAnswerSite {}

        /**
         * A caller that dominates this site has already answered the empty request (a DML
         * builder's hoisted empty-input guard, or the fetcher whose reentry companion this is),
         * so on every path reaching the site the fold names a tenant. {@code AnswerEmpty} renders
         * the {@code Unreachable} declaration, whose absent-fold throw then means only a broken
         * gate.
         */
        record Gated() implements EmptyAnswerSite {
            static final Gated INSTANCE = new Gated();
        }

        /**
         * The site has no rendering. {@code AnswerEmpty} reaching it is a generator bug, thrown
         * at generation, so a fetcher that should render the arm cannot fall through to the
         * runtime absent-tenant throw.
         */
        record NoEmptyAnswer() implements EmptyAnswerSite {
            static final NoEmptyAnswer INSTANCE = new NoEmptyAnswer();
        }
    }

    /**
     * Resolves the {@code DSLContext} declaration for {@code field}, emitted as the fetcher
     * method whose {@code env} parameter is the field's own {@code DataFetchingEnvironment}.
     * Falls back to the single-tenant form whenever the emission context carries no classified
     * schema or no tenant scopes are configured; the fallback reads {@code getDslContext(env)},
     * which under owned multi-tenant acquisition is the empty key, never a routed tenant. Under
     * configured scopes a coordinate with no
     * binding is a generator bug ({@link #requireBinding}), never a fallback.
     */
    static Resolution resolve(TypeFetcherEmissionContext ctx, OutputField field, String outputPackage) {
        return resolve(ctx, field.name(), outputPackage, EmptyAnswerSite.NoEmptyAnswer.INSTANCE);
    }

    /**
     * {@link #resolve(TypeFetcherEmissionContext, OutputField, String)} at a site that states what
     * it does with an empty request ({@link EmptyAnswerSite}).
     */
    static Resolution resolve(TypeFetcherEmissionContext ctx, OutputField field, String outputPackage,
                              EmptyAnswerSite site) {
        return resolve(ctx, field.name(), outputPackage, site);
    }

    private static Resolution resolve(TypeFetcherEmissionContext ctx, String fieldName, String outputPackage,
                                      EmptyAnswerSite site) {
        if (!routes(ctx)) {
            return readsHandedDownKey(ctx) ? handedDownRead(ownedConnectionsClass(outputPackage)) : singleTenant(ctx);
        }
        TenantBinding binding = requireBinding(ctx, fieldName);
        var ownedConnections = ownedConnectionsClass(outputPackage);
        return switch (binding) {
            case TenantBinding.Untenanted.GlobalRead ignored -> new Resolution(
                CodeBlock.builder()
                    .addStatement("$T dsl = $T.dslDefault(env)", DSL_CONTEXT, ownedConnections)
                    .build());
            case TenantBinding.Untenanted.DefaultSource ignored -> new Resolution(
                CodeBlock.builder()
                    .addStatement("$T dsl = $T.dslDefault(env)", DSL_CONTEXT, ownedConnections)
                    .build());
            case TenantBinding.ArgumentBound bound -> argumentBound(ctx, fieldName, bound, ownedConnections, site);
            case TenantBinding.FanOut ignored -> throw new IllegalStateException(
                "Field '" + ctx.parentTypeName() + "." + fieldName + "' classified as tenant "
                    + "FanOut reached the generic DSL-declaration site; the fanned-fetcher emission "
                    + "owns this coordinate and acquires per tenant through scatter.");
            case TenantBinding.Inherited ignored -> inheritedRead(ownedConnections);
            case TenantBinding.EntityRepBound ignored -> inheritedRead(ownedConnections);
            case TenantBinding.ParentRowBound parentRow -> parentRowRead(parentRow, ownedConnections);
        };
    }

    /**
     * The single-tenant declaration on its own, for emission paths whose field carrier is not
     * statically an {@link OutputField} (they cannot classify, so they keep the
     * {@code getDslContext(env)} read, which under owned multi-tenant acquisition is the fixed
     * default source).
     */
    static CodeBlock singleTenantDeclaration(TypeFetcherEmissionContext ctx) {
        return singleTenant(ctx).declaration();
    }

    /**
     * The site for a DML builder below its hoisted empty-input guard on {@code inputArgName}: the
     * guard has returned the empty answer whenever {@code in} is empty, and an
     * {@link TenantBinding.WhenNoTenant.AnswerEmpty} binding's slots cross exactly that argument's
     * list, so the fold names a tenant on every path past it ({@link EmptyAnswerSite.Gated}). An
     * {@code AnswerEmpty} arm reading through any other argument would leave the guard short of
     * the empty request, and is a generator bug.
     */
    static EmptyAnswerSite gatedOnEmptyInput(TypeFetcherEmissionContext ctx, OutputField field,
                                             String inputArgName) {
        if (routes(ctx)
                && requireBinding(ctx, field.name()) instanceof TenantBinding.ArgumentBound bound
                && bound.whenNoTenant() instanceof TenantBinding.WhenNoTenant.AnswerEmpty) {
            var arguments = bound.bindings().stream()
                .map(TenantBinding.BoundSlot::presence)
                .filter(p -> p instanceof TenantBinding.SlotPresence.PerElement)
                .map(p -> ((TenantBinding.SlotPresence.PerElement) p).argument())
                .distinct()
                .toList();
            if (!arguments.equals(List.of(inputArgName))) {
                throw new IllegalStateException(
                    "Graphitron generator bug (tenant routing): DML field '" + ctx.parentTypeName() + "."
                        + field.name() + "' answers an empty request from its input '" + inputArgName
                        + "', but its tenant slots read through " + arguments + ".");
            }
        }
        return EmptyAnswerSite.Gated.INSTANCE;
    }

    /**
     * {@link #resolve} for sites that carry only the field's name: the binding is read by
     * coordinate ({@code ctx.parentTypeName()} + name), which is the whole input {@link #resolve}
     * needs, so a multi-table polymorphic root whose participant filters bind the tenant column
     * gets the full {@link TenantBinding.ArgumentBound} emission (slot reads, agreement fold,
     * hand-down) without threading the carrier through every builder signature, and one lookup
     * serves flat and nested coordinates alike.
     */
    static Resolution resolveByName(TypeFetcherEmissionContext ctx, String fieldName, String outputPackage) {
        return resolve(ctx, fieldName, outputPackage, EmptyAnswerSite.NoEmptyAnswer.INSTANCE);
    }

    /**
     * Expression form of {@link #resolve} for sites that splice the {@code DSLContext} source
     * into their own statement and carry only the field's name (the child polymorphic sites).
     * Yields the byte-identical {@code graphitronContext(env).getDslContext(env)} in
     * single-tenant builds. {@link TenantBinding.ArgumentBound} throws: an expression cannot
     * carry the bound-slot reads, so a divining coordinate reaching one of these sites is a
     * generation-time failure rather than an unrouted connection.
     */
    static CodeBlock dslExpression(TypeFetcherEmissionContext ctx, String fieldName, String outputPackage) {
        if (!routes(ctx)) {
            return readsHandedDownKey(ctx)
                ? CodeBlock.of("$T.dslHandedDown(env)", ownedConnectionsClass(outputPackage))
                : CodeBlock.of("$L.getDslContext(env)", ctx.graphitronContextCall());
        }
        TenantBinding binding = requireBinding(ctx, fieldName);
        var ownedConnections = ownedConnectionsClass(outputPackage);
        return switch (binding) {
            case TenantBinding.Untenanted.GlobalRead ignored ->
                CodeBlock.of("$T.dslDefault(env)", ownedConnections);
            case TenantBinding.Untenanted.DefaultSource ignored ->
                CodeBlock.of("$T.dslDefault(env)", ownedConnections);
            case TenantBinding.ArgumentBound ignored -> throw new IllegalStateException(
                "Field '" + ctx.parentTypeName() + "." + fieldName + "' classified as tenant "
                    + "ArgumentBound reached an expression-only DSL site that cannot emit the "
                    + "bound-slot reads; route it through TenantDslEmitter.resolve with the field "
                    + "carrier.");
            // Unreachable by design: the classifier rejects @tenantFanOut on @service
            // fields, so this arm firing is a graphitron bug, not an unrouted connection.
            case TenantBinding.FanOut ignored -> throw new IllegalStateException(
                "Field '" + ctx.parentTypeName() + "." + fieldName + "' classified as tenant "
                    + "FanOut reached an expression-only DSL site (a service-call path); the "
                    + "service fan-out combination is deferred and rejected at validation.");
            case TenantBinding.Inherited ignored -> inheritedReadExpression(ownedConnections);
            case TenantBinding.EntityRepBound ignored -> inheritedReadExpression(ownedConnections);
            case TenantBinding.ParentRowBound ignored -> throw parentRowUnreachable(ctx, fieldName);
        };
    }

    /** The localContext-divined acquisition expression the inherited family splices in. */
    private static CodeBlock inheritedReadExpression(ClassName ownedConnections) {
        return CodeBlock.of("$T.dslFor(env, $T.divinedTenant($T.tenantIn(env.getLocalContext())))",
            ownedConnections, ownedConnections, connectionKeyOf(ownedConnections));
    }

    /**
     * The field's {@link TenantBinding.ParentRowBound} arm in a multi-tenant build, or
     * {@code null}. The batched fetcher forks its framing on this: the arm's loader name reads
     * the tenant the key extraction declares, so the extraction moves ahead of the name.
     */
    static TenantBinding.ParentRowBound parentRowBinding(TypeFetcherEmissionContext ctx, String fieldName) {
        return routes(ctx) && requireBinding(ctx, fieldName) instanceof TenantBinding.ParentRowBound parentRow
            ? parentRow : null;
    }

    /**
     * The fetch-site resolution of a {@link TenantBinding.ParentRowBound} field: declares
     * {@value #TENANT_KEY_LOCAL} from {@code keyLocal}, the local the key extraction read the
     * slot's source column into, so the parent row is read once. Hands the key down, which is
     * what the field's {@link TenantBinding.Inherited} children read.
     */
    static Resolution parentRowHandDown(TypeFetcherEmissionContext ctx, String keyLocal,
                                        String outputPackage) {
        var scopes = (TenantScopes.Configured) ctx.graphitronSchema().tenantScopes();
        var keyType = scopes.tenantType().isPrimitive() ? scopes.tenantType().box() : scopes.tenantType();
        return new Resolution(
            CodeBlock.builder()
                .addStatement("$T $L = $T.divinedTenant($L)", keyType, TENANT_KEY_LOCAL,
                    ownedConnectionsClass(outputPackage), keyLocal)
                .build(),
            divinedHandDown(ownedConnectionsClass(outputPackage)));
    }

    /**
     * Only a batched {@code @table} child carries {@link TenantBinding.ParentRowBound}, and its
     * fetcher and rows method go through {@link #parentRowHandDown} and {@link #resolve}; any
     * other site reaching the arm is a generator bug.
     */
    private static IllegalStateException parentRowUnreachable(TypeFetcherEmissionContext ctx, String fieldName) {
        return new IllegalStateException(
            "Field '" + ctx.parentTypeName() + "." + fieldName + "' classified as tenant "
                + "ParentRowBound reached a DSL site other than the batched table fetcher and its "
                + "rows method; only a batched @table child carries the arm.");
    }

    /**
     * The DataLoader-name declaration for a batched field's registration site. The name is the
     * response path plus the declaring object type, so the same field name on two participants of
     * one polymorphic field gets one loader per participant (each participant's rows method joins
     * its own table). The parent type is a constant at the emission site; a context without one
     * is a generator bug and fails loudly. Single-tenant builds and schema-free contexts emit the
     * inline path join. Multi-tenant builds route
     * the recipe through the generated carrier's single naming seam: {@link TenantBinding.Inherited} fields read the
     * tenant-partitioned name (the handed-down tenant joins the path as an opaque segment, so
     * every loader batch is tenant-homogeneous and its captured environment routes the right
     * source), {@link TenantBinding.ParentRowBound} fields the same name over the tenant their
     * parent row names, every other arm the bare path name.
     */
    static CodeBlock loaderNameDeclaration(TypeFetcherEmissionContext ctx, String fieldName,
                                           String localName, String outputPackage) {
        String parentType = java.util.Objects.requireNonNull(ctx.parentTypeName(),
            () -> "DataLoader name for field '" + fieldName + "' needs the declaring parent type");
        TenantBinding binding = routes(ctx) ? requireBinding(ctx, fieldName) : null;
        if (binding == null && readsHandedDownKey(ctx)) {
            // One loader per key the parents were read on, so each batch is one key's.
            return CodeBlock.builder()
                .addStatement("$T $L = $T.handedDownLoaderName(env, $S)",
                    String.class, localName, ownedConnectionsClass(outputPackage), parentType)
                .build();
        }
        if (binding == null) {
            return CodeBlock.builder()
                .addStatement("$T $L = $T.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S",
                    String.class, localName, String.class, "/", "@" + parentType)
                .build();
        }
        var ownedConnections = ownedConnectionsClass(outputPackage);
        var tenantPartitioned = CodeBlock.builder()
            .addStatement("$T $L = $T.tenantLoaderName(env, $S)", String.class, localName, ownedConnections, parentType)
            .build();
        var barePath = CodeBlock.builder()
            .addStatement("$T $L = $T.loaderName(env, $S)", String.class, localName, ownedConnections, parentType)
            .build();
        return switch (binding) {
            case TenantBinding.Inherited ignored -> tenantPartitioned;
            // The tenant is the parent row's value, declared by the key extraction ahead of the
            // name (the fetcher's key-first framing), so each loader batch is one tenant's.
            case TenantBinding.ParentRowBound ignored -> CodeBlock.builder()
                .addStatement("$T $L = $T.tenantLoaderName(env, $S, $L)",
                    String.class, localName, ownedConnections, parentType, TENANT_KEY_LOCAL)
                .build();
            // A fanned field's own loader batches its (untenanted) parents; the fan-out happens
            // inside the batch load, and children partition per tenant through the per-element
            // localContext stamping, not through this field's own loader name.
            case TenantBinding.FanOut ignored -> barePath;
            case TenantBinding.ArgumentBound ignored -> barePath;
            case TenantBinding.EntityRepBound ignored -> barePath;
            case TenantBinding.Untenanted ignored -> barePath;
        };
    }

    /**
     * Whether this emission context is a multi-tenant build (configured tenant scopes on a
     * classified schema). Sites whose emitted shape forks on tenancy beyond the DSL declaration
     * read this predicate; a connection's count closure, which captures the producer's context, reads
     * it beside {@link #readsHandedDownKey}, since a page below a vouched entity runs on its lease.
     */
    static boolean isMultiTenant(TypeFetcherEmissionContext ctx) {
        var schema = ctx.graphitronSchema();
        return schema != null && schema.tenantScopes() instanceof TenantScopes.Configured;
    }

    /**
     * Whether this site routes: a classified schema with configured tenant scopes, emitting a
     * type's fields. Otherwise every entry point returns the single-tenant form, which keeps
     * single-tenant output byte-identical and serves unit-tier callers that build the model only.
     */
    private static boolean routes(TypeFetcherEmissionContext ctx) {
        return isMultiTenant(ctx) && ctx.parentTypeName() != null;
    }

    /**
     * Whether a site that does not route reads the connection key its parent was read on rather than
     * the request's own: in a build whose key has parts and no tenant column, that is, one that accepts
     * vouchers, a field below a vouched entity runs on the lease the entity was read on, and a root,
     * handed no key, on the key with no parts, which is the request's own connection. The walk's one
     * exception to reading the request's own connection where it does not route (Alf, 2026-11-17: the
     * walk's untenanted arm reads the ConnectionKey); it goes with the walk's read path, the store's
     * emitters each owning their query's acquisition.
     */
    static boolean readsHandedDownKey(TypeFetcherEmissionContext ctx) {
        return !isMultiTenant(ctx) && ctx.connectionKeyShape().hasParts();
    }

    /**
     * The coordinate's binding at a routing site. Every coordinate the fold assigns gets an arm or
     * a rejection, the build fails on validator errors before any emission, and the fold visits
     * every classified instance that gets emitted, nested ones included; so a coordinate with no
     * binding here means the fold missed it. That is a generator bug, and failing on it is what
     * keeps a missed coordinate from silently reading the fixed default source. The fix is to
     * widen the fold to the site, never to restore a fallback here.
     */
    private static TenantBinding requireBinding(TypeFetcherEmissionContext ctx, String fieldName) {
        TenantBinding binding = ctx.graphitronSchema().tenantBindingOf(ctx.parentTypeName(), fieldName);
        if (binding == null) {
            throw new IllegalStateException(
                "Graphitron generator bug (tenant routing): field '" + ctx.parentTypeName() + "."
                    + fieldName + "' reached a tenant-routed DSL site in a multi-tenant build, but"
                    + " the tenant-binding fold assigned it no binding; the fold has missed this"
                    + " coordinate.");
        }
        return binding;
    }

    /** The generated carrier's {@code ClassName}: {@code <outputPackage>.schema.OwnedConnections}. */
    static ClassName ownedConnectionsClass(String outputPackage) {
        return ClassName.get(outputPackage + ".schema",
            ConnectionRuntimeClassGenerator.OWNED_CONNECTIONS_CLASS_NAME);
    }

    /** The byte-identical pre-tenant form: {@code DSLContext dsl = graphitronContext(env).getDslContext(env);}. */
    private static Resolution singleTenant(TypeFetcherEmissionContext ctx) {
        return new Resolution(
            CodeBlock.builder()
                .addStatement("$T dsl = $L.getDslContext(env)", DSL_CONTEXT, ctx.graphitronContextCall())
                .build());
    }

    /** The read of {@link #readsHandedDownKey}: the key the parent was read on, the request's own at a root. */
    private static Resolution handedDownRead(ClassName ownedConnections) {
        return new Resolution(
            CodeBlock.builder()
                .addStatement("$T dsl = $T.dslHandedDown(env)", DSL_CONTEXT, ownedConnections)
                .build());
    }

    /**
     * Whether the store routes {@code fieldName} of the context's type by the voucher its parent entity
     * was handed ({@link ConnectionKeyShape#vouchedRoute}): its fetcher admits the voucher and its rows
     * method reads on the vouched key ({@link #vouchedRead}) rather than the key its parent was read on.
     */
    static boolean routesByVoucher(TypeFetcherEmissionContext ctx, String fieldName) {
        return ctx.parentTypeName() != null
            && ctx.connectionKeyShape().vouchedRoute(ctx.parentTypeName() + "." + fieldName);
    }

    /**
     * The rows-method read of a field the voucher routes: the vouched-for set the batch's loader is named
     * for, which every parent of the batch admitted into from its fetcher, closed into its vouched key and
     * acquired on. The batch is handed its first key's environment, whose admission names the set.
     */
    static CodeBlock vouchedRead(String outputPackage) {
        var ownedConnections = ownedConnectionsClass(outputPackage);
        return CodeBlock.builder()
            .addStatement("$T dsl = $T.dslFor(env, $T.of(env).closeVouchedAdmittedBy(env))",
                DSL_CONTEXT, ownedConnections, ownedConnections)
            .build();
    }

    /**
     * The voucher step a fetcher of a field the voucher routes runs per parent, ahead of its key
     * extraction: the voucher the entity dispatch carried onto the slot of {@code parentTypeName}'s row,
     * none answering {@code null} without a loader or a connection, otherwise admitted through the
     * dispatch's shared admission, which throws on a failed check or a value past the cap and answers
     * the set the value joined, held in {@value #VOUCHED_SET_LOCAL}: the loader is named for it
     * ({@link #vouchedLoaderNameDeclaration}) and its key handed down ({@link #vouchedKeyHandDown}).
     */
    static CodeBlock voucherAdmission(String parentTypeName, String outputPackage) {
        var ownedConnections = ownedConnectionsClass(outputPackage);
        var dispatch = ClassName.get(outputPackage + ".util",
            no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.CLASS_NAME);
        return CodeBlock.builder()
            .addStatement("Object voucher = $T.voucherHandedDown(env)", ownedConnections)
            .beginControlFlow("if (voucher == null)")
            .addStatement("return $T.completedFuture(null)", ClassName.get("java.util.concurrent", "CompletableFuture"))
            .endControlFlow()
            .addStatement("$T $L = $T.$L(env, voucher)",
                com.palantir.javapoet.ParameterizedTypeName.get(ownedConnections.nestedClass(
                    no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator.VOUCHED_SET_CLASS_NAME),
                    no.sikt.graphitron.emit.ConnectionKeyShape.rowClassName(outputPackage, parentTypeName)),
                VOUCHED_SET_LOCAL, dispatch,
                no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator
                    .admitVoucherMethodName(parentTypeName))
            .build();
    }

    /**
     * The loader name of a field the voucher routes: one loader per vouched-for set, so a batch never
     * mixes parents of two sets, which read on two keys.
     */
    static CodeBlock vouchedLoaderNameDeclaration(String parentTypeName, String localName, String outputPackage) {
        return CodeBlock.builder()
            .addStatement("$T $L = $T.vouchedLoaderName(env, $S, $L)", String.class, localName,
                ownedConnectionsClass(outputPackage), parentTypeName, VOUCHED_SET_LOCAL)
            .build();
    }

    /** The local a routed field's fetcher holds the vouched-for set its parent's value joined in. */
    static final String VOUCHED_SET_LOCAL = "vouchedSet";

    /**
     * The hand-down of a field the voucher routes: the vouched key its batch read on, the key of the set
     * {@link #voucherAdmission} took.
     */
    static ConnectionKeyHandDown vouchedKeyHandDown(String outputPackage) {
        return ConnectionKeyHandDown.ofVouchedSet(VOUCHED_SET_LOCAL);
    }

    private static Resolution inheritedRead(ClassName ownedConnections) {
        return new Resolution(
            CodeBlock.builder()
                .addStatement("$T dsl = $T.dslFor(env, $T.divinedTenant($T.tenantIn(env.getLocalContext())))",
                    DSL_CONTEXT, ownedConnections, ownedConnections, connectionKeyOf(ownedConnections))
                .build());
    }

    /**
     * The rows-method read for {@link TenantBinding.ParentRowBound}: the slot's source column off
     * the batch's environment, which is the first key's. The fetcher partitions its loader on
     * the same value, so every key in the batch names this tenant.
     */
    private static Resolution parentRowRead(TenantBinding.ParentRowBound parentRow,
                                            ClassName ownedConnections) {
        var parent = parentRow.parentTable();
        return new Resolution(
            CodeBlock.builder()
                .addStatement("$T dsl = $T.dslFor(env, $T.divinedTenant((($T) env.getSource()).get($T.$L.$L)))",
                    DSL_CONTEXT, ownedConnections, ownedConnections, RECORD,
                    no.sikt.graphitron.render.CatalogRefs.constantsClass(parent),
                    parent.javaFieldName(), parentRow.slot().sourceSide().javaName())
                .build());
    }

    private static Resolution argumentBound(TypeFetcherEmissionContext ctx, String fieldName,
                                            TenantBinding.ArgumentBound bound, ClassName ownedConnections,
                                            EmptyAnswerSite site) {
        return new Resolution(
            CodeBlock.builder()
                .add(divinedKeyDeclaration(ctx, fieldName, bound, ownedConnections, site))
                .addStatement("$T dsl = $T.dslFor(env, $L)", DSL_CONTEXT, ownedConnections, TENANT_KEY_LOCAL)
                .build(),
            divinedHandDown(ownedConnections));
    }

    /**
     * The fanned launcher's trailing narrowing arguments, {@code , <read>, <read>}: one read per
     * optional slot of the coordinate's {@link TenantBinding.FanOut}, rendered exactly as an
     * {@link TenantBinding.ArgumentBound} acquisition renders its slots, so a decoded node id
     * narrows through the same helper it would route through. Empty for a plain fan-out and for
     * every single-tenant row, so the launcher's scatter call reads unchanged there. The row's
     * {@link no.sikt.graphitron.command.TenantStrategy.Fanned#narrowing} names the same slots;
     * a row and binding that disagree are a generator bug.
     */
    static CodeBlock fanOutNarrowing(TypeFetcherEmissionContext ctx,
                                     no.sikt.graphitron.command.LauncherCommand row, String outputPackage) {
        if (!(row.tenancy() instanceof no.sikt.graphitron.command.TenantStrategy.Fanned fanned)) {
            return CodeBlock.of("");
        }
        String fieldName = row.coordinate().getFieldName();
        if (!(requireBinding(ctx, fieldName) instanceof TenantBinding.FanOut fanOut)
                || !fanOut.narrowing().stream().map(TenantBinding.BoundSlot::slotName).toList()
                    .equals(fanned.narrowing())) {
            throw new IllegalStateException("Graphitron generator bug (tenant fan-out): the launcher"
                + " row for '" + ctx.parentTypeName() + "." + fieldName + "' narrows on "
                + fanned.narrowing() + ", but the field's binding is "
                + requireBinding(ctx, fieldName));
        }
        var arguments = CodeBlock.builder();
        for (CodeBlock read : slotReads(ctx, fanOut.narrowing(), ownedConnectionsClass(outputPackage))) {
            arguments.add(", $L", read);
        }
        return arguments.build();
    }

    /**
     * The {@value #TENANT_KEY_LOCAL} declaration over the slot reads, declared with the
     * catalog-read tenant key type (generated sources never use {@code var}), forked on the
     * binding's {@link TenantBinding.WhenNoTenant} arm and the site:
     *
     * <ul>
     *   <li>{@code Unreachable}, or {@code AnswerEmpty} at a {@link EmptyAnswerSite.Gated} site:
     *       {@code divinedTenant}, whose absent fold throws.</li>
     *   <li>{@code Refuse}: {@code namedTenant}, then the generated client error naming the field
     *       and the empty arguments when it names none.</li>
     *   <li>{@code AnswerEmpty} at a {@link EmptyAnswerSite.Renders} site: {@code namedTenant},
     *       then the site's early return of the empty value when it names none.</li>
     * </ul>
     */
    private static CodeBlock divinedKeyDeclaration(TypeFetcherEmissionContext ctx, String fieldName,
                                                   TenantBinding.ArgumentBound bound, ClassName ownedConnections,
                                                   EmptyAnswerSite site) {
        var scopes = (TenantScopes.Configured) ctx.graphitronSchema().tenantScopes();
        var keyType = scopes.tenantType().isPrimitive() ? scopes.tenantType().box() : scopes.tenantType();
        var reads = slotReads(ctx, bound.bindings(), ownedConnections);
        return switch (bound.whenNoTenant()) {
            case TenantBinding.WhenNoTenant.Unreachable ignored ->
                fold(keyType, "divinedTenant", reads, ownedConnections);
            case TenantBinding.WhenNoTenant.Refuse refuse -> CodeBlock.builder()
                .add(fold(keyType, "namedTenant", reads, ownedConnections))
                .beginControlFlow("if ($L == null)", TENANT_KEY_LOCAL)
                .addStatement("throw new $T($S)", clientExceptionClass(ownedConnections),
                    noTenantMessage(
                        ctx.parentTypeName() + "." + fieldName, refuse.arguments()))
                .endControlFlow()
                .build();
            case TenantBinding.WhenNoTenant.AnswerEmpty empty -> switch (site) {
                case EmptyAnswerSite.Renders renders -> CodeBlock.builder()
                    .add(fold(keyType, "namedTenant", reads, ownedConnections))
                    .beginControlFlow("if ($L == null)", TENANT_KEY_LOCAL)
                    .add(renders.early().apply(empty.value()))
                    .endControlFlow()
                    .build();
                case EmptyAnswerSite.Gated ignored ->
                    fold(keyType, "divinedTenant", reads, ownedConnections);
                case EmptyAnswerSite.NoEmptyAnswer ignored -> throw new IllegalStateException(
                    "Graphitron generator bug (tenant routing): field '" + ctx.parentTypeName() + "."
                        + fieldName + "' answers an empty request with " + empty.value()
                        + ", but it reached a DSL site that has no rendering for that answer;"
                        + " the site must render it (EmptyAnswerSite.Renders) or sit behind a"
                        + " caller that does (EmptyAnswerSite.Gated).");
            };
        };
    }

    /**
     * The default rendering of an empty answer as an expression: {@code List.of()},
     * {@code Set.of()}, or an empty {@code Result} over the table's own record type
     * ({@code DSL.using(SQLDialect.DEFAULT).newResult(Tables.FILM)}). A site whose empty
     * {@code Result} has another record type renders that arm itself.
     */
    static CodeBlock emptyValue(TenantBinding.EmptyValue value) {
        return switch (value) {
            case TenantBinding.EmptyValue.EmptyList ignored -> CodeBlock.of("$T.of()", ClassName.get(List.class));
            case TenantBinding.EmptyValue.EmptySet ignored -> CodeBlock.of("$T.of()", ClassName.get(java.util.Set.class));
            case TenantBinding.EmptyValue.EmptyResult result -> CodeBlock.of("$L.newResult($T.$L)",
                detachedDsl(), no.sikt.graphitron.render.CatalogRefs.constantsClass(result.table()),
                result.table().javaFieldName());
        };
    }

    /** {@code DSL.using(SQLDialect.DEFAULT)}: a connection-less context to build an empty result on. */
    static CodeBlock detachedDsl() {
        return CodeBlock.of("$T.using($T.DEFAULT)", ClassName.get("org.jooq.impl", "DSL"),
            ClassName.get("org.jooq", "SQLDialect"));
    }

    /** {@code <K> _divinedTenant = OwnedConnections.<method>(<slot reads>);} */
    private static CodeBlock fold(com.palantir.javapoet.TypeName keyType, String method,
                                  List<CodeBlock> reads, ClassName ownedConnections) {
        var divined = CodeBlock.builder()
            .add("$T $L = $T.$L(", keyType, TENANT_KEY_LOCAL, ownedConnections, method);
        for (int i = 0; i < reads.size(); i++) {
            if (i > 0) {
                divined.add(", ");
            }
            divined.add(reads.get(i));
        }
        return divined.add(");\n").build();
    }

    /** The generated client-error type, beside {@code OwnedConnections} in the schema package. */
    private static ClassName clientExceptionClass(ClassName ownedConnections) {
        return ClassName.get(ownedConnections.packageName(),
            no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.CLASS_NAME);
    }

    /**
     * The client-facing refusal for a request whose lists name no tenant:
     * {@code Mutation.rateFilms names no tenant: its tenant is read from the elements of 'in',
     * which is empty.}
     */
    static String noTenantMessage(String coordinate, List<String> arguments) {
        var quoted = arguments.stream().map(a -> "'" + a + "'").toList();
        String names = quoted.size() == 1
            ? quoted.get(0)
            : String.join(", ", quoted.subList(0, quoted.size() - 1)) + " and " + quoted.getLast();
        return coordinate + " names no tenant: its tenant is read from the elements of " + names
            + (quoted.size() == 1 ? ", which is empty." : ", which are empty.");
    }

    /**
     * The runtime read for every bound slot: a render over the {@link TenantBinding.SlotRead}
     * arm the classifier resolved when it minted the slot. The classifier's single traversal
     * decides <em>which</em> slots route and <em>how</em> each value is read; nothing here
     * re-walks the operation carriers, so classification and emission cannot disagree.
     */
    private static List<CodeBlock> slotReads(TypeFetcherEmissionContext ctx,
                                             List<TenantBinding.BoundSlot> slots, ClassName ownedConnections) {
        var reads = new ArrayList<CodeBlock>();
        for (TenantBinding.BoundSlot slot : slots) {
            CodeBlock read = switch (slot.read()) {
                case TenantBinding.SlotRead.TopLevelArg ignored ->
                    CodeBlock.of("env.<Object>getArgument($S)", slot.slotName());
                case TenantBinding.SlotRead.NestedInput nested -> {
                    var walk = CodeBlock.builder()
                        .add("$T.tenantSlot(env.getArgument($S)", ownedConnections, nested.outerArgName());
                    for (String key : nested.path()) {
                        walk.add(", $S", key);
                    }
                    yield walk.add(")").build();
                }
                case TenantBinding.SlotRead.ContextArg ignored ->
                    CodeBlock.of("$L.getContextArgument(env, $S)",
                        ctx.graphitronContextCall(), slot.slotName());
            };
            reads.add(projected(ctx, slot, read));
        }
        return reads;
    }

    /**
     * The slot's read put through its transform: the read value itself where it already is the
     * tenant value, and the class's own node-id decode helper where the tenant is a slot of an
     * encoded key. The helper is the one {@code CompositeDecodeHelperRegistry} mints for every
     * other grain that decodes this node type, so a malformed id routed here fails with the same
     * message it would have failed with at the carrier's own decode, one statement later.
     */
    private static CodeBlock projected(TypeFetcherEmissionContext ctx,
                                       TenantBinding.BoundSlot slot, CodeBlock read) {
        return switch (slot.projection()) {
            case TenantBinding.SlotProjection.Raw ignored -> read;
            case TenantBinding.SlotProjection.DecodedKeySlot decoded -> {
                var registry = ctx.nodeIdDecodeHelpers();
                if (registry == null) {
                    throw new IllegalStateException(
                        "Graphitron generator bug (tenant routing): the slot '" + slot.slotName()
                        + "' routes on a decoded node id, but this emission context opened no"
                        + " decode-helper collector, so the helper would be dropped and the call"
                        + " site would name a method the class does not declare");
                }
                yield CodeBlock.of("$L($L)",
                    registry.registerTenantSlot(decoded.decode(), decoded.slot()), read);
            }
        };
    }
}

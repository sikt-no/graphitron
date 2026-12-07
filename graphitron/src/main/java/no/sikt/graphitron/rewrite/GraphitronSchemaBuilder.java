package no.sikt.graphitron.rewrite;

import com.apollographql.federation.graphqljava.FederationDirectives;
import graphql.language.DirectiveDefinition;
import graphql.language.SourceLocation;
import graphql.schema.FieldCoordinates;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLDirective;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLFieldsContainer;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLSchemaElement;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.GraphQLTypeVisitorStub;
import graphql.schema.GraphQLUnionType;
import graphql.util.TraversalControl;
import graphql.util.TraverserContext;
import graphql.schema.idl.TypeDefinitionRegistry;
import graphql.schema.idl.errors.SchemaProblem;

import no.sikt.graphitron.rewrite.model.CarriesObjectForm;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.model.schema.DeclaredDirectives;
import no.sikt.graphitron.model.schema.OneOfDirectiveSdl;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.rewrite.model.DomainReturnType;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.EmitsPerTypeFile;
import no.sikt.graphitron.rewrite.model.EntityResolution;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.model.OutputField;
import no.sikt.graphitron.rewrite.model.GraphitronType.ConnectionType;
import no.sikt.graphitron.rewrite.model.GraphitronType.EdgeType;
import no.sikt.graphitron.rewrite.model.GraphitronType.PageInfoType;
import no.sikt.graphitron.rewrite.model.GraphitronType.UnclassifiedType;
import no.sikt.graphitron.rewrite.model.DmlKind;
import no.sikt.graphitron.rewrite.model.DmlWriteField;
import no.sikt.graphitron.rewrite.model.OperationMember;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.diagnostics.Rejection.InvalidSchema.CaseFoldCollision.Origin;
import no.sikt.graphitron.rewrite.model.SourceKey;
import no.sikt.graphitron.rewrite.model.ReturnTypeRef;
import no.sikt.graphitron.rewrite.schema.federation.EntityResolutionBuilder;
import no.sikt.graphitron.model.schema.federation.FederationSpec;
import no.sikt.graphitron.model.schema.input.FederationLinkApplier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static no.sikt.graphitron.rewrite.BuildContext.*;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.diagnostics.RejectionKind;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.diagnostics.ValidationFailedException;
import no.sikt.graphitron.model.schema.AttributedRegistry;

/**
 * Builds a {@link GraphitronSchema} from a {@link TypeDefinitionRegistry} by classifying every
 * named type into the sealed {@link no.sikt.graphitron.rewrite.model.GraphitronType} hierarchy
 * and every field into the sealed {@link GraphitronField} hierarchy.
 *
 * <p>This is the directive-reading boundary: the only place in the pipeline that reads schema
 * directives. Downstream code works exclusively with the produced model values.
 *
 * <p>The Maven plugin calls {@link #build(TypeDefinitionRegistry, RunContext)} before running
 * {@link GraphitronSchemaValidator#validate(GraphitronSchema)}.
 */
public class GraphitronSchemaBuilder {

    private static final Pattern UNDECLARED_DIRECTIVE_PATTERN =
            Pattern.compile("tried to use an undeclared directive '([^']+)'");

    /**
     * Initialisation-on-demand holder for the federation directive name set. Computing the set
     * calls into {@code federation-graphql-java-support}, which loads the pinned spec URL and
     * parses its directive definitions; if that ever fails (network, classpath, federation-jvm
     * version mismatch) the failure should land only on schemas that actually use federation,
     * not on every {@code GraphitronSchemaBuilder} class load. The holder delays the call until
     * {@link #buildRecipeErrors} needs it; non-federation pipelines never trigger the load.
     *
     * <p>We use {@link FederationDirectives#loadFederationSpecDefinitions(String)} rather than
     * {@code FederationDirectives.allNames} because in v6.0.0 {@code allNames} is the
     * Federation 1 set only and would miss {@code @shareable}, {@code @inaccessible},
     * {@code @override}, {@code @tag}, {@code @composeDirective}, and {@code @interfaceObject}.
     * Don't "fix" this back to {@code allNames}.
     */
    private static final class FederationDirectiveNamesHolder {
        static final Set<String> NAMES = FederationDirectives.loadFederationSpecDefinitions(
                        FederationSpec.URL).stream()
                .filter(d -> d instanceof DirectiveDefinition)
                .map(d -> ((DirectiveDefinition) d).getName())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Pairs the classified {@link GraphitronSchema} with the raw {@link GraphQLSchema} the
     * classifier built internally. Emitters read raw type structure (argument default values,
     * nested list/non-null wrapping, directive applications) off the assembled schema, so the
     * model does not carry it; both surface together. Production callers pass an
     * {@link AttributedRegistry} carrying the {@code federationLink} flag captured from
     * {@link FederationLinkApplier#apply}'s return value; tests that hand-craft a registry use
     * the convenience overload {@link #buildBundle(TypeDefinitionRegistry, RunContext)},
     * which derives the flag via {@link AttributedRegistry#from(TypeDefinitionRegistry)}.
     *
     * <p>{@code usesOneOf} is {@code federationLink}'s sibling schema-level fact, landed once
     * here (from {@link no.sikt.graphitron.model.schema.OneOfDirectiveSdl#usesOneOf}) so
     * downstream steps read the decision instead of re-walking the assembled schema.
     *
     * <p>{@code decodeLedger} is what the walk did about each decoding {@code @nodeId} coordinate
     * it stood on. It surfaces here rather than on the model because its one reader meets it with a
     * store-side operand after classification, at the capture window's fold point; see
     * {@link NodeIdDecodeCoverage}.
     *
     * <p>{@code columnBindings} is which columns each filter slot binds. Its one reader, the
     * tenant fold, runs inside the build; it surfaces here so a test can read the row a carrier
     * produced, since the input-field carriers it is minted from are not retained on the model.
     */
    public record Bundle(GraphitronSchema model, graphql.schema.GraphQLSchema assembled, boolean federationLink,
                         boolean usesOneOf, NodeIdDecodeLedger decodeLedger,
                         ColumnBindingLedger columnBindings) {}

    /**
     * Convenience overload for tests that hand-craft a {@link TypeDefinitionRegistry} without
     * a capture. Wraps via
     * {@link AttributedRegistry#from(TypeDefinitionRegistry)}; production code uses
     * {@link #build(AttributedRegistry, RunContext)} directly.
     */
    public static GraphitronSchema build(TypeDefinitionRegistry registry, RunContext ctx) {
        return build(AttributedRegistry.from(registry), ctx);
    }

    /**
     * Classifies all types and fields in the {@link AttributedRegistry} and returns the
     * resulting {@link GraphitronSchema}. The registry must already include the Graphitron
     * directive definitions.
     */
    public static GraphitronSchema build(AttributedRegistry attributed, RunContext ctx) {
        return buildBundle(attributed, ctx).model();
    }

    /**
     * Convenience overload for tests; see {@link #build(TypeDefinitionRegistry, RunContext)}.
     */
    public static Bundle buildBundle(TypeDefinitionRegistry registry, RunContext ctx) {
        return buildBundle(AttributedRegistry.from(registry), ctx);
    }

    /**
     * Classifies the {@link AttributedRegistry} and returns both the classified model and the
     * assembled {@link GraphQLSchema}. See {@link Bundle}.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, RunContext ctx) {
        return buildBundle(attributed, assembleOrFail(SchemaAssembly.of(attributed.registry())), ctx);
    }

    /**
     * The assembly refusal a caller with nothing to record about it wants: the federation-recipe
     * translation where it applies, and otherwise the {@code SchemaProblem} graphql-java raised.
     *
     * <p>Split out from {@link #buildBundle(AttributedRegistry, RunContext)} because the
     * pipeline assembles ahead of classification (so the refusal is captured as facts before
     * anything throws) and then needs this same translation at its own failure arm. One home for
     * it, so the two paths cannot disagree about which exception an unassemblable schema earns.
     */
    public static GraphQLSchema assembleOrFail(SchemaAssembly assembly) {
        return switch (assembly) {
            case SchemaAssembly.Assembled a -> a.schema();
            case SchemaAssembly.Rejected r -> {
                var recipeErrors = buildRecipeErrors(r.cause());
                if (recipeErrors != null) {
                    throw new ValidationFailedException(recipeErrors);
                }
                throw r.cause();
            }
        };
    }

    /**
     * Classifies the registry against an already-assembled schema. The pipeline's entry point: it
     * assembles up front, unconditionally, so the stage's verdict is captured whichever way it
     * went, and hands the schema here rather than having it assembled a second time. Assembling
     * twice would be both wasted work and two sources of truth, with the captured verdict coming
     * from a different call than the one the build actually classified.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx) {
        return buildBundle(attributed, assembled, ctx, java.util.Set.of(), java.util.Map.of(), java.util.Map.of());
    }

    /**
     * {@link #buildBundle(AttributedRegistry, GraphQLSchema, RunContext)}, the tenant fold reading the
     * values {@code authoredTenants} names, a {@code $tenant} pair's as the store states them, as it
     * reads a {@code @tenant} marker, routing by its parent row's tenant each field
     * {@code rowTenants} names, through the parent's column it names, and handing below each
     * {@code @service} field what the connection {@code serviceConnections} states for it hands down.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx,
                                     java.util.Set<String> authoredTenants,
                                     java.util.Map<String, String> rowTenants,
                                     java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> serviceConnections) {
        return buildBundle(attributed, assembled, ctx, authoredTenants, rowTenants, serviceConnections,
            java.util.List.of());
    }

    /**
     * {@link #buildBundle(AttributedRegistry, GraphQLSchema, RunContext, java.util.Set, java.util.Map, java.util.Map)},
     * the context-argument classification folding the {@code contextKeys} the store states the
     * {@code @service} and {@code @condition} calls read.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx,
                                     java.util.Set<String> authoredTenants,
                                     java.util.Map<String, String> rowTenants,
                                     java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> serviceConnections,
                                     java.util.List<no.sikt.graphitron.emit.FillQuery.ContextKey> contextKeys) {
        return buildBundle(attributed, assembled, ctx, authoredTenants, rowTenants, serviceConnections,
            contextKeys, java.util.Set.of());
    }

    /**
     * {@link #buildBundle(AttributedRegistry, GraphQLSchema, RunContext, java.util.Set, java.util.Map, java.util.Map, java.util.List)},
     * classifying each scalar {@code generatedScalars} names as the store states it, a string on the
     * wire, rather than deciding it.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx,
                                     java.util.Set<String> authoredTenants,
                                     java.util.Map<String, String> rowTenants,
                                     java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> serviceConnections,
                                     java.util.List<no.sikt.graphitron.emit.FillQuery.ContextKey> contextKeys,
                                     java.util.Set<String> generatedScalars) {
        return buildBundle(attributed, assembled, ctx, authoredTenants, rowTenants, serviceConnections,
            contextKeys, generatedScalars, java.util.List.of());
    }

    /**
     * {@link #buildBundle(AttributedRegistry, GraphQLSchema, RunContext, java.util.Set, java.util.Map, java.util.Map, java.util.List, java.util.Set)},
     * classifying each field {@code foreignNodeIds} names as the id of another subgraph's node the
     * store bound it to, encoded from the columns it names.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx,
                                     java.util.Set<String> authoredTenants,
                                     java.util.Map<String, String> rowTenants,
                                     java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> serviceConnections,
                                     java.util.List<no.sikt.graphitron.emit.FillQuery.ContextKey> contextKeys,
                                     java.util.Set<String> generatedScalars,
                                     java.util.List<no.sikt.graphitron.emit.NodeIdEncoderQuery.Foreign> foreignNodeIds) {
        return buildBundle(attributed, assembled, ctx, authoredTenants, rowTenants, serviceConnections,
            contextKeys, generatedScalars, foreignNodeIds, java.util.Set.of());
    }

    /**
     * {@link #buildBundle(AttributedRegistry, GraphQLSchema, RunContext, java.util.Set, java.util.Map, java.util.Map, java.util.List, java.util.Set, java.util.List)},
     * classifying each field {@code vouchedRoutes} names, by coordinate, as read in a query of its own:
     * the store routes it by the voucher its parent entity was handed, whatever is written on it.
     */
    public static Bundle buildBundle(AttributedRegistry attributed, GraphQLSchema assembled, RunContext ctx,
                                     java.util.Set<String> authoredTenants,
                                     java.util.Map<String, String> rowTenants,
                                     java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> serviceConnections,
                                     java.util.List<no.sikt.graphitron.emit.FillQuery.ContextKey> contextKeys,
                                     java.util.Set<String> generatedScalars,
                                     java.util.List<no.sikt.graphitron.emit.NodeIdEncoderQuery.Foreign> foreignNodeIds,
                                     java.util.Set<String> vouchedRoutes) {
        var registry = attributed.registry();
        boolean federationLink = attributed.federationLink();
        var bctx = new BuildContext(assembled, new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader()), ctx);
        bctx.authoredTenants = java.util.Set.copyOf(authoredTenants);
        bctx.rowTenants = java.util.Map.copyOf(rowTenants);
        bctx.vouchedRoutes = java.util.Set.copyOf(vouchedRoutes);
        bctx.serviceConnections = java.util.Map.copyOf(serviceConnections);
        bctx.contextKeys = java.util.List.copyOf(contextKeys);
        bctx.generatedScalars = java.util.Set.copyOf(generatedScalars);
        var foreign = new java.util.LinkedHashMap<String, no.sikt.graphitron.emit.NodeIdEncoderQuery.Foreign>();
        foreignNodeIds.forEach(id -> foreign.put(id.coordinate(), id));
        bctx.foreignNodeIds = java.util.Map.copyOf(foreign);
        recordSdlScalarDirectives(registry, bctx);
        var svc = new ServiceCatalog(bctx);
        bctx.svc = svc;
        var typeBuilder = new TypeBuilder(bctx, svc);
        bctx.typeBuilder = typeBuilder;
        var fieldBuilder = new FieldBuilder(bctx, svc);
        fieldBuilder.setTypeBuilder(typeBuilder);
        var result = buildSchema(bctx, typeBuilder, fieldBuilder);
        return new Bundle(result.model, result.assembled, federationLink,
            OneOfDirectiveSdl.usesOneOf(result.assembled), bctx.decodeLedger(),
            bctx.columnBindingLedger());
    }

    /**
     * Reads the {@link TypeDefinitionRegistry}'s scalar definitions / extensions and copies the
     * applied-directive names onto the {@link BuildContext}. Graphql-java's {@code SchemaGenerator}
     * picks its own {@code GraphQLScalarType} instances for spec built-ins ({@code GraphQLString},
     * {@code GraphQLInt}, ...) and discards SDL applied directives that target those names, so a
     * {@code scalar String @scalarType(...)} declaration silently loses the directive at
     * assembly time. The pre-pass keeps the directive-name signal alive so the type classifier
     * can raise a {@code Rejection.InvalidSchema.DirectiveConflict} at directive-read time.
     *
     * <p>Non-built-in scalars carry their applied directives through to the assembled schema;
     * the pre-pass records both regardless, and the consumer decides which source to trust.
     */
    private static void recordSdlScalarDirectives(TypeDefinitionRegistry registry, BuildContext bctx) {
        java.util.function.BiConsumer<String, java.util.List<graphql.language.Directive>> record = (name, directives) -> {
            if (directives == null || directives.isEmpty()) return;
            var names = new java.util.LinkedHashSet<String>();
            for (var d : directives) names.add(d.getName());
            bctx.recordSdlScalarDirectives(name, names);
        };
        registry.scalars().forEach((name, def) -> record.accept(name, def.getDirectives()));
        registry.scalarTypeExtensions().forEach((name, exts) -> {
            var collected = new java.util.LinkedHashSet<String>();
            for (var ext : exts) {
                if (ext.getDirectives() == null) continue;
                for (var d : ext.getDirectives()) collected.add(d.getName());
            }
            if (!collected.isEmpty()) {
                var existing = new java.util.LinkedHashSet<>(bctx.sdlScalarDirectiveNames(name));
                existing.addAll(collected);
                bctx.recordSdlScalarDirectives(name, existing);
            }
        });
    }

    /**
     * Test-only seam: builds and returns the {@link BuildContext} after type classification,
     * without running field classification. Used by resolver-tier unit tests
     * ({@link no.sikt.graphitron.rewrite.NodeIdLeafResolverTest}) that need the same fully-wired
     * {@code BuildContext} the orchestrator hands to {@link FieldBuilder}, but without the
     * field-classification side effects (which would consume the resolver).
     */
    static BuildContext buildContextForTests(AttributedRegistry attributed, RunContext ctx) {
        var registry = attributed.registry();
        GraphQLSchema assembled = SchemaAssembly.of(registry).orThrow();
        var bctx = new BuildContext(assembled, new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader()), ctx);
        recordSdlScalarDirectives(registry, bctx);
        var svc = new ServiceCatalog(bctx);
        bctx.svc = svc;
        var typeBuilder = new TypeBuilder(bctx, svc);
        bctx.typeBuilder = typeBuilder;
        // The types-only half of the single walk: classify the reachable composites on enter
        // (a ClassifyingVisitor with no FieldBuilder, so no field-classification side effects
        // and no connection synthesis), then the post-walk type-level work.
        typeBuilder.prepareForWalk();
        SchemaReachability.walk(bctx.schema, bctx.nodeDeclaration,
            new ClassifyingVisitor(bctx, typeBuilder, null, null));
        typeBuilder.finishTypeClassification();
        return bctx;
    }

    private record BuildResult(GraphitronSchema model, GraphQLSchema assembled) {}

    private static BuildResult buildSchema(BuildContext ctx, TypeBuilder typeBuilder, FieldBuilder fieldBuilder) {
        validateDirectiveSchema(ctx);
        // The single classify-and-emit walk: one traversal of the reachable surface (output and
        // input edges alike) classifies each type on enter and the fields of each reached object
        // in the same visit; see ClassifyingVisitor. Connection synthesis is a byproduct of
        // visiting each field (ConnectionPromoter.synthesiseForField inside
        // classifyFieldsOfObject); the walk accumulates one ConnectionSynthesis row per carrier
        // into the relation builder. Ordering constraint, review-only prose: synthesis fires
        // before the classification early-returns inside classifyFieldsOfObject; the relation
        // records the walk's output but does not entail that ordering.
        typeBuilder.prepareForWalk();
        var synthesisAccumulator = new ConnectionSynthesisRelation.Builder();
        SchemaReachability.walk(ctx.schema, ctx.nodeDeclaration, new ClassifyingVisitor(
            ctx, typeBuilder, fieldBuilder, synthesisAccumulator));
        // The post-walk type-level work: the global validation reductions over the finished
        // registry. Field classification is registry-read-free, so running the reductions after
        // the walk changes no verdict.
        typeBuilder.finishTypeClassification();
        // The relation seals against the finished registry view: the coordinate-keyed sidecar
        // the rebuild, the facet-misuse reduction and the plan's facet producers all read.
        var connectionSynthesis = synthesisAccumulator.build(ctx.types);
        // The reductions below register build-time diagnostics on ctx rather than demoting a
        // verdict; the validator drains the channel. See GraphitronSchema.diagnostics.
        collectDomainReturnTypeConflicts(ctx);
        // Ordering constraint, review-only prose: the dangling-references reduction must run
        // after the walk's connection synthesis has populated the registry (running earlier
        // would demote every Connection-returning field); nothing in the relation entails it.
        rejectDanglingTypeReferences(ctx);
        // The rebuild consumes the walk's own output (the relation's rows and their
        // absent-from-assembled discriminators) rather than re-deriving it, so the rebuilt
        // assembled schema cannot drift from the registry; see resolveSynthesisedConnectionTypes.
        var synthesisedConnectionTypes = resolveSynthesisedConnectionTypes(ctx, connectionSynthesis);
        var rebuiltAssembled = ConnectionPromoter.rebuildAssembledForConnections(
            ctx.schema, synthesisedConnectionTypes, connectionSynthesis);
        // Ordering constraint, review-only prose: the reference-closure guard needs the rebuilt
        // schema (it resolves the forms of names whose classification does not carry one) and must
        // precede emission, so it sits here rather than beside its sibling guards below.
        rejectUnregisteredScalarReferences(ctx, rebuiltAssembled);
        // Ordering constraint, review-only prose: runs after the walk's synthesis has registered
        // every minted name, so synth-vs-synth Connection-name clashes are visible; the relation
        // does not entail the ordering (the reduction reads the registry, not the relation). See
        // rejectCaseInsensitiveTypeCollisions.
        rejectCaseInsensitiveTypeCollisions(ctx);
        emitTableOnInputDeprecationWarnings(ctx);
        rejectNonIdNodeId(ctx);
        rejectFacetMisuse(ctx, connectionSynthesis);
        var classifiedFields = ctx.fieldRegistry.entries();
        Map<String, EntityResolution> entitiesByType =
            EntityResolutionBuilder.build(ctx.typeRegistry, classifiedFields, rebuiltAssembled);
        // The ancestor-product arrival fold, computed once over the assembled (pre-connection-
        // promotion) SDL. Pure SDL fact (list-ness needs no classification), independent of walk
        // order; threaded onto the schema for OutputField.source(Arrival) consumers to read
        // through GraphitronSchema.sourceOf.
        var arrivals = ArrivalIndex.compute(ctx.schema, ctx.nodeDeclaration).byName();
        // The reachable-source-shape fold: per-coordinate source-shape union for every type
        // reached through more than one source shape (a directiveless type reached both as a
        // nesting projection and as a producer-backed result). Pure fold over the classified
        // types and fields; the dispatch emitter and the validator's shape-set rule read one fact.
        var reachableSourceShapes = MixedSourceReachIndex.compute(ctx.types, classifiedFields);
        // The minted operation member relation: the post-walk join of the gathered trigger
        // slots with the shape facts, the production GraphitronSchema.operationMembersOf reads.
        // Computed over the pre-rewrite schema's definition nodes, the same artifact the
        // trigger gather keyed. Computed ahead of the tenant fold, whose direct-binding
        // surface reads these rows.
        var operationMembers = OperationMemberRelation.compute(
            ctx.schema, classifiedFields, ctx.types, ctx.facts);
        // Every predicate a condition member emits must have its slot in the column-binding
        // ledger the tenant fold reads, or a new predicate arm would divine nothing with no
        // failure anywhere. Ungated on tenancy, so every schema any build makes enforces it.
        var columnBindings = ctx.columnBindingLedger();
        columnBindings.requireCovers(operationMembers, classifiedFields);
        // The materialized delivery fact: the post-walk fold of the gathered delivery markers
        // with the shape facts, read through GraphitronSchema.deliveryOf; anchor-hood (the
        // launcher membership predicate) is its first view.
        var deliveryFacts = DeliveryFactRelation.compute(
            ctx.schema, classifiedFields, ctx.types, ctx.facts, ctx.vouchedRoutes);
        // The per-field tenant-binding fold. Ancestor-context fact (Inherited needs every
        // reaching path bound), so it is computed post-walk; read by the validator's tenant
        // mirror and the routing emitters.
        var tenantBindings = TenantBindingIndex.compute(
            ctx.schema, SchemaReachability.reachableTypeNames(ctx.schema, ctx.nodeDeclaration),
            classifiedFields, entitiesByType, ctx.types, ctx.tenantScopes, operationMembers,
            columnBindings, ctx.authoredTenants, ctx.rowTenants, ctx.serviceConnections);
        // The decode-coverage ledger's totality clause: every decoding @nodeId coordinate the walk
        // did not classify gets its NotReached row here, so an absent row downstream means one
        // thing only. Runs after the walk and writes only where a mint site left nothing.
        NodeIdDecodeNotReached.sweep(ctx.schema, ctx.fieldRegistry, ctx.decodeLedger());
        var model = new GraphitronSchema(
            ctx.types, Collections.unmodifiableMap(classifiedFields), entitiesByType, ctx.warnings(),
            ctx.diagnostics(), arrivals, reachableSourceShapes, ctx.tenantScopes, tenantBindings,
            connectionSynthesis, operationMembers, deliveryFacts, ctx.contextKeys);
        return new BuildResult(model, rebuiltAssembled);
    }

    /**
     * The single classify-and-emit walk's visitor. Fired by
     * {@link SchemaReachability#walk} once per reached type (the schema traverser dispatches
     * {@code enter} exactly once per node identity), it classifies each type on enter
     * ({@link TypeBuilder#classifyAndRegister}) and, for object types, classifies that object's fields in
     * the same visit ({@link #classifyFieldsOfObject}). Because field classification is registry-read-free,
     * classifying a type and its fields together is order-independent: a field's
     * output target, argument input type, and the scalars / enums behind them are not-yet-visited
     * children, resolved through the look-ahead / fixed-point indices, not a registry lookup.
     *
     * <p>The object's own verdict is registered before its fields classify, so the field work reads the
     * object's own registry entry (its parent verdict, set here or, for a producer-backed carrier /
     * connection arm, by the discovering parent field before this visit), never a sibling's or a
     * not-yet-determined verdict.
     *
     * <p>{@code fieldBuilder} is {@code null} for the types-only test seam
     * ({@link #buildContextForTests}); then only type classification runs and no fields are classified.
     */
    private static final class ClassifyingVisitor extends GraphQLTypeVisitorStub {
        private final BuildContext ctx;
        private final TypeBuilder typeBuilder;
        private final FieldBuilder fieldBuilder;
        private final ConnectionSynthesisRelation.Builder connectionSynthesis;

        ClassifyingVisitor(
                BuildContext ctx, TypeBuilder typeBuilder, FieldBuilder fieldBuilder,
                ConnectionSynthesisRelation.Builder connectionSynthesis) {
            this.ctx = ctx;
            this.typeBuilder = typeBuilder;
            this.fieldBuilder = fieldBuilder;
            this.connectionSynthesis = connectionSynthesis;
        }

        @Override
        public TraversalControl visitGraphQLObjectType(
                GraphQLObjectType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            if (fieldBuilder != null) {
                classifyFieldsOfObject(ctx, typeBuilder, fieldBuilder, node, connectionSynthesis);
            }
            return TraversalControl.CONTINUE;
        }

        @Override
        public TraversalControl visitGraphQLInterfaceType(
                GraphQLInterfaceType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            return TraversalControl.CONTINUE;
        }

        @Override
        public TraversalControl visitGraphQLUnionType(
                GraphQLUnionType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            return TraversalControl.CONTINUE;
        }

        // The leaf arms below reach here through the input edges (field argument type,
        // input-object field type). They only classify; there is no field work, so unlike the
        // object arm they need no fieldBuilder guard and fire identically on the types-only seam.

        @Override
        public TraversalControl visitGraphQLInputObjectType(
                GraphQLInputObjectType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            return TraversalControl.CONTINUE;
        }

        @Override
        public TraversalControl visitGraphQLScalarType(
                GraphQLScalarType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            return TraversalControl.CONTINUE;
        }

        @Override
        public TraversalControl visitGraphQLEnumType(
                GraphQLEnumType node, TraverserContext<GraphQLSchemaElement> context) {
            typeBuilder.classifyAndRegister(node);
            return TraversalControl.CONTINUE;
        }
    }

    /**
     * Classifies every field of one SDL object type, invoked from
     * {@link ClassifyingVisitor} as the single walk enters each reached object (an unreached
     * object's fields are not classified). A
     * directiveless nesting target (structurally decided, see
     * {@link TypeBuilder#isDirectivelessNestingTarget}) is skipped: its fields are resolved through the
     * {@code NestingField} that embeds it, whose {@code NestingType} this method registers at the edge
     * ({@link #registerNestingTypesIn}), not standalone here.
     */
    private static void classifyFieldsOfObject(
            BuildContext ctx, TypeBuilder typeBuilder, FieldBuilder fieldBuilder, GraphQLObjectType objType,
            ConnectionSynthesisRelation.Builder connectionSynthesis) {
        // Connection synthesis runs before the classification early-returns below so it fires
        // for every field, including fields on directiveless parents whose standalone
        // classification is skipped. register owns dedup and the cross-carrier @tag union.
        for (var fieldDef : objType.getFieldDefinitions()) {
            ConnectionPromoter.synthesiseForField(ctx, objType, fieldDef, connectionSynthesis);
        }
        var parentType = ctx.types.get(objType.getName());
        // A directiveless nesting target has its fields resolved through the embedding
        // NestingField, not standalone here. Decided structurally
        // (TypeBuilder.isDirectivelessNestingTarget), not by reading parentType == null: this
        // object's registry slot may already hold the NestingType a sibling edge produced, so a
        // null check would observe sibling state; the structural verdict is sibling-independent.
        // A structural Connection / Edge / PageInfo type is also directiveless in the SDL: the
        // synthesis above just registered it as a connection arm, but its fields are emitted by
        // the connection emitter, never classified standalone, so skip it too.
        if (typeBuilder.isDirectivelessNestingTarget(objType.getName())
                || parentType instanceof ConnectionType
                || parentType instanceof EdgeType
                || parentType instanceof PageInfoType
                || parentType instanceof GraphitronType.FacetsType
                || parentType instanceof GraphitronType.FacetValueType) {
            return;
        }
        // Structural carrier-shape detection (scanStructuralDmlPayload) routes payload-returning
        // DML through the unified path. For payloads with a producer binding (DmlEmitted for
        // non-DELETE, or ServiceEmitted), the per-type pass runs against the binding to construct
        // the data-field permit. For orphan carriers (carrier-shaped payload that no producer
        // mutation returns) and for DELETE DML carriers (permit constructed at the @mutation
        // classifier from the DmlElementKind dispatch), the data field stays unregistered here;
        // graphql-java's never-traverse-unproduced-fields guarantee makes the missing entry
        // structurally safe. Errors-shaped fields still classify through the normal per-field
        // classifier so ErrorsField is materialised independent of the producer binding.
        var nDml = typeBuilder.dmlEmittedBinding(objType.getName());
        var nService = typeBuilder.serviceEmittedBinding(objType.getName());
        boolean skipForUnifiedPath =
            (nDml.isPresent() && nDml.get().kind() != no.sikt.graphitron.rewrite.model.DmlKind.DELETE)
            || nService.isPresent();
        var scan = ctx.scanStructuralDmlPayload(objType.getName());
        // A DELETE carrier's data field is owned by the @mutation DELETE classifier
        // (SingleRecordIdFieldFromReturning, set via reclassify). The carrier is bound to a
        // JooqTableRecordType, so the standard per-type pass below would classify that same data
        // field a second time and collide; skip it here, classifying only the errors field.
        // (Orphan carriers fall through to the NestingType guard below.)
        if (scan instanceof BuildContext.DmlPayloadScan.Admit
                && nDml.isPresent() && nDml.get().kind() == no.sikt.graphitron.rewrite.model.DmlKind.DELETE) {
            Class<?> parentBackingClass0 = typeBuilder.recordBackingClasses().get(objType.getName());
            for (var f : objType.getFieldDefinitions()) {
                if (ctx.detectErrorsFieldShape(f) != null) {
                    ctx.fieldRegistry.classify(
                        FieldCoordinates.coordinates(objType.getName(), f.getName()),
                        fieldBuilder.classifyField(f, objType.getName(), parentType, parentBackingClass0));
                }
            }
            return;
        }
        Class<?> parentBackingClass = typeBuilder.recordBackingClasses().get(objType.getName());
        objType.getFieldDefinitions().forEach(fieldDef -> {
            // Land the producer-backed single-record carrier verdict at the producing edge,
            // before the field's own classification: the field's resolveReturnType then sees the
            // carrier as a ResultType and routes through the record-backed mutation path, and the
            // carrier's own later visit reads the verdict as its parentType. See
            // registerProducerBackedCarrier for the order-independence and idempotency argument.
            registerProducerBackedCarrier(ctx, typeBuilder, BuildContext.baseTypeName(fieldDef));
            var classified = fieldBuilder.classifyField(fieldDef, objType.getName(), parentType, parentBackingClass);
            ctx.fieldRegistry.classify(
                FieldCoordinates.coordinates(objType.getName(), fieldDef.getName()), classified);
            // A NestingField built here establishes its target (and any deeper nested targets)
            // as a NestingType at the embedding edge, recursing into nested fields.
            registerNestingTypesIn(ctx, typeBuilder, classified);
        });
    }

    /**
     * Assigns {@link no.sikt.graphitron.rewrite.model.GraphitronType.NestingType} to the SDL object
     * type a {@code NestingField} embeds, recursing into nested {@code NestingField}s. The type pass
     * leaves a directiveless object unclassified (it cannot know what it is); a {@code NestingField} built
     * at the embedding edge is the only thing that establishes it as a nesting projection of a table-backed
     * parent, so the invariant {@code NestingType} ⟺ {@code ∃ NestingField} holds by construction.
     *
     * <p>Called per classified field at the embedding edge (from {@link #classifyFieldsOfObject}). The
     * {@code contains} guard keeps the registration idempotent across the several edges that may embed the
     * same target; it dedups an already-produced {@code NestingType}, it does not gate the nesting verdict
     * (that is decided structurally and registry-free at each edge).
     *
     * <p>A directiveless object that no {@code NestingField} embeds is left unclassified (absent from
     * {@code schema.types()}). It is an orphan: the field that returns it already classifies as
     * {@code UnclassifiedField}, so the rejection surfaces at the field edge.
     *
     * <p>A {@code NestingField} target that is <em>also</em> a producer-backed result (the mixed-source
     * reach) is registered by its own visit as that {@code ResultType}, not here: the strict
     * {@link TypeBuilder#isDirectivelessNestingTarget} gate (registry-free, so walk-order-independent)
     * is the complementary guard to the {@code contains} idempotency check. Registering a
     * {@code NestingType} for such a target would race the {@code ResultType} write into
     * {@link TypeRegistry#register}'s incompatible-repeat demote; gating on the strict predicate means
     * only a pure nesting target ever registers a {@code NestingType}, in every walk order.
     */
    private static void registerNestingTypesIn(BuildContext ctx, TypeBuilder typeBuilder,
            no.sikt.graphitron.rewrite.model.GraphitronField field) {
        // A @pivot projection type registers exactly the way a plain nesting target does: the
        // pivot imposes no classification of its own (every pivot fact lives on the consuming
        // field's PivotSpec), so the projection joins the same first-wins NestingType
        // registration, and a class-backed carrier verdict from a @service producer stands when
        // registered first. Slots are scalar leaves; no recursion applies.
        String pivotProjection = switch (field) {
            case no.sikt.graphitron.rewrite.model.ChildField.PivotSpecField p -> p.spec().projectionTypeName();
            default -> null;
        };
        if (pivotProjection != null) {
            registerNestingTypeIfPlainTarget(ctx, typeBuilder, pivotProjection);
            return;
        }
        if (!(field instanceof no.sikt.graphitron.rewrite.model.ChildField.NestingField nf)) return;
        registerNestingTypeIfPlainTarget(ctx, typeBuilder, nf.returnType().returnTypeName());
        nf.nestedFields().forEach(child -> registerNestingTypesIn(ctx, typeBuilder, child));
    }

    private static void registerNestingTypeIfPlainTarget(BuildContext ctx, TypeBuilder typeBuilder, String name) {
        if (typeBuilder.isDirectivelessNestingTarget(name) && !ctx.typeRegistry.contains(name)) {
            var objType = ctx.schema.getObjectType(name);
            ctx.typeRegistry.register(name, new no.sikt.graphitron.rewrite.model.GraphitronType.NestingType(
                name, BuildContext.locationOf(objType), objType));
        }
    }

    /**
     * Registers the {@link GraphitronType.ResultType} verdict for a producer-backed
     * carrier at the producing edge (the field returning it). {@code name} is the field's unwrapped
     * return-type name; the verdict fires only when {@link TypeBuilder#carrierVerdict} resolves a
     * producer-backed carrier (a DML {@code RETURNING} / single-level {@code @service} {@code @table}
     * carrier → {@link GraphitronType.JooqTableRecordType}, or a two-level {@code @service}
     * record-composite carrier → a class-backed {@link GraphitronType.ResultType}), which is
     * registry-free, so registering it at whichever edge first returns the carrier is
     * order-independent. The {@code contains} guard keeps it idempotent: the carrier's own later visit,
     * and any sibling field returning the same carrier, see the verdict already present. A
     * directiveless object that no producer returns gets {@code null} here and stays a nesting /
     * orphan target, decided at its embedding edge ({@link #registerNestingTypesIn}).
     */
    private static void registerProducerBackedCarrier(BuildContext ctx, TypeBuilder typeBuilder, String name) {
        if (ctx.typeRegistry.contains(name)) return;
        var verdict = typeBuilder.carrierVerdict(name);
        if (verdict == null) {
            // The second producing-edge verdict, on the same terms: a hop-less @routine read's
            // return type is bound to the routine's result whether or not the author restated that
            // as a @table. Also registry-free and also idempotent, so the same edge-order argument
            // holds; the two never both answer, the routine grounding skipping a carrier-shaped
            // return.
            verdict = typeBuilder.routineReturnVerdict(name);
        }
        if (verdict == null) return;
        ctx.typeRegistry.register(name, verdict);
    }

    /**
     * Resolves the relation's absent-from-assembled minted names to their final graphql-java
     * forms on the registry, in walk-visit order. The discriminator was stored per name at
     * registration time ({@link no.sikt.graphitron.rewrite.model.ConnectionSynthesis.MintedName}),
     * so this reads the walk's own output instead of re-probing the schema. The forms are read
     * after the walk so any cross-carrier {@code @tag} union {@code register} applied has
     * settled; {@link ConnectionPromoter#rebuildAssembledForConnections} adds exactly these via
     * {@code additionalType}. A minted name whose registry entry demoted (a synthesised name
     * colliding with an SDL declaration) resolves to no form and is dropped here; the demoted
     * entry carries its own diagnostic, surfaced by the validator's unclassified-type pass.
     */
    private static List<GraphQLObjectType> resolveSynthesisedConnectionTypes(
            BuildContext ctx, ConnectionSynthesisRelation connectionSynthesis) {
        var absent = connectionSynthesis.absentMinted();
        var forms = new ArrayList<GraphQLObjectType>(absent.size());
        for (var minted : absent) {
            if (ctx.typeRegistry.get(minted.name()) instanceof CarriesObjectForm carrier) {
                forms.add(carrier.schemaType());
            }
        }
        return List.copyOf(forms);
    }

    /**
     * Model-level soundness backstop: no classified field may reference a type the model
     * dropped. A classified {@link OutputField} whose SDL return element is an Object type with
     * no registry entry would emit {@code typeRef("X")} while the type itself is never emitted;
     * graphql-java assembly then fails with {@code AssertException: type X not found in schema},
     * an invalid schema discovered by the consumer at runtime instead of an author error at
     * build time. SDL Object types are the only kind the type pass can leave entirely absent
     * (directiveless objects with no producer binding, no carrier promotion, and no
     * {@code NestingField} embedding); every other SDL kind either registers or demotes to a
     * registered {@link UnclassifiedType} that carries its own diagnostic.
     *
     * <p>Registers a build-time {@link ValidationError} on the schema's diagnostic channel
     * instead of reclassifying the field to {@link GraphitronField.UnclassifiedField}: the field
     * keeps its real {@link OutputField} verdict, the validator throws before the emitter runs,
     * and nothing between this pass and the validator reads the field verdict
     * ({@code rebuildAssembledForConnections} works off the SDL assembled schema plus carrier
     * rewrites). This is the shape-agnostic closure of the per-shape classifier guards (the
     * {@code @service} orphan-carrier guard rejects recognized carrier shapes with richer,
     * shape-specific guidance before this pass runs; anything that slips past every
     * classifier-level guard lands here). Runs after the walk has registered every nesting
     * projection at its embedding edge ({@link #registerNestingTypesIn}) and after the walk's
     * connection synthesis ({@code ConnectionPromoter.synthesiseForField} registers the
     * Connection / Edge / PageInfo types as a byproduct of visiting each carrier; running
     * earlier would demote every Connection-returning field).
     */
    private static void rejectDanglingTypeReferences(BuildContext ctx) {
        for (var entry : ctx.fieldRegistry.entries().entrySet()) {
            if (!(entry.getValue() instanceof OutputField existing)) continue;
            String sdlReturn = sdlReturnTypeName(ctx.schema, entry.getKey());
            if (sdlReturn == null) continue;
            if (ctx.typeRegistry.contains(sdlReturn)) continue;
            // When the binding walk recorded a gated accessor near-miss for this type (a parent
            // accessor name-matched but failed the arity / boolean-is / field-fallback-with-arguments
            // gate), name the gate rather than the generic "did not classify" cascade; the walk is
            // the one place that knows why the accessor did not match.
            String gateNote = ctx.typeBuilder == null ? "" : ctx.typeBuilder.accessorGateReason(sdlReturn)
                .map(g -> " The accessor that could have grounded '" + sdlReturn + "' was rejected: "
                    + g.reason() + " (via " + g.parentSdlType() + "." + g.fieldName() + ").")
                .orElse("");
            ctx.addDiagnostic(ValidationError.forField(
                existing.qualifiedName(),
                Rejection.structural(
                    "field '" + existing.parentTypeName() + "." + existing.name()
                    + "' returns SDL Object type '" + sdlReturn + "', which did not classify "
                    + "into the model (no @table or record-backed binding, no producer-backed carrier "
                    + "promotion, not embedded as a nesting projection of a table-backed "
                    + "parent). Emitting the field would reference a type absent from the "
                    + "generated schema and assembly would fail with \"type " + sdlReturn
                    + " not found in schema\". Give '" + sdlReturn + "' a binding (e.g. a "
                    + "@table data field or an [ID] @nodeId(typeName:) data field matching a "
                    + "producer's returned record), or remove the field." + gateNote),
                existing.location()));
        }
    }

    /**
     * Reference closure over the scalar axis: every scalar name the generated schema class will
     * reference must have a {@link GraphitronType.ScalarType} row to register it with. The
     * one-directional sibling of {@link #rejectDanglingTypeReferences}, whose message already
     * predicts this failure shape for SDL Object return types; registered-but-unreferenced stays
     * legal, so the contract that the registered set follows the referenced set rather than the
     * declared set is untouched.
     *
     * <p>Population: the schema-shape forms, which is precisely where the generator emits
     * {@code GraphQLTypeReference.typeRef(<scalarName>)} ({@code ObjectTypeGenerator}'s and
     * {@code InputTypeGenerator}'s type-ref rendering does not special-case scalars), plus the
     * custom scalars of survivor directive definitions' argument types, which
     * {@code AppliedDirectiveEmitter.emitDefinitionInputType} references by name. Spec built-ins
     * and federation-namespace scalars are skipped on that sweep: the definition embeds the
     * {@code graphql.Scalars} constant for the first and Graphitron synthesises the second.
     * Applied directives are not swept: their type slots go through
     * {@code AppliedDirectiveEmitter.emitInputType}, which embeds the {@code graphql.Scalars}
     * constant inline for a spec built-in and a placeholder for an unrecognised scalar, so they
     * demand no {@code additionalType} registration at all. The forms come from the same
     * {@link CarriesObjectForm#formOf} resolution the emitter renders from, over the rebuilt
     * assembled schema, rather than from {@code Bundle.assembled()} as a whole: that schema is a
     * strict superset of what is emitted (federation-injected {@code _}-prefixed types, strictly
     * internal directive-support inputs, demoted names), so sweeping it would fail builds whose
     * generated schema assembles fine.
     *
     * <p>Names starting with {@code _} are skipped on both sides, mirroring the generator's own
     * registration filter: federation injects those types after {@code schemaBuilder.build()}.
     *
     * <p>Rejection arms. A referenced-but-unregistered scalar behind a synthesised surface is a
     * <em>generator</em> defect, not an authoring mistake, so the diagnostic names the referencing
     * coordinate and the missing scalar and says so plainly rather than borrowing the
     * author-actionable "give X a binding" shape. A name that already carries an
     * {@link UnclassifiedType} row is suppressed: that is the author-caused case
     * ({@code classifyScalarType}'s rejected arms), it already has its own richer report, and the
     * guard must not double-report it.
     *
     * <p>Package-private rather than private so the generator-defect arm is reachable from a test:
     * once the demand sweep in {@code ConnectionPromoter} is in place no SDL fixture produces that
     * arm, so the only way to exercise it is a hand-built model row.
     */
    static void rejectUnregisteredScalarReferences(BuildContext ctx, GraphQLSchema rebuiltAssembled) {
        // The registered set is re-derived by the same filter GraphitronSchemaClassGenerator's
        // scalar loop applies (ScalarType rows, minus the _-prefixed federation names). There is no
        // registration command row to join against yet, so the two filters have to agree by
        // inspection; the generator's loop carries the reciprocal note.
        var registered = new LinkedHashSet<String>();
        for (var entry : ctx.types.entrySet()) {
            if (entry.getValue() instanceof GraphitronType.ScalarType && !entry.getKey().startsWith("_")) {
                registered.add(entry.getKey());
            }
        }
        // The generator's loop leaves a generated scalar to the store-rendered unit, which registers
        // every one the store states; each is registered whatever the walk made of it.
        registered.addAll(ctx.generatedScalars);
        var reported = new LinkedHashSet<String>();
        for (var entry : ctx.types.entrySet()) {
            String typeName = entry.getKey();
            if (typeName.startsWith("_")) continue;
            var variant = entry.getValue();
            if (variant instanceof GraphitronType.ScalarType || variant instanceof UnclassifiedType) continue;
            // Objects and interfaces alike carry fields with arguments; input objects carry field
            // types only. Unions and enums reference no scalars, and fall out with no form arm.
            var form = CarriesObjectForm.formOf(variant, typeName, rebuiltAssembled);
            if (form instanceof GraphQLFieldsContainer fields) {
                for (var field : fields.getFieldDefinitions()) {
                    checkScalarReference(ctx, rebuiltAssembled, registered, reported,
                        typeName + "." + field.getName(), field.getType());
                    for (var arg : field.getArguments()) {
                        checkScalarReference(ctx, rebuiltAssembled, registered, reported,
                            typeName + "." + field.getName() + "(" + arg.getName() + ":)", arg.getType());
                    }
                }
            } else if (form instanceof GraphQLInputObjectType input) {
                for (var field : input.getFieldDefinitions()) {
                    checkScalarReference(ctx, rebuiltAssembled, registered, reported,
                        typeName + "." + field.getName(), field.getType());
                }
            }
        }
        // The walk's schema still carries graphitron's own directives, which the emitted schema
        // does not publish, so only the others are checked.
        var generatorOnly = DeclaredDirectives.names();
        var directives = rebuiltAssembled.getDirectives().stream()
            .filter(dir -> !generatorOnly.contains(dir.getName()))
            .sorted(java.util.Comparator.comparing(GraphQLDirective::getName))
            .toList();
        for (var dir : directives) {
            for (var arg : dir.getArguments()) {
                String scalarName = referencedTypeName(arg.getType());
                if (scalarName == null
                    || ScalarTypeResolver.isSpecBuiltIn(scalarName)
                    || ScalarTypeResolver.isFederationNamespaceScalar(scalarName)) continue;
                checkScalarReference(ctx, rebuiltAssembled, registered, reported,
                    "@" + dir.getName() + "(" + arg.getName() + ":)", arg.getType());
            }
        }
    }

    /**
     * Registers a diagnostic when {@code type}'s named base is a scalar with no registration row.
     * At most one per missing scalar name ({@code reported} is the dedup): the fix is one
     * registration, and every coordinate referencing it would otherwise repeat the same report.
     *
     * <p>Scalar-hood is read three ways because a referenced scalar need not be in the schema at
     * all: an instance in the rebuilt schema settles it, a spec built-in name settles it without
     * one (the reported bug's exact shape, {@code Int} named by a synthesised {@code typeRef} on a
     * schema whose SDL never mentions it), and a federation-namespace name settles it for the
     * scalars Graphitron synthesises at emit time. Anything else is not this guard's business:
     * a dangling Object reference is {@link #rejectDanglingTypeReferences}' arm, and a name the
     * rebuilt schema resolves to a composite is registered or diagnosed on the type axis.
     */
    private static void checkScalarReference(
            BuildContext ctx, GraphQLSchema rebuiltAssembled, Set<String> registered,
            Set<String> reported, String coordinate, GraphQLType type) {
        String scalarName = referencedTypeName(type);
        if (scalarName == null || scalarName.startsWith("_") || registered.contains(scalarName)) return;
        boolean isScalar = rebuiltAssembled.getType(scalarName) instanceof GraphQLScalarType
            || ScalarTypeResolver.isSpecBuiltIn(scalarName)
            || ScalarTypeResolver.isFederationNamespaceScalar(scalarName);
        if (!isScalar) return;
        if (ctx.types.get(scalarName) instanceof UnclassifiedType) return;
        if (!reported.add(scalarName)) return;
        ctx.addDiagnostic(ValidationError.forType(scalarName,
            Rejection.invalidSchema(
                "scalar '" + scalarName + "' is referenced by '" + coordinate + "' in the schema "
                + "Graphitron is about to emit, but no scalar registration was resolved for it, so "
                + "the generated schema class would name it through a type reference with no "
                + "matching additionalType and assembly would fail with \"type " + scalarName
                + " not found in schema\". This is a generator defect rather than a schema-authoring "
                + "mistake: the surface referencing the scalar is one Graphitron synthesised. "
                + "Please report it."),
            null));
    }

    /**
     * Detects that every {@link OutputField} producer reaching the same SDL return-type name
     * agrees on its {@link DomainReturnType.Claim} sealed arm. Disagreement means the producers
     * put structurally different Java values at {@code env.getSource()} for the SDL return type's
     * child datafetchers; the generator commits to one source-Java-type per child-field coord at
     * emit time and does not branch on runtime source type, so a multi-producer disagreement
     * would feed a datafetcher generated against the other producer's record shape.
     *
     * <p>Only claims are compared. A {@link DomainReturnType.NoClaim} producer states that
     * nothing in the model names what it hands down, and unverifiable is not disagreeing, so it
     * is excluded from the comparison; the local grouping and participant helpers are declared
     * over {@link DomainReturnType.Claim} so that exclusion is a type fact rather than a filter
     * a later edit must remember. A no-claim producer stays in the rejection's participant list
     * when a real conflict fires: the author's first question is who else produces the type.
     *
     * <p>What remains enforced here is cross-arm: {@link DomainReturnType.Record} against
     * {@link DomainReturnType.TableRecord} against {@link DomainReturnType.Plain}, the
     * projection-vs-typed-record-vs-domain-object axis the arms exist to separate. Class identity
     * <em>within</em> the {@code Plain} arm for a class-backed SDL type is not this reduction's
     * job and never was reliably: it is enforced upstream by
     * {@link no.sikt.graphitron.rewrite.RecordBindingResolver}'s per-type binding fold, which
     * compares reflected {@code Class} identity and surfaces disagreement as
     * {@link Rejection.AuthorError.RecordBindingMultiProducer}.
     *
     * <p>Registers one {@link Rejection.AuthorError.MultiProducerDomainTypeDisagreement} per
     * conflict group on the schema's diagnostic channel ({@code ctx.addDiagnostic}), each naming
     * every participant; the validator drains the channel into compiler-style errors that fail
     * the build. Runs on the pre-promotion, pre-dangling field registry against the
     * assembled-schema SDL-Object axis. The data field on the conflict payload (if any) stays
     * classified as-is, since the validator halts the build before any generated code runs.
     */
    private static void collectDomainReturnTypeConflicts(BuildContext ctx) {
        Map<String, List<FieldCoordinates>> bySdlReturnType = new LinkedHashMap<>();
        for (var entry : ctx.fieldRegistry.entries().entrySet()) {
            if (!(entry.getValue() instanceof OutputField of)) continue;
            String sdlReturn = sdlReturnTypeName(ctx.schema, entry.getKey());
            if (sdlReturn == null) continue;
            bySdlReturnType.computeIfAbsent(sdlReturn, k -> new ArrayList<>()).add(entry.getKey());
        }
        for (var group : bySdlReturnType.entrySet()) {
            String sdlReturn = group.getKey();
            List<FieldCoordinates> coords = group.getValue();
            if (coords.size() < 2) continue;

            java.util.Map<DomainReturnType.Claim, List<FieldCoordinates>> byDomain = new LinkedHashMap<>();
            for (var coord : coords) {
                var of = (OutputField) ctx.fieldRegistry.get(coord);
                // Claims only: a NoClaim producer is not stating a disagreeing value, it is
                // stating that no fact names the value. The map's key type is what keeps that
                // exclusion from being a filter someone can drop.
                if (of.domainReturnType() instanceof DomainReturnType.Claim claim) {
                    byDomain.computeIfAbsent(claim, k -> new ArrayList<>()).add(coord);
                }
            }
            if (byDomain.size() < 2) continue;

            // Mixed-source reach: a type embedded as a nesting projection of a @table parent (a nesting
            // producer putting a generic jOOQ Record at env.getSource()) and also read through a class-
            // backed producer (an accessor producer putting the backing object there) legitimately
            // disagrees on the domain type. The per-coordinate source-shape dispatch handles both shapes,
            // so this is not a conflict; the unsupported jOOQ-record-carrier + nesting combination is
            // rejected separately by the validator's shape-set rule over the same reified fact.
            if (isSupportedMixedSourceReach(ctx, sdlReturn)) continue;

            List<Rejection.AuthorError.MultiProducerDomainTypeDisagreement.Participant> participants =
                new ArrayList<>(coords.size());
            for (var coord : coords) {
                var of = (OutputField) ctx.fieldRegistry.get(coord);
                participants.add(new Rejection.AuthorError.MultiProducerDomainTypeDisagreement.Participant(
                    of.parentTypeName(), of.name(), of.domainReturnType().toString()));
            }
            ctx.addDiagnostic(new ValidationError("<schema>",
                new Rejection.AuthorError.MultiProducerDomainTypeDisagreement(sdlReturn, participants),
                SourceLocation.EMPTY));
        }
    }

    /**
     * True when {@code typeName} is the supported mixed-source dual reach: a class-backed
     * {@link GraphitronType.ResultType} ({@code JavaRecordType} / {@code PojoResultType}) that is also
     * embedded as a {@code NestingField} projection of a {@code @table} parent. Such a type is reached
     * through both a generic jOOQ {@code Record} source and its backing object; the per-coordinate
     * source-shape dispatch serves both, so a {@link DomainReturnType} disagreement between the two
     * producers is expected rather than a conflict. The jOOQ-record-carrier variant is deliberately not
     * matched here (it is not class-backed), so it still reaches the validator's shape-set rejection.
     */
    private static boolean isSupportedMixedSourceReach(BuildContext ctx, String typeName) {
        var type = ctx.types.get(typeName);
        boolean classBacked = type instanceof no.sikt.graphitron.rewrite.model.GraphitronType.JavaRecordType
            || type instanceof no.sikt.graphitron.rewrite.model.GraphitronType.PojoResultType;
        if (!classBacked) return false;
        for (var field : ctx.fieldRegistry.entries().values()) {
            if (nestingReaches(field, typeName)) return true;
        }
        return false;
    }

    /**
     * Whether {@code field} reaches {@code typeName} with the generic-Record shape: a
     * {@code NestingField} embedding it (recursively), or a {@code @pivot} edge projecting it —
     * the pivot subselect's record is read by the same by-name slot fetchers, so a pivot +
     * class-backed producer disagreement is the same supported dual reach.
     */
    private static boolean nestingReaches(no.sikt.graphitron.rewrite.model.GraphitronField field, String typeName) {
        switch (field) {
            case no.sikt.graphitron.rewrite.model.ChildField.PivotField pf -> {
                if (pf.spec().projectionTypeName().equals(typeName)) return true;
            }
            case no.sikt.graphitron.rewrite.model.ChildField.BatchedPivotField bpf -> {
                if (bpf.spec().projectionTypeName().equals(typeName)) return true;
            }
            default -> { }
        }
        if (!(field instanceof no.sikt.graphitron.rewrite.model.ChildField.NestingField nf)) return false;
        if (nf.returnType().returnTypeName().equals(typeName)) return true;
        for (var child : nf.nestedFields()) {
            if (nestingReaches(child, typeName)) return true;
        }
        return false;
    }

    /**
     * Resolves the SDL return-type name (with list / non-null wrappers stripped) for a field coord
     * <em>only</em> when the unwrapped return is an SDL Object type. Scalars and enums are leaves
     * (no child datafetchers downstream of {@code env.getSource()}); interfaces and unions resolve
     * to a concrete implementation type at runtime, and the per-implementation classification
     * carries its own producer-agreement guarantees. The intent is the SDL-Object axis:
     * "all OutputField producers reaching SDL Object {@code P} agree on the Java type at
     * {@code env.getSource()} for {@code P}'s child datafetchers."
     */
    private static String sdlReturnTypeName(GraphQLSchema schema, FieldCoordinates coord) {
        var parent = schema.getObjectType(coord.getTypeName());
        if (parent == null) return null;
        var fieldDef = parent.getFieldDefinition(coord.getFieldName());
        if (fieldDef == null) return null;
        var unwrapped = graphql.schema.GraphQLTypeUtil.unwrapAll(fieldDef.getType());
        if (!(unwrapped instanceof graphql.schema.GraphQLObjectType obj)) return null;
        return obj.getName();
    }

    /**
     * Rejects every type whose name collides case-insensitively with another emit-producing
     * type. Graphitron emits one Java file per type-name stem, and GraphQL identifiers are
     * case-sensitive ({@code type Foo} and {@code type foo} parse as distinct types); on
     * case-insensitive filesystems (APFS, NTFS) the two map to the same filename and clobber each
     * other. Rather than introduce a content-suffix collision strategy, we reject at build time:
     * case-only collisions are an API-design smell, and graphitron pushes back rather than papering
     * over.
     *
     * <p>One case-folded pass over {@code ctx.typeRegistry.entries()}, skipping variants that do
     * not implement {@link EmitsPerTypeFile} ({@link
     * no.sikt.graphitron.rewrite.model.GraphitronType.ScalarType} and {@link UnclassifiedType}).
     * For each collision group of two or more members, every member's typed
     * {@link Rejection.InvalidSchema.CaseFoldCollision} rejection (naming the full group plus the
     * member's classifier-arm {@link Origin}) is registered as a build-time {@link ValidationError}
     * on the diagnostic channel; the colliding types keep their classified verdict and the
     * validator surfaces one error per member by draining the channel.
     *
     * <p>Every member is rejected (rather than first-wins) because there's no logical winner
     * between two SDL-declared types: silently picking one would tilt the schema's public surface
     * against the author. Synthesised Connection / Edge / PageInfo arms specialise the message to
     * hint at the {@code @asConnection(connectionName:)} fix.
     *
     * <p>{@link Locale#ROOT} for the fold; GraphQL identifiers are ASCII-only per the spec rule
     * {@code [_A-Za-z][_0-9A-Za-z]*} (no non-ASCII letters, no locale-dependent folding hazards).
     */
    private static void rejectCaseInsensitiveTypeCollisions(BuildContext ctx) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (var entry : ctx.typeRegistry.entries().entrySet()) {
            if (!(entry.getValue() instanceof EmitsPerTypeFile)) continue;
            String folded = entry.getKey().toLowerCase(Locale.ROOT);
            groups.computeIfAbsent(folded, k -> new ArrayList<>()).add(entry.getKey());
        }
        for (var group : groups.values()) {
            if (group.size() < 2) continue;
            for (String name : group) {
                GraphitronType existing = ctx.typeRegistry.get(name);
                Origin origin = switch (existing) {
                    case ConnectionType ignored -> Origin.SYNTH_CONNECTION;
                    case EdgeType ignored -> Origin.SYNTH_EDGE;
                    case PageInfoType ignored -> Origin.SYNTH_PAGE_INFO;
                    default -> Origin.SDL;
                };
                ctx.addDiagnostic(ValidationError.forType(name,
                    Rejection.caseFoldCollision(group, origin), existing.location()));
            }
        }
    }

    /**
     * The actionable tier of the {@code @table}-on-input deprecation signal. Walks every
     * {@code INPUT_OBJECT} that declares {@code @table} (read off {@code ctx.schema} applied
     * directives, like {@link #rejectNonIdNodeId}) and emits a non-fatal
     * {@link BuildWarning.NoRule} advisory per usage. No input is carved out: DELETE, INSERT, and
     * UPDATE all have field-relative write-target paths, so the warning fires on every
     * author-written {@code @table} input and names the per-verb replacement explicitly.
     *
     * <p>The message states that the directive <em>had no effect</em>, not only that it is
     * deprecated. Accept-and-ignore is behaviour-preserving against the schema but not against the
     * author's intent in one case: an input whose {@code @table} named a different table than the
     * consuming field resolves. Nothing else catches that, so the message is the whole mitigation
     * and has to say the directive was ignored alongside the replacement clause.
     *
     * <p>Runs post-classification rather than from {@link TypeBuilder#buildInputType}: the
     * per-verb wording needs the classified field registry to know who consumes the input, and
     * {@code buildInputType} is reached through a memoizing look-ahead, so emitting there would
     * make warning multiplicity a function of memo timing.
     *
     * <p>The plain {@link BuildWarning.NoRule} arm (not {@link BuildWarning.LintFinding}) is
     * deliberate: this is a deprecation announcement, not a lint-engine finding. The live
     * precedent for {@code NoRule} is the federation compound-key advisory in
     * {@link EntityResolutionBuilder}. It carries no fix: {@code NoRule} has no fix field, and
     * {@link no.sikt.graphitron.model.lint.LintFix#deleteBareAppliedDirective} gates on the
     * directive definition declaring no arguments, which {@code @table} does not satisfy.
     * The advisory still reaches the LSP as a warning squiggle, which projects every located
     * {@link BuildWarning} regardless of arm.
     */
    private static void emitTableOnInputDeprecationWarnings(BuildContext ctx) {
        Map<String, DmlKind> consumingVerbs = dmlConsumedInputTypes(ctx);
        for (var type : ctx.schema.getAllTypesAsList()) {
            if (!(type instanceof GraphQLInputObjectType input)) continue;
            if (!input.hasAppliedDirective(DIR_TABLE)) continue;
            String replacement = switch (consumingVerbs.get(input.getName())) {
                case DELETE -> " For the consuming `@mutation(typeName: DELETE)` field, set the write "
                    + "target with `@mutation(table: \"…\")` on the field, not with `@table` on the "
                    + "input type.";
                case INSERT, UPDATE, UPSERT -> " For the consuming `@mutation(typeName: "
                    + consumingVerbs.get(input.getName()) + ")` field, the write target is derived "
                    + "from the field's return type (a `@table` return, or a payload's "
                    + "`@table`-element data field); for an encoded-ID / scalar return, name it with "
                    + "`@mutation(table: \"…\")` on the field.";
                case null -> " This input's fields resolve against each consuming field's table, so "
                    + "filters and lookup args need no directive.";
            };
            ctx.addWarning(new BuildWarning.NoRule(
                "`@table` on input type '" + input.getName() + "' was ignored: an input's backing "
                + "table is derived from each consuming field, and the directive's `name:` argument "
                + "is never read. It is deprecated and will be rejected in a future release; remove "
                + "it now." + replacement,
                locationOf(input)));
        }
    }

    /**
     * The SDL input type each DML {@code @mutation} field consumes, mapped to the verb consuming it.
     * Drives the per-verb replacement clause on the {@code @table}-on-input deprecation warning; the
     * map selects wording only, it suppresses nothing. An input consumed by more than one verb keeps
     * the first, which is arbitrary but harmless: every arm points at the same field-relative
     * mechanism.
     *
     * <p>Reads the verb and its input off {@link OperationMember.Write.Dml} rather than off the
     * field leaf, so the four arms are the sealed verb set and the compiler checks exhaustiveness.
     * {@link MutationField.MutationRoutineWriteField} is deliberately absent: a routine write names
     * no input table, so an input consumed only by one falls through to the filter wording, which is
     * correct for it.
     */
    private static Map<String, DmlKind> dmlConsumedInputTypes(BuildContext ctx) {
        Map<String, DmlKind> consumed = new LinkedHashMap<>();
        for (var field : ctx.fieldRegistry.entries().values()) {
            if (!(field instanceof DmlWriteField dml)) continue;
            switch (dml.write()) {
                case OperationMember.Write.Insert w ->
                    consumed.putIfAbsent(w.input().typeName(), DmlKind.INSERT);
                case OperationMember.Write.Upsert w ->
                    consumed.putIfAbsent(w.input().typeName(), DmlKind.UPSERT);
                case OperationMember.Write.Update w ->
                    consumed.putIfAbsent(w.inputArg().inputTypeName(), DmlKind.UPDATE);
                case OperationMember.Write.Delete w ->
                    consumed.putIfAbsent(w.inputArg().inputTypeName(), DmlKind.DELETE);
            }
        }
        return consumed;
    }

    /**
     * Rejects every {@code @nodeId} application whose coordinate does not have an unwrapped
     * SDL type of {@code ID}. The SDL directive permits {@code @nodeId} on {@code FIELD_DEFINITION |
     * INPUT_FIELD_DEFINITION | ARGUMENT_DEFINITION} with no {@code ID} restriction, but every
     * decode/encode arm in the generator is gated on {@code "ID".equals(...)}; on a non-{@code ID}
     * coordinate the directive is silently dropped and the raw base64 wire String is bound undecoded,
     * a green build with a production failure.
     *
     * <p>Unlike its sibling reductions ({@link #rejectCaseInsensitiveTypeCollisions},
     * {@link #collectDomainReturnTypeConflicts}), this pass reads {@code ctx.schema} applied
     * directives rather than the classified registries: a dropped {@code @nodeId} leaves <em>no
     * trace</em> on the classified field (that absence is the bug), so there is nothing in the
     * registry to walk. {@link BuildContext} is a permitted raw-schema holder, so reading
     * {@code ctx.schema} here is sound. Registers a build-time diagnostic on the
     * shared channel that {@link GraphitronSchemaValidator} drains; it demotes no verdict.
     *
     * <p>The three {@code on} locations map onto the schema as: object/interface field definitions
     * ({@code FIELD_DEFINITION}, the encode side), their arguments ({@code ARGUMENT_DEFINITION}, a
     * decode side), and input-object fields ({@code INPUT_FIELD_DEFINITION}, the other decode side).
     */
    private static void rejectNonIdNodeId(BuildContext ctx) {
        for (var type : ctx.schema.getAllTypesAsList()) {
            switch (type) {
                case GraphQLObjectType obj -> {
                    for (var field : obj.getFieldDefinitions()) {
                        checkNodeIdFieldAndArguments(ctx, obj.getName(), field);
                    }
                }
                case GraphQLInterfaceType iface -> {
                    for (var field : iface.getFieldDefinitions()) {
                        checkNodeIdFieldAndArguments(ctx, iface.getName(), field);
                    }
                }
                case GraphQLInputObjectType input -> {
                    for (var field : input.getFieldDefinitions()) {
                        if (!field.hasAppliedDirective(DIR_NODE_ID)) continue;
                        String unwrapped = unwrappedTypeName(field.getType());
                        if ("ID".equals(unwrapped)) continue;
                        ctx.addDiagnostic(ValidationError.forField(
                            input.getName() + "." + field.getName(),
                            Rejection.invalidSchema(nonIdNodeIdMessage(unwrapped)),
                            locationOf(field)));
                    }
                }
                default -> { /* scalars, enums, unions carry no @nodeId-bearing coordinate */ }
            }
        }
    }

    /**
     * Checks a single object/interface field for a non-{@code ID} {@code @nodeId} (the encode side,
     * {@code FIELD_DEFINITION}) and each of its arguments (a decode side,
     * {@code ARGUMENT_DEFINITION}). Argument rejections attach to the parent field's qualified name
     * (the coordinate {@code UnclassifiedArg} surfaces on) and name the argument in the message.
     */
    private static void checkNodeIdFieldAndArguments(BuildContext ctx, String parentTypeName, GraphQLFieldDefinition field) {
        if (field.hasAppliedDirective(DIR_NODE_ID)) {
            String unwrapped = unwrappedTypeName(field.getType());
            if (!"ID".equals(unwrapped)) {
                ctx.addDiagnostic(ValidationError.forField(
                    parentTypeName + "." + field.getName(),
                    Rejection.invalidSchema(nonIdNodeIdMessage(unwrapped)),
                    locationOf(field)));
            }
        }
        for (var arg : field.getArguments()) {
            if (!arg.hasAppliedDirective(DIR_NODE_ID)) continue;
            String unwrapped = unwrappedTypeName(arg.getType());
            if ("ID".equals(unwrapped)) continue;
            ctx.addDiagnostic(ValidationError.forField(
                parentTypeName + "." + field.getName(),
                Rejection.invalidSchema("argument '" + arg.getName() + "': " + nonIdNodeIdMessage(unwrapped)),
                argLocation(arg)));
        }
    }

    /**
     * Rejects every misused {@code @asFacet} application. The rejection split follows a
     * definition-keyed / use-keyed axis: the binding checks (a facet must be a plain
     * {@code @field}-bound scalar/enum column, optionally through {@code @reference};
     * {@code @condition} / {@code @nodeId} bindings and {@code ID} fields are unsupported) are
     * authored-directive facts at the input type's member coordinate. Whether a facet surfaces
     * anywhere, and whether the connection surfacing it is one the facet aggregate is generated
     * for, are the store's defects ({@code FACET_SURFACED_NOWHERE},
     * {@code FACETED_CONNECTION_UNSUPPORTED}), judged per producing occurrence and stopping the
     * build before this walk runs.
     *
     * <p>Rejecting {@code ID} fields outright, rather than only {@code @nodeId} co-occurrence,
     * keeps the rule readable off the SDL: an {@code ID} field is where a node-id reading can arise
     * without a directive to point at, and a facet groups on a plain column. A narrower rule
     * would have to re-derive which readings are node ids to say which {@code ID} fields are
     * admissible.
     *
     * <p>A {@code @reference} facet adds three use-keyed checks per consuming carrier
     * ({@link #unsupportedReferenceFacetReason}): the carrier must read from a table, not a
     * {@code @routine}, that table must have a primary key, and no {@code @condition(override: true)}
     * may suppress the facet's own filter, whose join path the facet's counts follow.
     *
     * <p>The carrier scan is sourced off the connection-synthesis relation's directive-driven
     * rows (the validator mirrors the classifier: exactly the carriers the walk promoted are the
     * carriers whose filter inputs can surface facets), while the per-application binding checks
     * still read {@code ctx.schema} applied directives, like {@link #rejectNonIdNodeId}: the
     * promoter's facet walk skips malformed applications, so they leave no trace on the
     * classified model. Registers build-time diagnostics on the shared channel that
     * {@link GraphitronSchemaValidator} drains; it demotes no verdict.
     */
    private static void rejectFacetMisuse(BuildContext ctx, ConnectionSynthesisRelation connectionSynthesis) {
        // Per directive-driven carrier the facet aggregate is generated for: its facet names and
        // its reference facets. A carrier it is not generated for is the store's
        // FACETED_CONNECTION_UNSUPPORTED, so its reference facets are not judged here.
        String queryRootName = ctx.schema.getQueryType() != null
            ? ctx.schema.getQueryType().getName() : null;
        for (var row : connectionSynthesis.rows().values()) {
            if (!(row instanceof no.sikt.graphitron.rewrite.model.ConnectionSynthesis.DirectiveDriven)) {
                continue;
            }
            var obj = (GraphQLObjectType) ctx.schema.getType(row.parentTypeName());
            var field = obj.getFieldDefinition(row.fieldName());
            {
                String carrierCoordinate = obj.getName() + "." + field.getName();
                String unsupportedReason = unsupportedFacetCarrierReason(
                    ctx, obj, field, queryRootName, carrierCoordinate);
                var facetNamesOnCarrier = new LinkedHashSet<String>();
                var duplicateFacetNames = new LinkedHashSet<String>();
                var filterParamNameCounts = new LinkedHashMap<String, Integer>();
                for (var arg : field.getArguments()) {
                    if (GraphQLTypeUtil.unwrapAll(arg.getType()) instanceof GraphQLInputObjectType in) {
                        // Facet labels must be unique per carrier: each becomes one field on the
                        // synthesised <ConnName>Facets object (the promoter keeps the first and
                        // drops repeats so synthesis cannot crash; this is the named rejection).
                        for (var inputField : in.getFieldDefinitions()) {
                            filterParamNameCounts.merge(inputField.getName(), 1, Integer::sum);
                            if (!inputField.hasAppliedDirective(DIR_AS_FACET)) continue;
                            if (unsupportedReason == null) {
                                String referenceReason = unsupportedReferenceFacetReason(
                                    ctx, field, arg, inputField, carrierCoordinate);
                                if (referenceReason != null) {
                                    String coordinate = in.getName() + "." + inputField.getName();
                                    ctx.addDiagnostic(ValidationError.forField(coordinate,
                                        Rejection.invalidSchema("Field '" + coordinate + "': "
                                            + referenceReason),
                                        locationOf(inputField)));
                                }
                            }
                            if (!facetNamesOnCarrier.add(inputField.getName())) {
                                duplicateFacetNames.add(inputField.getName());
                                ctx.addDiagnostic(ValidationError.forField(carrierCoordinate,
                                    Rejection.invalidSchema("Field '" + carrierCoordinate
                                        + "': duplicate facet field name '" + inputField.getName()
                                        + "' across this connection's filter inputs; each facet "
                                        + "surfaces as one field on the synthesised facets object, "
                                        + "so names must be unique per carrier"),
                                    locationOf(field)));
                            }
                        }
                    } else {
                        filterParamNameCounts.merge(arg.getName(), 1, Integer::sum);
                    }
                }
                // A facet's name must be unique across the carrier's whole filter surface
                // (sibling input args' fields and top-level arguments): the facet fragments and
                // the generated condition method both key parameters by name, so a same-named
                // non-facet filter is irreducibly ambiguous at the emission boundary.
                for (var facetName : facetNamesOnCarrier) {
                    if (duplicateFacetNames.contains(facetName)) continue;
                    if (filterParamNameCounts.getOrDefault(facetName, 0) > 1) {
                        ctx.addDiagnostic(ValidationError.forField(carrierCoordinate,
                            Rejection.invalidSchema("Field '" + carrierCoordinate + "': facet '"
                                + facetName + "' shares its name with another filter argument or "
                                + "filter-input field on this connection; v1 requires a facet's "
                                + "name to be unique across the carrier's whole filter surface. "
                                + "Rename one of them"),
                            locationOf(field)));
                    }
                }
            }
        }
        for (var type : ctx.schema.getAllTypesAsList()) {
            if (!(type instanceof GraphQLInputObjectType input)) continue;
            for (var field : input.getFieldDefinitions()) {
                if (!field.hasAppliedDirective(DIR_AS_FACET)) continue;
                String reason = FacetFieldValidation.definitionKeyedRejection(field);
                if (reason == null) continue;
                String coordinate = input.getName() + "." + field.getName();
                ctx.addDiagnostic(ValidationError.forField(coordinate,
                    Rejection.invalidSchema("Field '" + coordinate + "': " + reason),
                    locationOf(field)));
            }
        }
    }

    /**
     * Why a consuming {@code @asConnection} carrier is outside the v1 facet emitter's scope,
     * or {@code null} when it is served. The v1 facet plan is built only by the root Query
     * single-table connection fetcher; child ({@code @splitQuery}) carriers and interface/union
     * elements paginate through emitters that bind no plan, so their facets would silently
     * resolve to null.
     */
    private static String unsupportedFacetCarrierReason(BuildContext ctx, GraphQLObjectType parent,
            GraphQLFieldDefinition field, String queryRootName, String carrierCoordinate) {
        if (!parent.getName().equals(queryRootName)) {
            return "consumer '" + carrierCoordinate + "' is not a root Query field";
        }
        var element = GraphQLTypeUtil.unwrapAll(field.getType());
        // The verdict and not the directive: a hop-less @routine read's element is bound to the
        // routine's result at the producing edge, so reading the SDL here would tell an author who
        // stopped restating the routine as a @table that their element is not table-backed.
        if (!(element instanceof GraphQLObjectType elementObj)
                || !(ctx.lookAheadVerdict(elementObj.getName())
                        instanceof GraphitronType.TableBackedType)) {
            return "consumer '" + carrierCoordinate
                + "' does not return a table-backed object element";
        }
        return null;
    }

    /**
     * Why a served carrier cannot count a {@code @reference}-bound facet on its filter argument
     * {@code arg}, or {@code null} when it can (or the field is not a well-formed reference facet;
     * a malformed one is reported by {@link #rejectFacetMisuse}). The facet's counts join its path
     * onto the carrier's table and count distinct carrier rows by its primary key, along the join
     * path its own filter term carries; a carrier lacking any of the three cannot serve it.
     */
    private static String unsupportedReferenceFacetReason(BuildContext ctx,
            GraphQLFieldDefinition carrier, GraphQLArgument arg,
            graphql.schema.GraphQLInputObjectField inputField, String carrierCoordinate) {
        if (!inputField.hasAppliedDirective(DIR_REFERENCE)
                || FacetFieldValidation.definitionKeyedRejection(inputField) != null) {
            return null;
        }
        String prefix = "a @reference facet joins its path onto the connection's table and counts "
            + "distinct rows by that table's primary key; ";
        if (carrier.hasAppliedDirective(DIR_ROUTINE)) {
            return null; // the store's FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED
        }
        var element = GraphQLTypeUtil.unwrapAll(carrier.getType());
        if (element instanceof GraphQLObjectType elementObj
                && ctx.lookAheadVerdict(elementObj.getName()) instanceof GraphitronType.TableBackedType tb
                && !tb.table().hasPrimaryKey()) {
            return prefix + "consumer '" + carrierCoordinate + "' returns rows of table '"
                + tb.table().tableName() + "', which has no primary key. Remove @reference or "
                + "@asFacet, or declare a primary key on the table";
        }
        var fieldCondition = ctx.readConditionDirective(carrier);
        var argCondition = ctx.readConditionDirective(arg);
        if ((fieldCondition != null && fieldCondition.override())
                || (argCondition != null && argCondition.override())) {
            String where = fieldCondition != null && fieldCondition.override()
                ? "on the field" : "on its argument '" + arg.getName() + "'";
            return "a @reference facet takes its join path from its own generated filter; consumer '"
                + carrierCoordinate + "' carries @condition(override: true) " + where + ", which "
                + "replaces that filter. Remove @reference or @asFacet, or the override";
        }
        return null;
    }

    private static String unwrappedTypeName(GraphQLType type) {
        return ((GraphQLNamedType) GraphQLTypeUtil.unwrapAll(type)).getName();
    }

    private static SourceLocation argLocation(GraphQLArgument arg) {
        var def = arg.getDefinition();
        return def != null ? def.getSourceLocation() : null;
    }

    private static String nonIdNodeIdMessage(String actualType) {
        return "@nodeId is only valid on a field/argument of type ID (got '" + actualType + "'). "
            + "Every @nodeId decode/encode arm is gated on the ID type, so on a non-ID coordinate the "
            + "directive is silently dropped and the raw base64 wire value is bound undecoded. Change "
            + "the type to ID, or remove @nodeId.";
    }

    /**
     * Rewrites a {@link SchemaProblem} that includes at least one undeclared federation
     * directive into a {@link ValidationError} list whose federation entries point at the
     * getting-started recipe. Returns {@code null} when no error names a federation directive,
     * letting the caller rethrow the original {@code SchemaProblem} unchanged.
     *
     * <p>Mixed-error trade-off: when a {@code SchemaProblem} contains both federation and
     * non-federation undeclared-directive entries, every error in the bag is converted to
     * {@link RejectionKind#INVALID_SCHEMA}, dropping the original exception type for the
     * non-federation half. This is intentional: we cannot keep the {@code SchemaProblem}
     * around (it is unrecoverable once unwrapped) and also throw {@code ValidationFailedException}
     * with the recipe-rewrap entries for the federation half. The chosen behaviour preserves
     * every error message; it loses only the original exception subtype distinction.
     */
    private static List<ValidationError> buildRecipeErrors(SchemaProblem e) {
        var errors = e.getErrors();
        boolean anyFed = false;
        var result = new ArrayList<ValidationError>();
        for (var err : errors) {
            var m = UNDECLARED_DIRECTIVE_PATTERN.matcher(err.getMessage());
            var locs = err.getLocations();
            var loc = (locs != null && !locs.isEmpty()) ? locs.get(0) : null;
            if (m.find() && FederationDirectiveNamesHolder.NAMES.contains(m.group(1))) {
                anyFed = true;
                result.add(new ValidationError(null,
                        no.sikt.graphitron.model.diagnostics.Rejection.invalidSchema(buildRecipeMessage(m.group(1))), loc));
            } else {
                result.add(new ValidationError(null,
                        no.sikt.graphitron.model.diagnostics.Rejection.invalidSchema(err.getMessage()), loc));
            }
        }
        return anyFed ? result : null;
    }

    private static String buildRecipeMessage(String directiveName) {
        return "Federation directive '@" + directiveName + "' is not declared. Pick one:\n"
                + "  (1) Open one of your .graphqls files with\n"
                + "      `extend schema @link(url: \"https://specs.apollo.dev/federation/v2.x\",\n"
                + "                           import: [\"@" + directiveName + "\", ...])`\n"
                + "  (2) Or declare it manually with `directive @" + directiveName + " ... on ...`.\n"
                + "See docs/manual/how-to/apollo-federation.adoc.";
    }

    private static void validateDirectiveSchema(BuildContext ctx) {
        assertDirective(ctx, DIR_TABLE, ARG_NAME);
        assertDirective(ctx, DIR_RECORD);
        assertDirective(ctx, DIR_DISCRIMINATE, ARG_ON);
        assertDirective(ctx, DIR_DISCRIMINATOR, ARG_VALUE);
        assertDirective(ctx, DIR_NODE, ARG_TYPE_ID, ARG_KEY_COLUMNS);
        assertDirective(ctx, DIR_NOT_GENERATED);
        assertDirective(ctx, DIR_MULTITABLE_REFERENCE);
        assertDirective(ctx, DIR_NODE_ID, ARG_TYPE_NAME);
        assertDirective(ctx, DIR_FIELD, ARG_NAME);
        assertDirective(ctx, DIR_REFERENCE, ARG_PATH);
        assertDirective(ctx, DIR_ERROR, ARG_HANDLERS);
        assertDirective(ctx, DIR_DEFAULT_ORDER);
        assertDirective(ctx, DIR_SPLIT_QUERY);
        assertDirective(ctx, DIR_SERVICE);
        assertDirective(ctx, DIR_EXTERNAL_FIELD);
        assertDirective(ctx, DIR_LOOKUP_KEY);
        assertDirective(ctx, DIR_TENANT_FAN_OUT);
        assertDirective(ctx, DIR_ORDER_BY);
        assertDirective(ctx, DIR_CONDITION);
        assertDirective(ctx, DIR_MUTATION, ARG_TYPE_NAME, ARG_MULTI_ROW, ARG_FAIL_ON_MISSING);
        assertDirective(ctx, DIR_AS_CONNECTION, ARG_DEFAULT_FIRST_VALUE, ARG_CONNECTION_NAME);
    }

    private static void assertDirective(BuildContext ctx, String name, String... args) {
        var def = ctx.schema.getDirective(name);
        if (def == null) {
            throw new IllegalStateException("Expected directive @" + name + " in schema but it was not found.");
        }
        var argNames = def.getArguments().stream()
            .map(GraphQLArgument::getName)
            .collect(Collectors.toSet());
        for (var arg : args) {
            if (!argNames.contains(arg)) {
                throw new IllegalStateException(
                    "Expected argument '" + arg + "' on directive @" + name + " but it was not found.");
            }
        }
    }
}

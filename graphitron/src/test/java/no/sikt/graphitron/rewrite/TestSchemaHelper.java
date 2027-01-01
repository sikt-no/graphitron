package no.sikt.graphitron.rewrite;

import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.model.schema.SchemaLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.grammar.NodeDeclaration;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaInputAttribution;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.schema.AttributedRegistry;

/**
 * Shared test helper that builds a {@link GraphitronSchema} from inline SDL,
 * loading Graphitron directive definitions from rewrite's own classpath resource.
 */
public final class TestSchemaHelper {

    /** The name of the schema file an inline capture writes. */
    private static final String STEM = "fixture";

    private static final String DIRECTIVES = loadDirectives();

    /**
     * Relay {@code Node} interface, injected into every test SDL as a harmless orphan unless the
     * test declares its own implementation. {@code @node} typeclassification requires the type
     * to {@code implements Node}; bundling the declaration here keeps test SDL focused on the
     * actual subject.
     */
    private static final String NODE_INTERFACE = "interface Node { id: ID! }\n";

    private TestSchemaHelper() {}

    /**
     * The attribution map for a fixture that handed the loader exactly {@code files}, as capture's
     * stamp lookup needs it: a source name the map does not resolve is a gap between the run's
     * inputs and what the parser handed back, and capture refuses to guess at one. Every file is a
     * {@code file} arm, because a source that reached a real parse necessarily is one.
     */
    public static java.util.Map<String, no.sikt.graphitron.model.schema.input.SchemaInput>
            attribution(java.nio.file.Path... files) {
        return no.sikt.graphitron.model.schema.input.SchemaInputAttribution.build(
            java.util.Arrays.stream(files)
                .map(no.sikt.graphitron.model.schema.input.SchemaInput::file)
                .toList());
    }

    public static GraphitronSchema buildSchema(String schemaText) {
        return buildSchema(schemaText, TestConfiguration.testContext());
    }

    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx) {
        TypeDefinitionRegistry registry = new SchemaParser().parse(prelude(schemaText) + schemaText);
        return GraphitronSchemaBuilder.build(registry, ctx);
    }

    /**
     * {@link #buildSchema(String, RunContext)} routing by its parent row's tenant each field
     * {@code rowTenants} names, to the parent's column naming it, as a run does off the store: the
     * answer a fact document in the shared population states, read once, never a store of the test's own.
     */
    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx, java.util.Map<String, String> rowTenants) {
        return buildSchema(schemaText, ctx, rowTenants, java.util.Map.of());
    }

    /**
     * {@link #buildSchema(String, RunContext, java.util.Map)} where the tenant fold also reads, below
     * each {@code @service} field, what the connection {@code storeConnections} states for it hands
     * down, read off a fact document as {@code rowTenants} is.
     */
    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx, java.util.Map<String, String> rowTenants,
            java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> storeConnections) {
        return buildSchema(schemaText, ctx, rowTenants, storeConnections, java.util.List.of());
    }

    /**
     * {@link #buildSchema(String, RunContext, java.util.Map, java.util.Map)} where the context-argument
     * classification folds the {@code contextKeys} the store states the {@code @service} and
     * {@code @condition} calls read, read off a fact document as {@code rowTenants} is.
     */
    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx, java.util.Map<String, String> rowTenants,
            java.util.Map<String, java.util.Set<no.sikt.graphitron.emit.ConnectionQuery.Outcome>> storeConnections,
            java.util.List<no.sikt.graphitron.emit.FillQuery.ContextKey> contextKeys) {
        TypeDefinitionRegistry registry = new SchemaParser().parse(prelude(schemaText) + schemaText);
        return GraphitronSchemaBuilder.buildBundle(AttributedRegistry.from(registry),
            GraphitronSchemaBuilder.assembleOrFail(no.sikt.graphitron.model.schema.SchemaAssembly.of(registry)),
            ctx, java.util.Set.of(), rowTenants, storeConnections, contextKeys).model();
    }

    /**
     * {@link #buildSchema(String, RunContext, java.util.Map)} where the tenant fold decides how
     * {@code Query.node} enters each node type {@code servedNodes} names, the nodes served by id read
     * off a fact document as {@code rowTenants} is.
     */
    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx, java.util.Map<String, String> rowTenants,
            java.util.Set<String> servedNodes) {
        TypeDefinitionRegistry registry = new SchemaParser().parse(prelude(schemaText) + schemaText);
        return GraphitronSchemaBuilder.buildBundle(AttributedRegistry.from(registry),
            GraphitronSchemaBuilder.assembleOrFail(no.sikt.graphitron.model.schema.SchemaAssembly.of(registry)),
            ctx, java.util.Set.of(), rowTenants, java.util.Map.of(), java.util.List.of(), java.util.Set.of(),
            java.util.List.of(), java.util.Set.of(), no.sikt.graphitron.emit.ConstructEmission.none(),
            no.sikt.graphitron.emit.EnumLiteralQuery.EnumLiterals.none(), java.util.Set.of(), servedNodes, java.util.Set.of()).model();
    }

    /**
     * {@link #buildSchema(String, RunContext)} leaving to the store the fields of every type
     * {@code constructs} says a {@code @construct} builds, as a run does: the walk classifies none of a
     * constructed type's fields, the store reading them whole.
     */
    public static GraphitronSchema buildSchema(String schemaText, RunContext ctx,
            no.sikt.graphitron.emit.ConstructEmission constructs) {
        TypeDefinitionRegistry registry = new SchemaParser().parse(prelude(schemaText) + schemaText);
        return GraphitronSchemaBuilder.buildBundle(AttributedRegistry.from(registry),
            GraphitronSchemaBuilder.assembleOrFail(no.sikt.graphitron.model.schema.SchemaAssembly.of(registry)),
            ctx, java.util.Set.of(), java.util.Map.of(), java.util.Map.of(), java.util.List.of(), java.util.Set.of(),
            java.util.List.of(), java.util.Set.of(), constructs).model();
    }

    /**
     * The build-time diagnostics rendered one per line as {@code coordinate: message}, for assertions
     * about a cause that is reported at the coordinate carrying it rather than on the consuming
     * field. Input-field failures are minted there, one located diagnostic per failure, while the
     * consuming field keeps a single rejection stating the consequence, so a test that wants the
     * cause text reads this and a test that wants the consequence reads the field's own rejection.
     *
     * <p>The coordinate is rendered from the {@link ValidationError} rather than read out of the
     * message because the typed sub-seal arms ({@code ReflectionError} and siblings) treat
     * {@code prefixedWith} as a no-op by design, so their message carries no coordinate prose.
     */
    public static String diagnosticMessages(GraphitronSchema schema) {
        return schema.diagnostics().stream()
            .map(d -> d.coordinate() + ": " + d.message())
            .collect(java.util.stream.Collectors.joining("\n"));
    }

    public static GraphitronSchemaBuilder.Bundle buildBundle(String schemaText) {
        return buildBundle(schemaText, TestConfiguration.testContext());
    }

    /**
     * The bundle a run produces for {@code schemaText}, with the emitted schema taken off a store
     * rather than off the walk that built the model beside it.
     *
     * <p>A run reads its emitted schema from the facts, so a fixture that read the walk's
     * synthesis was testing a producer the generator no longer uses. Every caller here goes
     * through this arm, which is why the migration is one method rather than the hundred-odd call
     * sites above it.
     *
     * <p>The capture is the cost, and it is per call. What a fixture gets back is what a run would
     * emit for the same document, which is the only version of this worth asserting against.
     */
    public static GraphitronSchemaBuilder.Bundle buildBundle(String schemaText, RunContext ctx) {
        var bundle = GraphitronSchemaBuilder.buildBundle(composedRegistry(schemaText), ctx);
        return new GraphitronSchemaBuilder.Bundle(bundle.model(), emitted(schemaText).schema(),
            bundle.federationLink(), bundle.usesOneOf(), bundle.decodeLedger(), bundle.columnBindings(),
            bundle.catalogWarnings());
    }

    /**
     * The bundle the walk builds for {@code schemaText}, its assembled schema the walk's own: the
     * schema a run hands reachability, the fact visitors and classification, which read graphitron's
     * directives. A case pinning those against the store reads this; the emitted schema holds only
     * what is published, so it carries none of the directives they read.
     */
    public static GraphitronSchemaBuilder.Bundle walkBundle(String schemaText) {
        return walkBundle(schemaText, TestConfiguration.testContext());
    }

    /** {@link #walkBundle(String)} under the run context {@code ctx}. */
    public static GraphitronSchemaBuilder.Bundle walkBundle(String schemaText, RunContext ctx) {
        return GraphitronSchemaBuilder.buildBundle(composedRegistry(schemaText), ctx);
    }

    /**
     * {@code schemaText} parsed with the prelude and composed with its federation {@code @link}, as
     * a run composes it: the definitions the link brings in are added, and a document that defines
     * one of them itself is refused with the exception the run fails with.
     */
    private static TypeDefinitionRegistry composedRegistry(String schemaText) {
        var registry = parseRegistryWithPrelude(schemaText);
        no.sikt.graphitron.model.schema.input.FederationLinkApplier.apply(registry);
        return registry;
    }

    /** What one capture yields the schema-shape renderers: the emitted schema and its enums' runtime names. */
    private record Emitted(graphql.schema.GraphQLSchema schema,
                           java.util.Map<String, no.sikt.graphitron.emit.EnumRuntimeNameQuery.Names> enumRuntimeNames) {}

    /**
     * What was already emitted in this JVM, keyed by the exact text captured.
     *
     * <p>The derivation is a function of that text and nothing else: the capture is handed the
     * document and no context, so two fixtures naming one schema get one answer. Without this a
     * module that builds a bundle per case boots a store per case, which the thread-confined
     * store's budget refuses and is right to: the boots it counts are the ones nobody meant to pay
     * for twice.
     */
    private static final java.util.Map<String, Emitted> EMITTED =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Each enum's values' runtime names for {@code schemaText}, from the capture
     * {@link #buildBundle(String)} takes its emitted schema off.
     */
    public static java.util.Map<String, no.sikt.graphitron.emit.EnumRuntimeNameQuery.Names> enumRuntimeNames(String schemaText) {
        return emitted(schemaText).enumRuntimeNames();
    }

    /** The emitted schema for {@code schemaText}, derived from a store captured over it. */
    private static Emitted emitted(String schemaText) {
        return EMITTED.computeIfAbsent(withNode(schemaText), TestSchemaHelper::deriveEmitted);
    }

    /** {@code schemaText} with the Relay {@code Node} interface the walk's prelude also gives it. */
    private static String withNode(String schemaText) {
        return (schemaText.contains("interface Node") ? "" : NODE_INTERFACE) + schemaText;
    }

    private static Emitted deriveEmitted(String captured) {
        // Into the population's pooled inline stores, never the thread's: a fixture that holds a
        // CapturedStore across its cases would have the rows it captured cleared out from under it.
        // The schema the capture synthesised over its composition, which is what a run emits; the
        // composition is what carries the definitions a federation link brings in.
        return FactGraphs.inline().read(STEM, captured, null, java.util.List.of(), graph -> {
            var assembly = graph.schema().synthesised().orElseThrow(() -> {
                var composition = graph.schema().written().composition();
                return composition instanceof no.sikt.graphitron.model.schema.input.LoadingRewrites.Outcome.Refused refused
                    ? refused.refusal().exception()
                    : new IllegalStateException("the capture synthesised no schema");
            });
            if (assembly instanceof no.sikt.graphitron.model.schema.SchemaAssembly.Assembled a) {
                return new Emitted(a.schema(), no.sikt.graphitron.emit.EnumRuntimeNameQuery.read(graph.handle()));
            }
            throw new IllegalStateException("the emitted registry did not assemble: " + assembly);
        });
    }

    /**
     * Runs {@code body} against a store captured over {@code schemaText}, for a fixture whose
     * subject is a relation the store states rather than a fold the builder used to carry. Captures
     * the same text {@link #buildBundle} does, prelude included, so a membership read here is the
     * one the bundle's own emission would see.
     */
    public static <T> T withStoreOver(String schemaText,
            java.util.function.Function<no.sikt.graphitron.model.read.StoreHandle, T> body) {
        return FactGraphs.inline().read(STEM, withNode(schemaText), null, java.util.List.of(),
            graph -> body.apply(graph.handle()));
    }

    /**
     * {@link #withStoreOver(String, java.util.function.Function)} captured against the catalog and the
     * test classpath {@code ctx} names, as a run captures it: for a fixture whose subject reads the
     * tables, such as the projection units.
     */
    public static <T> T withStoreOver(String schemaText, RunContext ctx,
            java.util.function.Function<no.sikt.graphitron.model.read.StoreHandle, T> body) {
        return FactGraphs.inline().read(STEM, withNode(schemaText),
            no.sikt.graphitron.model.test.CatalogInput.of(ctx), testClasspath(),
            graph -> body.apply(graph.handle()));
    }

    /**
     * The plan a run produces for {@code schemaText}, store-backed: capture fills a store against
     * the test catalog, the plan's producers read it, and the store closes behind them, the
     * relations it yielded being values.
     *
     * <p>The counterpart of {@link #buildSchema} for the plan tier, and the arm to reach for as
     * producers convert: a test whose subject is a relation read from the store gets nothing from
     * {@code EmitPlan.produceWithoutStore}, which plans that relation empty by construction.
     *
     * @param directory a temp directory the fixture is written into, typically a {@code @TempDir}
     */
    public static no.sikt.graphitron.plan.EmitPlan storeBackedPlan(java.nio.file.Path directory,
            String schemaText) {
        return storeBackedPlan(directory, schemaText, TestConfiguration.testContext());
    }

    /** {@link #storeBackedPlan(java.nio.file.Path, String)} under a context the caller names. */
    public static no.sikt.graphitron.plan.EmitPlan storeBackedPlan(java.nio.file.Path directory,
            String schemaText, RunContext ctx) {
        return storeBacked(directory, schemaText, ctx).plan();
    }

    /**
     * The store-backed plan a run produces for the fact document at {@code path}: the walk over the
     * schema the document composes, and the plan read off the document's graph in the population.
     */
    public static no.sikt.graphitron.plan.EmitPlan documentPlan(FactGraphs.Reader facts, String path) {
        var ctx = TestConfiguration.testContext();
        var bundle = walkBundle(no.sikt.graphitron.model.test.Scenario.load(path).composed(), ctx);
        return facts.read(path, graph -> no.sikt.graphitron.plan.EmitPlan.produce(bundle.model(),
            bundle.federationLink(), bundle.usesOneOf(), ctx.outputPackage(), graph.handle()));
    }

    /**
     * The compile-dependency graph a run projects for the fact document at {@code path}: its
     * store-backed plan and the fixed runtime classes, projected inside the read, since the projection
     * reads the store as the emitters do.
     */
    public static no.sikt.graphitron.rewrite.compile.PlanCompileGraph.Projection documentCompileGraph(
            FactGraphs.Reader facts, String path) {
        var ctx = TestConfiguration.testContext();
        var bundle = walkBundle(no.sikt.graphitron.model.test.Scenario.load(path).composed(), ctx);
        return facts.read(path, graph -> {
            var plan = no.sikt.graphitron.plan.EmitPlan.produce(bundle.model(), bundle.federationLink(),
                bundle.usesOneOf(), ctx.outputPackage(), graph.handle());
            return no.sikt.graphitron.rewrite.compile.PlanCompileGraph.project(plan,
                fixedRuntime(ctx.outputPackage(), graph.handle()),
                schemaShapes(bundle.model(), graph, ctx.outputPackage()), bundle.model(), graph.handle());
        });
    }

    /**
     * The fixed runtime classes a run over {@code store} writes whatever its vouchers:
     * the package's, and those of its lookups.
     */
    private static java.util.ArrayList<no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit> fixedRuntime(
            String outputPackage, no.sikt.graphitron.model.read.StoreHandle store) {
        var fixed = new java.util.ArrayList<>(
            no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.render(outputPackage));
        fixed.addAll(lookupUnits(outputPackage, store));
        return fixed;
    }

    /**
     * The key limits, the entity dispatch and the node fetcher a run over {@code store} writes for its
     * lookups. A fact document's store holds no output coordinates, which the node fetcher's members are
     * read against, so the two lookups stand here as their addresses over empty classes: what the compile graph and
     * these tests read of them is where they land and whether they are written.
     */
    private static java.util.List<no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit> lookupUnits(
            String outputPackage, no.sikt.graphitron.model.read.StoreHandle store) {
        var lookups = no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.keyLookups(store);
        var units = new java.util.ArrayList<>(no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter
            .renderKeyLimits(outputPackage, lookups));
        if (lookups.entities()) {
            var generator = no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator.CLASS_NAME;
            units.add(new no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit(
                no.sikt.graphitron.command.GlobalUnitKind.ENTITY_FETCHER_DISPATCH,
                new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).singleton(
                    no.sikt.graphitron.plan.GeneratedUnits.SUB_UTIL, generator),
                com.palantir.javapoet.TypeSpec.classBuilder(generator).build()));
        }
        if (lookups.nodes()) {
            var ref = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).queryNodeFetcher();
            units.add(new no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit(
                no.sikt.graphitron.command.GlobalUnitKind.QUERY_NODE_FETCHER, ref,
                com.palantir.javapoet.TypeSpec.classBuilder(ref.simpleName()).build()));
        }
        return units;
    }

    /**
     * The key limits and the node fetcher a generating run writes for the lookups of the fact document
     * at {@code path}, read inside the document's read as the run reads them.
     */
    public static java.util.List<no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit> documentLookupUnits(
            FactGraphs.Reader facts, String path) {
        var ctx = TestConfiguration.testContext();
        return facts.read(path, graph -> lookupUnits(ctx.outputPackage(), graph.handle()));
    }

    /**
     * {@link #documentCompileGraph}, with the voucher runtime and the store-rendered voucher fetchers
     * among the fixed runtime units, as a generating run of a graph that issues renders them.
     */
    public static no.sikt.graphitron.rewrite.compile.PlanCompileGraph.Projection issuingDocumentCompileGraph(
            FactGraphs.Reader facts, String path) {
        var ctx = TestConfiguration.testContext();
        var bundle = walkBundle(no.sikt.graphitron.model.test.Scenario.load(path).composed(), ctx);
        return facts.read(path, graph -> {
            var plan = no.sikt.graphitron.plan.EmitPlan.produce(bundle.model(), bundle.federationLink(),
                bundle.usesOneOf(), ctx.outputPackage(), graph.handle());
            var fixed = fixedRuntime(ctx.outputPackage(), graph.handle());
            fixed.addAll(no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter
                .renderVoucherRuntime(ctx.outputPackage()));
            fixed.add(new no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit(
                no.sikt.graphitron.command.GlobalUnitKind.VOUCHER_FETCHERS,
                new no.sikt.graphitron.plan.GeneratedUnits(ctx.outputPackage()).vouchers(),
                no.sikt.graphitron.emit.VoucherIssueEmitter.render(
                    no.sikt.graphitron.emit.VoucherIssueQuery.read(graph.handle()), ctx.outputPackage())));
            return no.sikt.graphitron.rewrite.compile.PlanCompileGraph.project(plan,
                fixed, schemaShapes(bundle.model(), graph, ctx.outputPackage()), bundle.model(), graph.handle());
        });
    }

    /** The schema class of each type {@code graph} publishes, as a run renders them over {@code model}. */
    private static java.util.List<no.sikt.graphitron.rewrite.generators.schema.SchemaShapeEmitter.Unit> schemaShapes(
            GraphitronSchema model, FactGraphs.FactGraph graph, String outputPackage) {
        var emitted = ((no.sikt.graphitron.model.schema.SchemaAssembly.Assembled)
            graph.schema().synthesised().orElseThrow()).schema();
        return no.sikt.graphitron.rewrite.generators.schema.SchemaShapeEmitter.render(model, emitted,
            no.sikt.graphitron.emit.PublishedTypeQuery.read(graph.handle()),
            no.sikt.graphitron.emit.EnumRuntimeNameQuery.read(graph.handle()),
            no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter.emit(model, outputPackage),
            outputPackage);
    }

    /** A store-backed plan and the rows a run reads beside it for its fetchers, read in the one capture window. */
    private record StoreBacked(no.sikt.graphitron.plan.EmitPlan plan,
                               no.sikt.graphitron.emit.RoutineWriteQuery.Rows routineWrites,
                               no.sikt.graphitron.emit.ErrorChannelRelation errorChannels,
                               no.sikt.graphitron.emit.OutboxQuery.Rows outboxes,
                               no.sikt.graphitron.emit.RecordAccessorQuery.Rows recordAccessors,
                               no.sikt.graphitron.emit.RootFrame.Rows rootFrames,
                               no.sikt.graphitron.emit.ServiceEmission services,
                               no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads,
                               java.util.Set<String> projectionSessions,
                               no.sikt.graphitron.emit.ConstructEmission constructs,
                               no.sikt.graphitron.emit.NestingFetchers nestingFetchers,
                               no.sikt.graphitron.emit.HeldReadQuery.Rows heldReads,
                               no.sikt.graphitron.emit.ErrorFieldQuery.Rows errorFields) {}

    private static StoreBacked storeBacked(java.nio.file.Path directory, String schemaText, RunContext ctx) {
        var bundle = walkBundle(schemaText, ctx);
        // The run's outbox block, the session handle its payload may read a member of, and the tenant
        // column are the configuration this capture carries over; everything else a context holds stays as the plan
        // tests have always seen it.
        var configuration = ctx.outboxConfig().isConfigured() || ctx.tenantColumn() != null
            ? new no.sikt.graphitron.model.run.SubjectConfig(java.util.Optional.empty(),
                java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.empty(),
                java.util.Optional.ofNullable(ctx.tenantColumn()), no.sikt.graphitron.model.lint.LintConfig.empty(),
                ctx.sessionStateConfig(), java.util.OptionalInt.empty(),
                ctx.outboxConfig())
            : no.sikt.graphitron.model.run.SubjectConfig.none();
        return FactGraphs.inline().read(STEM, withNode(schemaText),
            no.sikt.graphitron.model.test.CatalogInput.of(ctx), testClasspath(), configuration,
            graph -> {
                var services = no.sikt.graphitron.emit.ServiceEmission.read(graph.handle());
                var heldReads = no.sikt.graphitron.emit.HeldReadQuery.read(graph.handle());
                var plan = no.sikt.graphitron.plan.EmitPlan.produce(bundle.model(),
                    bundle.federationLink(), bundle.usesOneOf(), ctx.outputPackage(),
                    graph.handle(), no.sikt.graphitron.rewrite.FetcherOwnership.of(services,
                        no.sikt.graphitron.emit.ConstructEmission.none(),
                        no.sikt.graphitron.emit.ChildLoadQuery.Loads.none(), heldReads));
                // The projection units the run writes, as the generator decides them.
                var constructs = no.sikt.graphitron.emit.ConstructEmission.read(graph.handle());
                var stated = no.sikt.graphitron.emit.ProjectionQuery.read(graph.handle());
                var written = new java.util.LinkedHashMap<>(stated);
                written.keySet().retainAll(no.sikt.graphitron.emit.ProjectionEmitter.emitEvery(stated,
                    no.sikt.graphitron.emit.ProjectionQuery.reaches(graph.handle()), ctx.outputPackage()).keySet());
                return new StoreBacked(plan, no.sikt.graphitron.emit.RoutineWriteQuery.framed(graph.handle()),
                    no.sikt.graphitron.emit.ErrorChannelRelation.read(graph.handle()),
                    no.sikt.graphitron.emit.OutboxQuery.read(graph.handle()),
                    no.sikt.graphitron.emit.RecordAccessorQuery.read(graph.handle()),
                    no.sikt.graphitron.emit.RootFrame.Rows.framed(plan.rootReads(),
                        no.sikt.graphitron.emit.FrameQuery.read(graph.handle()),
                        no.sikt.graphitron.emit.ConnectionQuery.read(graph.handle()),
                        no.sikt.graphitron.emit.ConnectionQuery.tenantType(graph.handle())),
                    services,
                    no.sikt.graphitron.emit.ChildLoadQuery.read(graph.handle()),
                    no.sikt.graphitron.emit.ProjectionSessionQuery.read(graph.handle()),
                    constructs, no.sikt.graphitron.emit.NestingFetchers.of(written, constructs),
                    no.sikt.graphitron.emit.HeldReadQuery.read(graph.handle(), written.values(), constructs),
                    no.sikt.graphitron.emit.ErrorFieldQuery.read(graph.handle()));
            });
    }

    /**
     * The {@code *Fetchers} classes a run emits for {@code schemaText}, rendered through its own
     * store-backed plan.
     *
     * <p>The arm to reach for whenever the emission under test is one the plan dispatches on by row
     * presence. {@code TypeFetcherRenderTestSupport.generate(schema, outputPackage)} plans no store, so any
     * relation read from one comes back empty there, and a coordinate the classifier still calls a
     * routine write then meets a dispatch with no row to render from. That is the generator's own
     * drift guard firing, correctly, on a fixture that simply never opened a store.
     */
    public static java.util.List<com.palantir.javapoet.TypeSpec> storeBackedFetchers(
            java.nio.file.Path directory, String schemaText) {
        return storeBackedFetchers(directory, schemaText, TestConfiguration.testContext());
    }

    /** {@link #storeBackedFetchers(java.nio.file.Path, String)} under a context the caller names. */
    public static java.util.List<com.palantir.javapoet.TypeSpec> storeBackedFetchers(
            java.nio.file.Path directory, String schemaText, RunContext ctx) {
        var bundle = buildBundle(schemaText, ctx);
        var backed = storeBacked(directory, schemaText, ctx);
        var plan = backed.plan();
        return no.sikt.graphitron.rewrite.generators.TypeFetcherGenerator.generate(
            bundle.model(), bundle.assembled(), ctx.outputPackage(), plan.launchers(),
            plan.typeUnits().fetchers(), backed.errorFields(), backed.routineWrites(),
            backed.rootFrames(),
            backed.errorChannels(), backed.outboxes(), backed.recordAccessors(), backed.services(),
            backed.childLoads(), backed.projectionSessions().stream()
                .map(new no.sikt.graphitron.plan.GeneratedUnits(ctx.outputPackage())::typeClass)
                .collect(java.util.stream.Collectors.toUnmodifiableSet()),
            no.sikt.graphitron.emit.ConnectionKeyShape.none(), backed.constructs(), backed.nestingFetchers(),
            backed.heldReads());
    }

    /**
     * The test classpath read as the sakila example reads it: the sakila service and catalog modules as
     * reactor modules it declares, so their services and conditions are known, and the extended scalars
     * as a library it declares, so a {@code @scalarType} naming one is resolved. A capture of the example
     * schema reads its classpath this way.
     */
    public static java.util.List<no.sikt.graphitron.model.config.ClasspathEntry> sakilaExampleClasspath() {
        return testClasspath().stream()
            .map(e -> e.path().toString().contains("graphitron-sakila-")
                ? new no.sikt.graphitron.model.config.ClasspathEntry(e.path(),
                    no.sikt.graphitron.model.config.ClasspathEntry.Origin.REACTOR, null, null)
                : e.path().toString().contains("graphql-java-extended-scalars")
                ? new no.sikt.graphitron.model.config.ClasspathEntry(e.path(),
                    no.sikt.graphitron.model.config.ClasspathEntry.Origin.DECLARED, null, null)
                : e)
            .toList();
    }

    /**
     * The classpath capture reads the {@code code_} family from: the test classes' own root, read as
     * this build's own output the way a run reads it. What a rule reading a class's declared form
     * states is only worth something when the reading behind it is the real one.
     */
    public static java.util.List<no.sikt.graphitron.model.config.ClasspathEntry> testClasspath() {
        try {
            var root = java.nio.file.Path.of(TestSchemaHelper.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
            // The test classes are the project's own output; everything else the JVM was handed is
            // what they were compiled against, transitive as a run's classpath delivers it, so the
            // reading skips it and the ancestry a parameter's role rests on can still be read. The
            // jOOQ runtime is the exception, declared as a consumer declares it, so the chain above
            // a generated record is read and the record is known to be one.
            var jooq = java.nio.file.Path.of(org.jooq.Record.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toAbsolutePath().normalize();
            var entries = new java.util.ArrayList<no.sikt.graphitron.model.config.ClasspathEntry>();
            entries.add(new no.sikt.graphitron.model.config.ClasspathEntry(root,
                no.sikt.graphitron.model.config.ClasspathEntry.Origin.PROJECT, null, null));
            for (String element : System.getProperty("java.class.path")
                    .split(java.io.File.pathSeparator)) {
                var path = java.nio.file.Path.of(element).toAbsolutePath().normalize();
                if (!path.equals(root.toAbsolutePath().normalize())) {
                    entries.add(new no.sikt.graphitron.model.config.ClasspathEntry(path,
                        path.equals(jooq)
                            ? no.sikt.graphitron.model.config.ClasspathEntry.Origin.DECLARED
                            : no.sikt.graphitron.model.config.ClasspathEntry.Origin.TRANSITIVE,
                        null, null));
                }
            }
            return java.util.List.copyOf(entries);
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException("the test classes are not on a file path", e);
        }
    }

    /**
     * The node predicate over the default test context's jOOQ catalog. Test sites that drive
     * {@link SchemaReachability}, the fact traversal, or
     * {@link no.sikt.graphitron.model.schema.federation.KeyNodeSynthesiser} directly, rather than
     * through {@link GraphitronSchemaBuilder}, pass this so their seed set matches production's.
     */
    public static NodeDeclaration nodeDeclaration() {
        return nodeDeclaration(TestConfiguration.testContext());
    }

    /** {@link #nodeDeclaration()} against a caller-supplied context (a fixture jOOQ package). */
    public static NodeDeclaration nodeDeclaration(RunContext ctx) {
        return new NodeDeclaration(new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader()));
    }

    /**
     * Parses {@code schemaText} into a {@link TypeDefinitionRegistry} after prepending the
     * directives prelude and the Relay {@code Node} interface (when not already declared).
     * Exposed so sibling test helpers (e.g. snapshot builders for the classification
     * projection truth-table) can drive the same parser without round-tripping through
     * {@code buildBundle}.
     */
    public static TypeDefinitionRegistry parseRegistryWithPrelude(String schemaText) {
        return new SchemaParser().parse(prelude(schemaText) + schemaText);
    }

    private static String prelude(String schemaText) {
        String out = DIRECTIVES + "\n";
        if (!schemaText.contains("interface Node")) {
            out += NODE_INTERFACE;
        }
        return out;
    }

    /**
     * Number of lines the inline-test prelude prepends to {@code schemaText} before
     * graphql-java parses the combined document. Tests that pin a concrete
     * {@code SourceLocation.getLine()} against a fixture add this offset to the
     * carrier field's user-relative line number.
     */
    public static int preludeLineCount(String schemaText) {
        String p = prelude(schemaText);
        int n = 0;
        for (int i = 0; i < p.length(); i++) if (p.charAt(i) == '\n') n++;
        return n;
    }

    private static String loadDirectives() {
        try (InputStream is = SchemaLoader.class.getResourceAsStream("directives.graphqls")) {
            if (is == null) throw new IllegalStateException("directives.graphqls not found on classpath");
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}

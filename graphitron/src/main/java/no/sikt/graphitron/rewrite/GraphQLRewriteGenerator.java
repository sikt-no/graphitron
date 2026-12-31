package no.sikt.graphitron.rewrite;

import graphql.schema.GraphQLSchema;
import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter;
import no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator;
import no.sikt.graphitron.command.UnitRef;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.plan.EmitPlan;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.run.CapturedGraph;
import no.sikt.graphitron.model.run.CapturedSchema;
import no.sikt.graphitron.model.run.GraphIdentity;
import no.sikt.graphitron.model.run.SubjectConfig;
import no.sikt.graphitron.rewrite.compile.CompileDependencyGraph;
import no.sikt.graphitron.rewrite.compile.PlanCompileGraph;
import no.sikt.graphitron.model.derive.EntryDefectVerdict;
import no.sikt.graphitron.model.derive.StoreDetections;
import no.sikt.graphitron.model.derive.ClassifiedRun;
import no.sikt.graphitron.rewrite.generators.TypeFetcherGenerator;
import no.sikt.graphitron.model.lint.LintFindings;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.EmittedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.schema.SdlVerdicts;
import no.sikt.graphitron.model.schema.input.FederationLinkApplier;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaInputAttribution;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.emit.ErrorMappingsEmitter;
import no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronDevExecutorGenerator;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronFacadeGenerator;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronSchemaClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.InputRecordGenerator;
import no.sikt.graphitron.rewrite.generators.schema.SchemaSdlEmitter;
import no.sikt.graphitron.rewrite.generators.schema.SchemaShapeEmitter;
import no.sikt.graphitron.rewrite.generators.util.LightFetcherClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronConnectionInstrumentationGenerator;
import no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OneOfDirectiveSdlGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NestingCoordinatesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.grammar.NodeDeclaration;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.model.diagnostics.ValidationFailedException;
import no.sikt.graphitron.model.schema.AttributedRegistry;

/**
 * Entry point for the rewrite code-generation pipeline.
 *
 * <p>Parses the GraphQL schema with {@link GraphitronSchemaBuilder}, runs its list of
 * generators, and writes output to the configured output directory.
 *
 * <p><b>One body, four projections.</b> {@link #runPipeline} is the whole pipeline and the only
 * place its stages are named: synthesise over the schema capture assembled, classify, load the
 * jOOQ catalog, lint and validate, and (conditionally) emit the sources and project the compile
 * graph. Each public entry point is a
 * {@link Projection} of that one call: {@link #generate()}, {@link #validate()},
 * {@link #buildOutput()} and {@link #runPass()}. A pass calls exactly one of them.
 *
 * <p>An entry point that grows a front half of its own is the regression this shape exists to
 * prevent: two bodies duplicating the stages above is what let a stage added to one body go
 * silently missing from the other. Add a projection, not a pipeline.
 *
 * <p>Capturing is not one of them. The store is filled by its gatherers before any pass runs,
 * whoever orchestrates the run, and a goal that wants only the store never constructs this class.
 * Nor is reading the documents.
 */
public class GraphQLRewriteGenerator {
    static final Logger LOGGER = LoggerFactory.getLogger(GraphQLRewriteGenerator.class);

    private static final List<String> OWNED_SUBPACKAGES =
        List.of("", "util", "schema", "types", "conditions", "fetchers", "inputs",
            no.sikt.graphitron.plan.GeneratedUnits.SUB_ORDERS);

    /**
     * The owned sub-packages whose units land in sub-packages of their own, swept with those: the
     * order units, one package per jOOQ schema.
     */
    private static final java.util.Set<String> OWNED_WITH_SUBPACKAGES =
        java.util.Set.of(no.sikt.graphitron.plan.GeneratedUnits.SUB_ORDERS);

    private final RunContext ctx;
    private final StoreHandle store;

    /**
     * The two schemas the capture that filled {@link #store} built. The generator renders the
     * post-synthesis one; the written one it reads only for the walk, while the walk stands.
     */
    private final CapturedSchema schemas;

    /**
     * A generator over a store somebody else opened and filled.
     *
     * <p>It captures nothing, and the store is handed in rather than reached for so that this is
     * structural: a pass that cannot name a store's home and cannot open one cannot write facts
     * however its code is edited. Who fills it is the orchestrator's business, a mojo or a test,
     * and by the time this runs the facts are there, including on the paths where a stage refused
     * the author's document.
     *
     * <p>Sharing the store with the language server and the MCP server is the ordinary case rather
     * than a hazard: they are in one process, and what they disagree about is only how recently
     * they looked. The writers do hold transactions, a capture its whole round's, on the store's
     * one connection, so the dev loop's rounds take turns on it and its readers read through
     * connections of their own.
     */
    public GraphQLRewriteGenerator(RunContext ctx, StoreHandle store, CapturedSchema schemas) {
        this.ctx = ctx;
        this.store = Objects.requireNonNull(store, "store");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
    }

    /** A generator over a graph somebody captured, its store and its schema together. */
    public GraphQLRewriteGenerator(RunContext ctx, CapturedGraph captured) {
        this(ctx, captured.handle(), captured.schema());
    }

    /**
     * Runs the full code-generation pipeline: loads and attributes schema inputs, classifies,
     * validates, and writes all generated sources to the configured output directory.
     *
     * <p>Returns the run's {@link GenerationResult}: every compilation unit emitted and the subset
     * whose on-disk content changed. The idempotent writer computes that delta per file (it writes
     * only on a content mismatch); surfacing it lets the incremental compile engine recompile the
     * changed sub-closure instead of the whole tree. Callers that only need the write-to-disk side
     * effect may ignore the return value.
     */
    public GenerationResult generate() {
        var pass = runPipeline(Projection.GENERATE);
        logWarnings(pass.shown());
        logErrors(pass.errors());
        if (!pass.errors().isEmpty()) {
            throw new ValidationFailedException(pass.errors());
        }
        return pass.generation().result();
    }

    /**
     * The dev loop's pass: the only projection that unions the emitting and the reporting halves,
     * so one round of {@code graphitron:dev} is one generator run and one capture of the graph.
     * Emits every source, projects the {@link CompileDependencyGraph} the incremental compile
     * driver needs to compute the per-save recompile set, and produces the editor-facing
     * {@link BuildOutput} beside them. The graph is projected from the same {@link EmitPlan} this
     * run rendered from, so it is always consistent with the sources just written.
     *
     * <p>Never throws on a validator verdict: a rejected round returns its errors on
     * {@code output().report()} and an absent generation, which is what lets the same round both
     * refuse to emit and tell the editor why. Warnings are logged here (the dev console wants
     * them); the errors are not, the dev loop rendering {@code WatchErrorFormatter}'s grouped tree
     * from the returned report instead of a line per error.
     */
    public Pass runPass() {
        var pass = runPipeline(Projection.PASS);
        logWarnings(pass.shown());
        return new Pass(pass.output(), Optional.ofNullable(pass.generation()));
    }

    /**
     * One dev pass's two halves: the editor-facing {@link BuildOutput} (the diagnostics the store's
     * diagnostic relations are written from) and the {@link IncrementalGeneration} the compile driver reads.
     *
     * <p>The generation is present exactly when {@code output().report().errors()} is empty: a
     * rejected schema emits nothing and reports everything.
     */
    public record Pass(BuildOutput output, Optional<IncrementalGeneration> generation) {}

    /**
     * A {@link #runPass()} run's emitted half: the {@link GenerationResult} (emitted set + writer
     * delta + emitted {@link TypeSpec}s) paired with the {@link CompileDependencyGraph} projected from
     * the same plan. Together these are the raw material the dev-loop compile driver
     * reads: the graph and the ABI hashes derived from {@code result.emittedUnits()} decide which units a
     * save must recompile.
     */
    public record IncrementalGeneration(GenerationResult result, CompileDependencyGraph graph) {}

    /**
     * The result of a generation run: {@code emitted} is every source and resource path written or
     * confirmed this run (the orphan-sweep survivor set), {@code changed} is the subset of generated
     * {@code .java} compilation units whose content differed from disk and was (re)written. The
     * emitted SDL resource is reported in {@code emitted} but never in {@code changed}: it is not a
     * compilation unit, so it never feeds the recompile set.
     *
     * <p>{@code emittedUnits} and {@code changedUnits} are the same two sets keyed by fully-qualified
     * class name rather than path, and {@code emittedUnits} additionally carries the emitted
     * {@link TypeSpec} per unit. This is the raw material the incremental compile driver reads: the
     * FQCN keys are the graph's node identities (and the live set for the {@code .class} orphan sweep),
     * the {@link TypeSpec} values feed {@code AbiSignature.hash} for ABI-vs-body discrimination, and
     * {@code changedUnits} is the writer's delta by FQCN. Hashing is left to the consumer, so a
     * production {@code generate()} that ignores the result pays no ABI-hashing cost; retaining the
     * specs is a transient reference the run discards. The SDL resource is not a compilation unit and
     * appears in neither map.
     *
     * <p>{@code plan} is the {@link EmitPlan} the run rendered from, whole: every relation the
     * producers minted, never a re-derivation. The bidirectional closure oracle joins
     * {@code plan().launchers()} against {@code emittedUnits}, and the recompile graph is
     * projected from the same plan and from {@code fixedRuntime} and {@code schemaShapes}, the classes
     * the run wrote without planning them, so both read what the run actually rendered from.
     *
     * <p>{@code warnings} is what the run logged, for a later run that does nothing to show again.
     */
    public record GenerationResult(Set<Path> emitted, Set<Path> changed,
                                   Map<String, TypeSpec> emittedUnits, Set<String> changedUnits,
                                   EmitPlan plan, List<FixedRuntimeEmitter.Unit> fixedRuntime,
                                   List<SchemaShapeEmitter.Unit> schemaShapes,
                                   List<ShownWarning> warnings) {}

    /**
     * One warning as it is shown: its message, and where it sits, the source null where it sits
     * nowhere. The source is kept whole and shortened only when shown, by {@link #logWarnings}.
     */
    public record ShownWarning(String source, int line, int column, String message) {

        static ShownWarning of(String message, graphql.language.SourceLocation at) {
            return at == null || at.getSourceName() == null
                ? new ShownWarning(null, 0, 0, message)
                : new ShownWarning(at.getSourceName(), at.getLine(), at.getColumn(), message);
        }

        private static List<ShownWarning> of(List<BuildWarning> warnings, List<String> catalog,
                                             List<ValidationError> stored) {
            return Stream.of(
                    warnings.stream().map(w -> of(w.message(), w.location())),
                    catalog.stream().map(message -> of(message, null)),
                    stored.stream().map(w -> of(w.message(), w.location())))
                .flatMap(all -> all).toList();
        }
    }

    /**
     * Mutable per-run accumulator for the emitted set and the changed-file delta, tracked both by path
     * (for the {@code .java} sweep) and by FQCN (for the compile graph / recompile set). Kept internal;
     * {@link #runPipeline} converts it to the immutable {@link GenerationResult} it returns.
     */
    private static final class EmissionLog {
        private final Path directory;
        private final Set<Path> emitted = new LinkedHashSet<>();
        private final Set<Path> changed = new LinkedHashSet<>();
        private final Map<String, TypeSpec> emittedUnits = new LinkedHashMap<>();
        private final Set<String> changedUnits = new LinkedHashSet<>();

        /**
         * Records a compilation-unit write, folding its {@code changed} flag into both deltas.
         * A duplicate landing address is a hard failure: two families writing one FQCN would
         * clobber silently (second write wins) and surface as a missing-symbol error at the
         * consumer's javac, the failure class this guard exists to remove.
         */
        void record(String fqcn, TypeSpec spec, IdempotentWriter.Written result) {
            emitted.add(result.path());
            if (emittedUnits.putIfAbsent(fqcn, spec) != null) {
                throw new IllegalStateException(
                    "two generators landed a unit at '" + fqcn + "' in one run; the second write"
                    + " would silently clobber the first and fail at the consumer's compile");
            }
            if (result.changed()) {
                changed.add(result.path());
                changedUnits.add(fqcn);
            }
        }

        /** A log of the units written under {@code directory}, the run's source root. */
        EmissionLog(Path directory) {
            this.directory = directory;
        }

        /** Records an emitted path (e.g. the SDL resource) as present without touching the delta. */
        void add(Path path) {
            emitted.add(path);
        }
    }

    /**
     * The editor-facing products with nothing emitted: the {@link ValidationReport} carrying every
     * {@link ValidationError} and {@link BuildWarning} the validator produces on the classified
     * model. Same parse throughout;
     * the dev goal writes the report's two pre-fuse lists to the store's diagnostic relations, which
     * is where the language server reads them.
     *
     * <p>Two callers, both of which want the report without a tree: a consumer {@code .class}
     * change (a question for the diagnostics, not the generation) and a dev startup that was told to emit
     * nothing. A round that does emit takes {@link #runPass()} instead, which returns this same
     * output beside the generation; asking for both by calling both is what captured the graph
     * twice.
     *
     * <p>The validator runs but never throws on its output. The build-time pipeline
     * ({@link #validate()}, {@link #generate()}) is the surface that fails the build on validator
     * errors; this method packages them for the LSP instead, from the projection {@link #validate()}
     * reads.
     */
    public BuildOutput buildOutput() {
        return runPipeline(Projection.VALIDATE).output();
    }

    /**
     * A pass's reporting half: the {@link ValidationReport} the validator produces over the
     * classified model. Returned by
     * {@link #buildOutput()} on its own and by {@link #runPass()} beside the generation, both from
     * the one body, so the two cannot disagree about a round.
     *
     * <p>The two pre-fuse lists ride alongside the fused report for the diagnostic relations'
     * loaders, each carrying a partition the report cannot express once fused:
     * {@code walkErrors} is the walk's own error stream before the detection violations are
     * appended (so a detection-minted family is structurally absent from the residue loader's
     * input), and {@code warnings} is the suppression-filtered list the report was assembled
     * from (so stored lint rows are post-suppression survivors, never resurrected findings).
     */
    public record BuildOutput(ValidationReport report,
                              List<ValidationError> walkErrors, List<BuildWarning> warnings) {}

    /**
     * Runs schema loading, attribution, classification, and validation without writing any output.
     * Throws {@link ValidationFailedException} if validation errors are found.
     */
    public void validate() {
        var pass = runPipeline(Projection.VALIDATE);
        logWarnings(pass.shown());
        logErrors(pass.errors());
        if (!pass.errors().isEmpty()) {
            throw new ValidationFailedException(pass.errors());
        }
    }

    /**
     * The schema the walk classifies, having thrown if any stage refused the author's document.
     *
     * <p>Capture ran every stage and recorded its verdict, so this only pronounces. Each refusal
     * throws the exception it always threw, so the mojo's catch arms and the dev loop's one-line
     * parse report are unchanged.
     *
     * <p>The verdict comes from capture's assembly, which judged the composition before synthesis,
     * so no refusal blames the author for a declaration graphitron's own rewrite injected. The
     * schema returned is over the synthesised registry, assembled again only when synthesis added
     * something; a refusal there is graphitron's defect and fails the run as one.
     */
    private GraphQLSchema acceptedSchema(AttributedRegistry attributed) {
        var assembly = schemas.written().assembly();
        if (SdlVerdicts.of(attributed.read()).anyRefusal() || !assembly.errors().isEmpty()) {
            SchemaLoader.throwIfRejected(attributed.read());
            // Nothing above threw, so the refusal was assembly's own.
            GraphitronSchemaBuilder.assembleOrFail(assembly);
        }
        return GraphitronSchemaBuilder.assembleOrFail(attributed.injectedNames().isEmpty()
            ? assembly
            : SchemaAssembly.of(attributed.registry()));
    }


    /**
     * What the run makes of the facts: the warnings, the errors the store and the walk raise
     * together, and the plan where nothing refused.
     *
     * <p>A method rather than the body of a callback. It was the latter while a port decided when
     * the store was open around it; the store is simply held now, so this is ordinary code in the
     * order it runs.
     */
    private Captured capturedFrom(Projection projection, GraphitronSchema schema,
                                  AttributedRegistry attributed, GraphitronSchemaBuilder.Bundle bundle,
                                  boolean federationLink, String outputPackage,
                                  StoreDetections storeFacts,
                                  List<EmittedRegistry.TagNarrowing> narrowings,
                                  no.sikt.graphitron.emit.ServiceEmission services,
                                  no.sikt.graphitron.emit.ConstructEmission constructs,
                                  java.util.Set<String> vouchedRoutes,
                                  java.util.Set<String> participantRoots) {
        var warnings = withLintFindings(schema, attributed, store, narrowings);
        // The store owns validation, the walk's verdict being retired: on the voucher field Graphitron
        // mints, which the store owns whole, the walk's verdict is not asked, the store's defects being
        // the only refusals that field has. Which fields those are was read where the walk was handed
        // its registry.
        var storeOwned = attributed.storeOwned();
        // A @service is the store's whole: it wires the field at any depth, and judges the field, its
        // arguments and the input types only its arguments reach, so the walk's verdict there is not
        // asked either.
        var silenced = services.walkSilenced();
        // The child connections the store loads, read once over a store that refuses nothing, whose
        // reads it states whole, and handed to the participants the walk no longer reads and the plan.
        var childLoads = store == null || !storeFacts.violations().isEmpty()
            ? no.sikt.graphitron.emit.ChildLoadQuery.Loads.none()
            : no.sikt.graphitron.emit.ChildLoadQuery.read(store);
        // A participant on a table of its own whose every occurrence is a query root the page read
        // takes, or a child connection the store loads, is looked up by its join's key, the walk not
        // reading it, so the walk's refusal at the type is not asked either.
        var pageOnly = store == null || !storeFacts.violations().isEmpty()
            ? java.util.Set.<String>of()
            : no.sikt.graphitron.emit.DiscriminatedPageQuery.pageOnlyParticipants(store,
                no.sikt.graphitron.emit.RootQuery.read(store), childLoads.coordinates());
        // So is what the walk defers at such a participant's fields for the joined re-projection, a
        // route no occurrence of its interfaces takes.
        var pageOnlyFields = new java.util.HashSet<String>();
        if (!pageOnly.isEmpty()) {
            for (var type : schema.types().values()) {
                if (type instanceof no.sikt.graphitron.rewrite.model.GraphitronType.TableInterfaceType) {
                    schema.joinedTableReprojectionOf(type.name()).deferrals().stream()
                        .filter(deferral -> pageOnly.contains(deferral.typeName()))
                        .forEach(deferral -> pageOnlyFields.add(deferral.typeName() + "." + deferral.fieldName()));
                }
            }
        }
        // A child connection the store loads is the store's too, at every occurrence of its field.
        var walkErrors = new GraphitronSchemaValidator(coordinate -> services.owns(coordinate)
                || childLoadAt(childLoads, coordinate)).validate(schema).stream()
            .filter(error -> !storeOwned.contains(error.coordinate()))
            .filter(error -> error.coordinate() == null || !silenced.contains(error.coordinate()))
            .filter(error -> error.coordinate() == null || !pageOnly.contains(error.coordinate()))
            .filter(error -> error.coordinate() == null || !pageOnlyFields.contains(error.coordinate()))
            .toList();
        var fused = new ArrayList<>(walkErrors);
        fused.addAll(storeFacts.violations());
        // The decode-coverage rule, stated where its two operands meet and nowhere else: the
        // store's census of authored decoding @nodeId instructions, and the walk's own ledger of
        // what it did about each. See NodeIdDecodeCoverage. A violation is keyed by its use site and
        // attaches to the field there, so one under a service's arguments sits at the service and
        // is the store's to judge, the walk installing no decode for a field it does not emit. A field
        // the store owns whole is the store's in the same way, a root or a child over participants on
        // tables of their own among them: its read decodes each id per participant.
        fused.addAll(NodeIdDecodeCoverage.violations(
                storeFacts.nodeIdDecodeCoverage(), bundle.decodeLedger()).stream()
            .filter(error -> !silenced.contains(error.coordinate()))
            .filter(error -> !storeOwnedField(schema, error.coordinate()))
            .toList());
        var errors = List.copyOf(fused);
        if (!errors.isEmpty() || !projection.emit()) {
            return new Captured(walkErrors, errors, null, warnings);
        }
        GraphitronSchemaBuilder.requireVouchedRoutesBatched(schema, vouchedRoutes, childLoads);
        return new Captured(walkErrors, errors,
            EmitPlan.produce(schema, federationLink, bundle.usesOneOf(), outputPackage,
                store, FetcherOwnership.of(services, constructs, childLoads,
                    no.sikt.graphitron.emit.HeldReadQuery.read(store),
                    no.sikt.graphitron.emit.NestingFetchers.none(), participantRoots), childLoads), warnings);
    }

    private GraphIdentity graphIdentity() {
        return new GraphIdentity(ctx.graphName(), ctx.basedir());
    }

    /** The configuration capture transcribes about this run's graph, read off the context. */
    private SubjectConfig subjectConfig() {
        return SubjectConfig.of(ctx);
    }

    /**
     * Which of the body's optional halves one entry point wants. The four constants are the four
     * public entry points, stated here rather than spelled at each call so the difference between
     * the projections is one table a reader can hold at once. Everything not switched on here runs
     * on every pass, because every pass needs it: one read, one assembly, one classification, one
     * jOOQ load, and the verdict.
     *
     * @param emit        run the plan, the renderers, the writer, the orphan sweep and the SDL resource
     * @param compileGraph project the {@link CompileDependencyGraph} the dev compile driver reads
     */
    private record Projection(boolean emit, boolean compileGraph) {
        /** {@code GenerateMojo}: the emitted tree and nothing the dev loop or the editor wants. */
        static final Projection GENERATE = new Projection(true, false);

        /**
         * {@code ValidateMojo} and the editor's diagnostics: the verdict, no output of any kind. The
         * mojo throws on it, {@link #buildOutput()} reports it.
         */
        static final Projection VALIDATE = new Projection(false, false);

        /** The dev loop's pass: both halves at once, which is the whole point of it. */
        static final Projection PASS = new Projection(true, true);
    }

    /**
     * What one pass computed, before an entry point decides what to do with it. The generation is
     * null exactly when this pass did not emit: either the projection asked for no emission, or the
     * validator rejected the schema and there was nothing to emit.
     *
     * <p>{@code storedWarnings} are the store's warning-severity defects, carried beside the
     * {@code warnings} as {@code walkErrors} is beside {@code errors}: logged where the warnings are
     * and never one of them, so they are not written back as findings and the editor shows each once,
     * through the defect's own entry in the diagnostic view. {@code catalogWarnings} are what the jOOQ
     * catalog could not use, kept apart for the same reason: the store has a defect of its own for a
     * bound table whose node metadata cannot be read.
     */
    private record PassProducts(List<ValidationError> walkErrors,
                                List<ValidationError> errors, List<BuildWarning> warnings,
                                List<String> catalogWarnings, List<ValidationError> storedWarnings,
                                IncrementalGeneration generation) {

        /** Every warning in the form and order the build shows them. */
        List<ShownWarning> shown() {
            return ShownWarning.of(warnings, catalogWarnings, storedWarnings);
        }

        /** The editor-facing projection of these products, fusing the report the LSP reads. */
        BuildOutput output() {
            return new BuildOutput(ValidationReport.from(errors, warnings),
                walkErrors, warnings);
        }
    }

    /**
     * What the capture window produced: the walk's own error stream, that stream fused with the
     * store-backed detections' violations, and the plan, or null where the errors stopped it (or
     * the projection wanted no emission). A value rather than a throw, because the products the
     * caller wants beside the verdict are computed by the time it is pronounced, and a validated
     * schema and a rejected one differ only in whether a plan came back.
     */
    private record Captured(List<ValidationError> walkErrors, List<ValidationError> errors,
                            EmitPlan plan, List<BuildWarning> warnings) {}

    /**
     * The schema this run emits: capture's post-synthesis schema.
     *
     * <p>Present whenever the written schema was accepted, both needing the composition. A
     * rejection is not an author error: the written schema assembled, so a post-synthesis one that
     * does not is the derivation disagreeing with itself, and is raised as graphitron's defect.
     */
    private GraphQLSchema emittedSchema() {
        var assembly = schemas.synthesised().orElseThrow();
        if (assembly instanceof SchemaAssembly.Assembled assembled) {
            return assembled.schema();
        }
        var rejected = (SchemaAssembly.Rejected) assembly;
        throw new IllegalStateException("the emitted registry derived from the store did not "
            + "assemble, though the authored corpus did: "
            + rejected.errors().stream().limit(3)
                .map(e -> e.errorClass() + " " + e.message()).toList());
    }

    /** The scalars {@code emitted} holds, each of which the schema class registers. */
    private static Set<String> scalarNames(GraphQLSchema emitted) {
        return emitted.getAllTypesAsList().stream()
            .filter(graphql.schema.GraphQLScalarType.class::isInstance)
            .map(graphql.schema.GraphQLNamedType::getName)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * The store's warning-severity defects, each in the message the build's errors take: logged by
     * the build, read by the editor and the MCP server off the diagnostic view, one statement apiece.
     */
    private List<ValidationError> storedWarnings() {
        return EntryDefectVerdict.rows(store.dsl(), store.graphName(), "warning").stream()
            .map(EntryDefectVerdict::error)
            .toList();
    }

    /**
     * The store's error-severity defects as build errors. A class a code reference names that the
     * reading did not read, or a supertype it did not read, is explained from the classpath: the
     * dependency that carries it and that the module does not declare, which the defect itself
     * cannot know.
     */
    private List<ValidationError> storedRefusals() {
        var nameability = new ClasspathNameability(ctx.classpathRoots());
        return EntryDefectVerdict.rows(store.dsl(), store.graphName()).stream()
            .map(row -> EntryDefectVerdict.error(row, switch (row.code()) {
                case "CODE_REFERENCE_CLASS_NOT_READ", "CLASS_SUPERTYPE_NOT_READ" -> row.detail() != null
                    && nameability.verdictFor(row.detail())
                        instanceof ClasspathNameability.Verdict.Rejected rejected
                    ? rejected.reason()
                    : null;
                case "ARGMAPPING_KEY_COLUMN_UNRESOLVED" -> EntryDefectVerdict.keyColumns(store.dsl(), store.graphName(), row);
                default -> null;
            }))
            .toList();
    }

    /**
     * The pipeline. Every public entry point runs this body and projects what it wants out of the
     * result; see the class javadoc for why there is one body rather than one per entry point.
     */
    private PassProducts runPipeline(Projection projection) {
        var jooq = new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader());
        var attributed = AttributedRegistry.of(schemas.written(), jooq, store);
        // A document the loading rewrites refuse is refused as that, before its entries are judged.
        var accepted = acceptedSchema(attributed);
        // The store's verdict comes next: a graph it refuses is not classified, so an author meets
        // the stored defect and never the walk's account of the same fault.
        var refused = storedRefusals();
        var storedWarnings = storedWarnings();
        if (!refused.isEmpty()) {
            return new PassProducts(List.of(), refused,
                suppressed(storeWarnings(store, schemas.narrowings())), catalogWarnings(jooq, List.of()),
                storedWarnings, null);
        }
        // The @service fetchers the store emits, read once on a graph it accepts: the walk leaves the
        // fields it owns to it, and the fetcher generator emits them in the classified ones' place.
        var services = no.sikt.graphitron.emit.ServiceEmission.read(store);
        // The @construct fields and the types they build: the walk leaves the built types' fields to the store.
        var constructs = no.sikt.graphitron.emit.ConstructEmission.read(store);

        // The fields the store routes by their parent entity's voucher, which the walk splits and the
        // plan is checked against once the store's child loads are read.
        var vouchedRoutes = no.sikt.graphitron.emit.VoucherRouteQuery.read(store);
        // The roots over participants on tables of their own the store reads whole, each rendered off the
        // store's read.
        var participantRoots = no.sikt.graphitron.emit.RootQuery.participantRoots(
            no.sikt.graphitron.emit.RootQuery.read(store));
        var assembled = emittedSchema();
        var bundle = GraphitronSchemaBuilder.buildBundle(attributed, accepted, ctx,
            no.sikt.graphitron.emit.AuthoredTenantsQuery.read(store),
            no.sikt.graphitron.emit.RowTenantsQuery.read(store),
            no.sikt.graphitron.emit.ConnectionQuery.storeOwnedOutcomes(store),
            no.sikt.graphitron.emit.FillQuery.contextKeys(store),
            no.sikt.graphitron.emit.GeneratedScalarQuery.read(store).names(),
            no.sikt.graphitron.emit.NodeIdEncoderQuery.readForeign(store),
            vouchedRoutes,
            constructs,
            no.sikt.graphitron.emit.EnumLiteralQuery.read(store),
            scalarNames(assembled),
            no.sikt.graphitron.emit.ServedNodesQuery.read(store),
            no.sikt.graphitron.emit.FederationScalarQuery.read(store));
        var schema = bundle.model();
        boolean federationLink = bundle.federationLink();

        // Where the run writes, which a generating run's configuration states and a validating one's
        // does not, so only a pass that emits asks.
        var written = projection.emit() ? GraphConfiguration.written(store) : null;
        String outputPackage = written == null ? null : written.outputPackage();

        // The store's detections feed the verdict, and the plan is produced only for a schema the
        // verdict accepts, before the per-type generators that read its launcher rows.
        var storeFacts = StoreDetections.over(store.dsl(), store.graphName(), ClassifiedRun.present());
        // The record getters the VALIDATION pre-step checks a jOOQ record's columns through.
        var recordAccessors = no.sikt.graphitron.emit.RecordAccessorQuery.read(store);
        var captured = capturedFrom(projection, schema, attributed, bundle, federationLink,
            outputPackage, storeFacts, schemas.narrowings(), services, constructs, vouchedRoutes, participantRoots);

        var warnings = captured.warnings();
        var catalogWarnings = catalogWarnings(jooq, bundle.catalogWarnings());
        if (captured.plan() == null) {
            return new PassProducts(captured.walkErrors(), captured.errors(), warnings, catalogWarnings,
                storedWarnings, null);
        }
        var plan = captured.plan();

        // The tenant key type read off the catalog's tenant column types every tenant-keyed
        // runtime surface when <tenantColumn> is configured; null keeps the erased Object shape.
        var tenantKeyType = schema.tenantScopes() instanceof no.sikt.graphitron.rewrite.model.TenantScopes.Configured configuredTenancy
            ? configuredTenancy.tenantType()
            : null;
        // The connection key's shape, decided once here and handed to the generators that write, read
        // or key by it, the walk's fetchers among them: its tenant part from the tenant key type above,
        // its vouched-for parts from what the store says the graph's @accept fields vouch for.
        var connectionKeyShape = no.sikt.graphitron.emit.ConnectionKeyShape.read(store, tenantKeyType);
        no.sikt.graphitron.emit.ConnectionQuery.requireTenancyAgrees(store,
            schema.tenantScopes() instanceof no.sikt.graphitron.rewrite.model.TenantScopes.Configured);

        // The root reads that run in the frame, read off the plan's one root verdict beside each
        // read's frame and stored connection.
        var rootFrames = no.sikt.graphitron.emit.RootFrame.Rows.framed(plan.rootReads(),
            no.sikt.graphitron.emit.FrameQuery.read(store), no.sikt.graphitron.emit.ConnectionQuery.read(store),
            no.sikt.graphitron.emit.ConnectionQuery.tenantType(store));
        // The dispatch tables and the containers whose type choice the schema class wires, read once
        // for both units so the two cannot disagree on which containers have one.
        var errorMappings = no.sikt.graphitron.emit.ErrorMappingsQuery.read(store);
        var outboxes = no.sikt.graphitron.emit.OutboxQuery.read(store);
        var sessionIdentity = no.sikt.graphitron.emit.SessionIdentityRows.read(store);
        // The nesting fields of the units the store emits, read off the store as their fetchers' emitter
        // groups them, one fetcher per field, for the fetchers classes and their registrations alike.
        var flip = plan.projections().flip();
        var nestingFetchers = no.sikt.graphitron.emit.NestingFetchers.of(
            no.sikt.graphitron.emit.ProjectionQuery.read(store), flip::flips, flip.constructs());
        // The fields of the @error types the plan commits a fetchers class for, for the classes and the
        // schema class's registrations alike.
        var errorFields = no.sikt.graphitron.emit.ErrorFieldQuery.read(store).of(schema.errorTypes().keySet());
        // The fields read off the object their parent holds, for the classes and the registrations alike.
        var heldReads = no.sikt.graphitron.emit.HeldReadQuery.read(store);
        // The child connections, lists and records the store loads, read off the store by the fetchers
        // classes and their registrations alike.
        var childLoads = no.sikt.graphitron.emit.ChildLoadQuery.read(store);
        // The projection units of the types whose projection reads the session, read off the store by the
        // walk's projection units and the launchers calling them alike, so a call hands dsl to exactly the
        // units taking it.
        var sessionUnits = no.sikt.graphitron.emit.ProjectionSessionQuery.read(store).stream()
            .map(new no.sikt.graphitron.plan.GeneratedUnits(outputPackage)::typeClass)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        var fetcherClasses = TypeFetcherGenerator.generate(schema, assembled, outputPackage,
            plan.launchers(), plan.typeUnits().fetchers(), errorFields,
            no.sikt.graphitron.emit.RoutineWriteQuery.framed(store),
            rootFrames,
            no.sikt.graphitron.emit.ErrorChannelRelation.read(store),
            outboxes,
            recordAccessors,
            services,
            childLoads,
            sessionUnits,
            connectionKeyShape,
            flip,
            nestingFetchers,
            heldReads);
        // One schema class per published type. The registerFetchers bodies say which types register a
        // fetcher, so a class carries the method exactly where the schema class calls it.
        var fetcherBodies = FetcherRegistrationsEmitter.emit(schema, outputPackage,
            FetcherOwnership.of(services, constructs, childLoads, heldReads, nestingFetchers,
                participantRoots));
        var publishedTypes = no.sikt.graphitron.emit.PublishedTypeQuery.read(store);
        var schemaShapes = SchemaShapeEmitter.render(schema, assembled, publishedTypes,
            no.sikt.graphitron.emit.EnumRuntimeNameQuery.read(store), fetcherBodies, outputPackage);

        EmissionLog emittedThisRun = new EmissionLog(written.sources());
        // The representative tenant column, rendered beside the key type: its DataType and
        // converter decide which tenant spellings are one key at runtime.
        var tenantColumn = schema.tenantScopes() instanceof no.sikt.graphitron.rewrite.model.TenantScopes.Configured representative
            ? CodeBlock.of("$T.$L.$L",
                CatalogRefs.constantsClass(representative.tenantTable()),
                representative.tenantTable().javaFieldName(), representative.tenantColumn().javaName())
            : null;
        // What the graph does with vouchers, read once off the stored voucher keys and handed to every
        // generator the answer changes: the voucher runtime and the runtime's keys where it issues or
        // accepts, the per-operation issuers where it issues.
        var voucherRoles = no.sikt.graphitron.emit.VoucherRuntime.roles(store);

        // The global command relation: the core decided the family membership (the federation
        // @oneOf gate, the entity-dispatch and dev-executor gates, the session-hook
        // unit) when it produced the plan; the shell folds over the rows, rendering each family
        // and landing every unit at the address its row committed. What the fold does not absorb
        // stays deliberately shell-side: per-family argument assembly (including tenantKeyType,
        // a javapoet TypeName the plan must not hold), and the generators' own model reads. The
        // per-type-emitting families below fold over the type-unit relation's rows the same way.
        // Which of the two key-list lookups the build has, read once. The entity dispatch, the node fetcher, the limits on their keys and the class asking them
        // are written exactly where the lookups are, and the runtime and its instrumentation carry the
        // limits for the same answer.
        var keyLookups = FixedRuntimeEmitter.keyLookups(store);
        var fixedRuntime = new ArrayList<>(FixedRuntimeEmitter.render(store, voucherRoles, keyLookups));
        // The entity dispatch is written among them but rendered here, its tenant routing still the walk's.
        if (keyLookups.entities()) {
            var entities = no.sikt.graphitron.emit.EntityKeyQuery.read(store);
            var dispatch = EntityFetcherDispatchClassGenerator.generate(entities,
                entityTenantRouting(schema, tenantKeyType, entities), connectionKeyShape, outputPackage);
            fixedRuntime.add(new FixedRuntimeEmitter.Unit(
                no.sikt.graphitron.command.GlobalUnitKind.ENTITY_FETCHER_DISPATCH,
                new no.sikt.graphitron.plan.GeneratedUnits(outputPackage).singleton(
                    no.sikt.graphitron.plan.GeneratedUnits.SUB_UTIL, EntityFetcherDispatchClassGenerator.CLASS_NAME),
                dispatch.getFirst()));
        }
        // The schema class calls the registration of each store-rendered class that registers its own
        // fields: the connections and their facets, and the voucher fields where the graph issues.
        var registrars = java.util.stream.Stream.of(no.sikt.graphitron.command.GlobalUnitKind.CONNECTIONS,
                no.sikt.graphitron.command.GlobalUnitKind.FACETS,
                no.sikt.graphitron.command.GlobalUnitKind.VOUCHER_FETCHERS)
            .flatMap(kind -> fixedRuntime.stream().filter(unit -> unit.kind() == kind))
            .map(unit -> com.palantir.javapoet.ClassName.get(unit.ref().packageName(), unit.ref().simpleName()))
            .toList();
        // And the store-rendered generated scalars' registration, where the graph declares one; the
        // schema class's own scalar loop leaves those scalars to it.
        var generatedScalars = fixedRuntime.stream()
            .filter(unit -> unit.kind() == no.sikt.graphitron.command.GlobalUnitKind.GENERATED_SCALARS)
            .map(unit -> com.palantir.javapoet.ClassName.get(unit.ref().packageName(), unit.ref().simpleName()))
            .findFirst().orElse(null);
        var generatedScalarNames = no.sikt.graphitron.emit.GeneratedScalarQuery.read(store).names();
        // The schema class wires the entity dispatch exactly where its unit is written.
        boolean entityDispatch = keyLookups.entities();
        for (GlobalCommand command : plan.globals()) {
            writeCommand(command,
                renderGlobal(command, outputPackage, schema, assembled, publishedTypes, fetcherBodies.keySet(), tenantKeyType, tenantColumn,
                    connectionKeyShape, federationLink, errorMappings, errorFields, storeFacts.legacyKeyShapes(),
                    sessionIdentity, registrars, generatedScalars, generatedScalarNames,
                    voucherRoles,
                    outboxes.rows().stream().anyMatch(row -> !row.failureMessages().isEmpty()),
                    keyLookups, plan.projections().flip().constructs()),
                emittedThisRun);
        }
        for (var unit : fixedRuntime) {
            writeUnits("fixed runtime " + unit.kind(), List.of(unit.ref()), List.of(unit.spec()), emittedThisRun);
        }
        // The conditions every WHERE consumer calls, rendered from the store at the addresses the
        // consumers call them by.
        var addresses = new no.sikt.graphitron.plan.GeneratedUnits(outputPackage);
        var conditionUnits = no.sikt.graphitron.render.ConditionUnitRenderer.render(store, outputPackage);
        writeUnits("condition glue",
            conditionUnits.stream().map(unit -> addresses.conditions(unit.parentType())).toList(),
            conditionUnits.stream().map(no.sikt.graphitron.render.ConditionUnitRenderer.Unit::spec).toList(),
            emittedThisRun);
        // Every order the store states, one method each on its table's orders unit, and the carriers
        // those methods return their sort fields in, as wide as the widest order; read and rendered
        // from the store at the addresses their callers call them by.
        var orders = no.sikt.graphitron.emit.OrderMethodQuery.read(store);
        if (!orders.isEmpty()) {
            int arity = orders.stream().mapToInt(no.sikt.graphitron.emit.OrderMethodEmitter::arity).max().orElseThrow();
            var connectionHelper = addresses.connectionHelper();
            writeUnits("ordered carrier", List.of(addresses.ordered()),
                List.of(no.sikt.graphitron.emit.OrderedEmitter.render(arity,
                    com.palantir.javapoet.ClassName.get(connectionHelper.packageName(), connectionHelper.simpleName()))),
                emittedThisRun);
            for (var unit : no.sikt.graphitron.emit.OrderMethodEmitter.units(orders, outputPackage,
                    addresses.packageName(no.sikt.graphitron.plan.GeneratedUnits.SUB_UTIL))) {
                writeUnits("order methods", List.of(addresses.orders(unit.table())), List.of(unit.spec()),
                    emittedThisRun);
            }
        }
        // The projection command relation: one $project unit per row (anchor types and anchor-prefixed
        // nesting units), each landing at the address its row committed.
        writeUnits("projection units",
            plan.projections().units(),
            no.sikt.graphitron.render.ProjectionUnitRenderer.render(plan.projections().rows(), sessionUnits, outputPackage),
            emittedThisRun);
        // The units the store emits in place of the walk's, each at its type's address.
        var storeUnits = plan.projections().flip().units();
        writeUnits("store projection units",
            storeUnits.keySet().stream().map(addresses::typeClass).toList(),
            List.copyOf(storeUnits.values()),
            emittedThisRun);
        // Each pivot field's own unit, which its batched read and a projection of the walk's call.
        for (var pivot : no.sikt.graphitron.emit.PivotQuery.fields(store)) {
            var ref = addresses.pivotUnit(pivot.declaringType(), pivot.field());
            writeUnits("pivot units", List.of(ref),
                List.of(no.sikt.graphitron.emit.PivotUnitEmitter.render(pivot, ref.simpleName())), emittedThisRun);
        }
        // The record each type a construct builds is, which its construct fetchers build and its fields read.
        var constructRecords = plan.projections().flip().constructRecords();
        writeUnits("construct records",
            constructRecords.keySet().stream().map(addresses::constructRecord).toList(),
            List.copyOf(constructRecords.values()),
            emittedThisRun);

        // The type-unit relation's input-record rows: membership (the argument-reachability
        // closure intersected with the record-shape capability) was decided by the producer;
        // the shell renders one class per row and lands it at the committed ref.
        writeUnits("input records",
            plan.typeUnits().inputRecordUnits(),
            plan.typeUnits().inputRecords().stream()
                .map(row -> InputRecordGenerator.generateFor(schema.type(row.typeName()), outputPackage))
                .toList(),
            emittedThisRun);

        // The type-unit relation's fetchers rows: one fold for the whole family (the hosting
        // classifications and nested classes rendered above through the fetcher generator's
        // per-row build), landed at the committed refs under writeUnits' two-directional
        // unit-set check.
        writeUnits("fetchers", plan.typeUnits().fetchersUnits(), fetcherClasses, emittedThisRun);

        for (var shape : schemaShapes) {
            writeUnits("schema class of " + shape.typeName(), List.of(shape.ref()), List.of(shape.spec()), emittedThisRun);
        }
        emittedThisRun.add(SchemaSdlEmitter.emit(assembled, written.resources(), outputPackage));
        sweepOrphans(written, emittedThisRun.emitted);
        var result = new GenerationResult(
            Collections.unmodifiableSet(emittedThisRun.emitted),
            Collections.unmodifiableSet(emittedThisRun.changed),
            Collections.unmodifiableMap(emittedThisRun.emittedUnits),
            Collections.unmodifiableSet(emittedThisRun.changedUnits),
            plan,
            fixedRuntime,
            schemaShapes,
            ShownWarning.of(warnings, catalogWarnings, storedWarnings)
        );
        // Only the dev-loop incremental compiler needs the compile-dependency graph; production
        // generate() skips the build. See the sourcing seam in CompileDependencyGraph: the graph
        // is projected from the same plan this run rendered from and the fixed classes it wrote,
        // so it is always consistent with the sources just written.
        CompileDependencyGraph graph = projection.compileGraph()
            ? PlanCompileGraph.fromPlan(plan, fixedRuntime, schemaShapes, schema, store)
            : null;
        return new PassProducts(captured.walkErrors(), captured.errors(), warnings, catalogWarnings, storedWarnings,
            new IncrementalGeneration(result, graph));
    }

    /**
     * The typed interpreter over the global command relation: one renderer invocation per
     * {@link no.sikt.graphitron.command.GlobalUnitKind}, total over the enum with no default arm,
     * so a new kind is a compile error here rather than a silently unrendered row. The generators
     * it dispatches to still take the model; they migrate family by family.
     */
    private List<TypeSpec> renderGlobal(GlobalCommand command, String outputPackage, GraphitronSchema schema,
                                        GraphQLSchema assembled,
                                        List<no.sikt.graphitron.emit.PublishedTypeQuery.PublishedType> publishedTypes,
                                        Set<String> typesWithFetchers,
                                        TypeName tenantKeyType, CodeBlock tenantColumn,
                                        no.sikt.graphitron.emit.ConnectionKeyShape connectionKeyShape,
                                        boolean federationLink,
                                        no.sikt.graphitron.emit.ErrorMappingsQuery.Rows errorMappings,
                                        no.sikt.graphitron.emit.ErrorFieldQuery.Rows errorFields,
                                        no.sikt.graphitron.model.derive.StoreLegacyKeyShapes.Shapes legacyKeyShapes,
                                        no.sikt.graphitron.emit.SessionIdentityRows sessionIdentity,
                                        List<com.palantir.javapoet.ClassName> registrars,
                                        com.palantir.javapoet.ClassName generatedScalars,
                                        java.util.Set<String> generatedScalarNames,
                                        no.sikt.graphitron.emit.VoucherRuntime.Roles voucherRoles,
                                        boolean failureMessages,
                                        no.sikt.graphitron.emit.KeyLimitsEmitter.Lookups keyLookups,
                                        no.sikt.graphitron.emit.ConstructEmission constructs) {
        boolean vouches = voucherRoles.any();
        boolean entityDispatch = keyLookups.entities();
        return switch (command.kind()) {
            case GRAPHITRON_VALUES -> GraphitronValuesClassGenerator.generate();
            case LIGHT_FETCHER -> LightFetcherClassGenerator.generate(outputPackage);
            case NODE_ID_ENCODER -> NodeIdEncoderClassGenerator.generate(
                no.sikt.graphitron.emit.NodeIdEncoderQuery.read(store),
                no.sikt.graphitron.emit.NodeIdEncoderQuery.readForeignShapes(store),
                no.sikt.graphitron.emit.NodeIdEncoderQuery.readContainers(store),
                no.sikt.graphitron.emit.NodeIdEncoderQuery.readConstructed(store), outputPackage, legacyKeyShapes.shapes());
            case COLUMN_VALUES -> ColumnValuesClassGenerator.generate();
            case CONNECTION_HELPER -> ConnectionHelperClassGenerator.generate(outputPackage, tenantKeyType != null,
                GraphConfiguration.maxPageSize(store));
            case PAGE_INFO -> no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator.generate();
            case ONE_OF_DIRECTIVE_SDL -> OneOfDirectiveSdlGenerator.generate(outputPackage);
            case SELECTION_OCCURRENCES -> SelectionOccurrencesClassGenerator.generate(outputPackage);
            case TABLE_ALIASES -> no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(outputPackage);
            case NESTING_COORDINATES -> NestingCoordinatesClassGenerator.generate(schema.nestingReach());
            case ORDER_BY_RESULT -> OrderByResultClassGenerator.generate();
            case CONNECTION_RUNTIME -> ConnectionRuntimeClassGenerator.generate(outputPackage, sessionIdentity, connectionKeyShape, tenantColumn,
                vouches, failureMessages, connectionKeyShape.hasTenant()
                    ? no.sikt.graphitron.emit.FanOutLeases.read(store) : no.sikt.graphitron.emit.FanOutLeases.none(),
                keyLookups);
            case CONNECTION_INSTRUMENTATION -> GraphitronConnectionInstrumentationGenerator.generate(outputPackage, tenantKeyType, sessionIdentity,
                voucherRoles.issues(), keyLookups);
            case GRAPHITRON_CONTEXT, TRANSACTION_PROVIDER, CONSTRAINT_VIOLATIONS, CLIENT_EXCEPTION,
                 ZERO_ROWS_MATCHED_EXCEPTION, ERROR_ROUTER, OUTCOME, VOUCHER_CODEC, VOUCHER_KEYS,
                 VOUCHER_REJECTED_EXCEPTION, VOUCHER_FETCHERS, VOUCHED_VALUE_LIMIT, GENERATED_SCALARS,
                 CONNECTIONS, FACETS, REPRESENTATION_LIMIT, NODE_ID_LIMIT, KEY_LIMITS, QUERY_NODE_FETCHER,
                 ENTITY_FETCHER_DISPATCH -> throw new IllegalStateException(command.kind()
                + " is written with the fixed runtime and never planned");
            case ERROR_MAPPINGS -> ErrorMappingsEmitter.generate(errorMappings,
                ErrorRouterClassGenerator.mappingsNames(outputPackage));
            case SCHEMA_CLASS -> GraphitronSchemaClassGenerator.generate(schema, assembled, publishedTypes, typesWithFetchers, outputPackage,
                federationLink, registrars, generatedScalars, generatedScalarNames, entityDispatch,
                constructs, store == null ? Map.of() : no.sikt.graphitron.emit.DiscriminatedPageQuery.joinedRoutes(store),
                errorMappings.containerNames(), errorFields, store);
            case FACADE -> GraphitronFacadeGenerator.generate(schema, outputPackage, federationLink,
                no.sikt.graphitron.model.schema.OneOfDirectiveSdl.usesOneOf(assembled), sessionIdentity, vouches,
                !connectionKeyShape.accepts());
            case DEV_EXECUTOR -> GraphitronDevExecutorGenerator.generate(schema, outputPackage, sessionIdentity, vouches);
        };
    }

    /**
     * The entity dispatch's tenant routing: none in a single-tenant build, and in a multi-tenant one the
     * walk's tenant fold over the classified entities, paired with the store's alternatives. The walk
     * is this value's source until the tenant facts are stated in the store.
     */
    private static no.sikt.graphitron.rewrite.generators.util.EntityTenantRouting entityTenantRouting(
            GraphitronSchema schema, TypeName tenantKeyType,
            List<no.sikt.graphitron.emit.EntityKeyQuery.Entity> entities) {
        if (tenantKeyType == null) {
            return no.sikt.graphitron.rewrite.generators.util.EntityTenantRouting.none();
        }
        return no.sikt.graphitron.rewrite.generators.util.EntityTenantRouting.fromWalk(
            schema.tenantBindings().byEntityType(), schema.entitiesByType(), entities);
    }

    private void writeCommand(GlobalCommand command, List<TypeSpec> specs, EmissionLog emittedThisRun) {
        writeUnits("global command " + command.kind(), command.units(), specs, emittedThisRun);
    }

    /**
     * Writes one command family's rendered units at the addresses the plan committed. The
     * {@link UnitRef} is the single naming derivation: each spec lands at the ref carrying its
     * simple name, a spec no ref names has nowhere to go, and a committed ref no spec matched is
     * a dropped unit; both fail the run loudly instead of drifting into the compile graph as a
     * silent gap.
     */
    private void writeUnits(String family, List<UnitRef> units, List<TypeSpec> specs, EmissionLog emittedThisRun) {
        var refsByName = new LinkedHashMap<String, UnitRef>();
        for (UnitRef ref : units) {
            refsByName.put(ref.simpleName(), ref);
        }
        for (TypeSpec spec : specs) {
            UnitRef ref = refsByName.remove(spec.name());
            if (ref == null) {
                throw new IllegalStateException(
                    family + " emitted unit '" + spec.name()
                        + "' that the plan did not commit; the producer and the generator disagree"
                        + " about this family's unit set");
            }
            try {
                String source = JavaFile.builder(ref.packageName(), spec).indent("    ").build().toString();
                emittedThisRun.record(ref.fqcn(), spec, IdempotentWriter.write(emittedThisRun.directory, ref, source));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        if (!refsByName.isEmpty()) {
            throw new IllegalStateException(
                family + " committed units " + refsByName.keySet()
                    + " that its renderer never emitted; the producer and the generator disagree"
                    + " about this family's unit set");
        }
    }

    private static void sweepOrphans(GraphConfiguration.Written written, Set<Path> emittedThisRun) {
        for (Path orphan : orphans(written.sources(), written.outputPackage(), emittedThisRun)) {
            try {
                Files.delete(orphan);
                LOGGER.info("Rewrite: swept orphan: {}", orphan);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * The {@code .java} files in the packages a run owns under {@code sources} that are none of
     * {@code emitted}: what the run deletes, and what a later run with nothing else to do is still
     * needed for.
     */
    public static List<Path> orphans(Path sources, String outputPackage, Set<Path> emitted) {
        var orphans = new ArrayList<Path>();
        for (String sub : OWNED_SUBPACKAGES) {
            String pkgName = sub.isEmpty() ? outputPackage : outputPackage + "." + sub;
            Path pkgDir = sources;
            for (String segment : pkgName.split("\\.")) {
                pkgDir = pkgDir.resolve(segment);
            }
            if (!Files.isDirectory(pkgDir)) continue;
            try (Stream<Path> files = OWNED_WITH_SUBPACKAGES.contains(sub) ? Files.walk(pkgDir) : Files.list(pkgDir)) {
                files.filter(p -> p.toString().endsWith(".java"))
                     .filter(p -> !emitted.contains(p))
                     .forEach(orphans::add);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        return orphans;
    }

    /**
     * Classification advisories ({@code schema.warnings()}), the SDL lint engine's findings over
     * the same parsed registry, and the producers that answer from this run's captured rows. Lint
     * findings ride the {@link BuildWarning} channel here at the report-assembly surfaces rather
     * than inside {@link GraphitronSchemaBuilder}, so the per-build classifier model stays
     * advisory-only and only the user-facing report carries the lint surface.
     *
     * <p>This is the one assembly point, which is why every fold-in is here rather than spread
     * along the pipeline: the suppression filter runs last over the combined list, so a producer
     * added here is suppressible like every other and a producer added elsewhere would be a second
     * entry into the channel with nothing keeping the two alike. It runs inside the capture window
     * with the live handle, so a store-reading producer reads this run's rows rather than the
     * previous run's, which on the warm store the dev loop keeps is the difference between a
     * finding about the schema on screen and one about the schema before the last save.
     */
    private List<BuildWarning> withLintFindings(GraphitronSchema schema,
                                                AttributedRegistry attributed,
                                                no.sikt.graphitron.model.read.StoreHandle store,
                                                List<EmittedRegistry.TagNarrowing> narrowings) {
        var all = new java.util.ArrayList<BuildWarning>(schema.warnings());
        all.addAll(storeWarnings(store, narrowings));
        return suppressed(all);
    }

    /**
     * The warnings that answer from the store and the configuration alone, which a round the store
     * refuses still reports beside its errors, the walk never having run.
     */
    private List<BuildWarning> storeWarnings(no.sikt.graphitron.model.read.StoreHandle store,
                                             List<EmittedRegistry.TagNarrowing> narrowings) {
        var all = new java.util.ArrayList<BuildWarning>();
        // The engine rules, read off this run's rows. Both things the walk was handed here are gone
        // rather than moved: excludedTypes is a relation the configuration gatherer writes and the
        // rules join, so a consumer's exclusion is applied once where the rule is stated instead of
        // being passed down a call chain; and injectedNames has nothing to exclude, the federation
        // injector's definitions never being in the corpus this reads.
        all.addAll(LintFindings.of(store));
        // The dependency-currency nudge, derived from the resolved graphql-java / jOOQ versions the
        // mojo decoded off both dependency graphs. Same channel and same reason: a whole-build fact
        // with no SDL coordinate, suppressible by rule id like every other finding.
        all.addAll(no.sikt.graphitron.rewrite.dependency.DependencyVersionWarnings.forVersions(ctx.dependencyVersions()));
        // The generated types whose carriers disagree on their @tags, found while deriving the
        // emitted schema: each carries only the tags every carrier carries, which an include-based
        // contract may not want. The finding is about a type no author declared, so excludedTypes
        // has nothing to match; an exclude-based build that wants the outcome disables the rule.
        narrowings.forEach(n -> all.add(n.finding()));
        // The @reference fan-out advisory, reduced from this run's rows by a store-reading
        // producer. Folded in here rather than run as a lint visitor because it drives one
        // statement from a recursive view; a per-node visitor would correlate that view once per
        // field. It applies excludedTypes itself, through the engine's own matcher: the finding
        // lands at an SDL coordinate the consumer may have asked not to be linted, so the
        // asymmetry the comment below accepts for the classifier advisories would read as a bug.
        all.addAll(no.sikt.graphitron.model.lint.ReferencePathFanout.findings(store));
        return all;
    }

    /**
     * What the jOOQ catalog could not use, each once: the capture reads the catalog, and so do the
     * pass and the walk.
     */
    private List<String> catalogWarnings(JooqCatalog jooq, List<String> walked) {
        return Stream.of(schemas.catalogWarnings(), jooq.warnings(), walked)
            .flatMap(List::stream).distinct().toList();
    }

    private List<BuildWarning> suppressed(List<BuildWarning> warnings) {
        var disabled = GraphConfiguration.disabledRuleIds(store);
        var all = new java.util.ArrayList<BuildWarning>(warnings);
        // Disabled-rule filter over the *combined* list: keying on the typed rule id after the
        // classifier advisories (schema.warnings()) and engine findings are concatenated means it
        // covers both channels, so a classifier advisory is suppressible by rule id like any
        // other. excludedTypes, in contrast, is applied by each producer that has a type name to
        // apply it to: the engine before its walk and the fan-out producer at its coordinate. A
        // classifier advisory arrives with no structured owning type to match against, so one on
        // an excluded type still fires and is suppressible by rule id alone.
        if (!disabled.isEmpty()) {
            all.removeIf(w -> w instanceof BuildWarning.LintFinding lf && disabled.contains(lf.rule().id()));
        }
        return all;
    }

    /** Logs a run's warnings, or those of the last run where this one had nothing to do. */
    public static void logWarnings(List<ShownWarning> warnings) {
        warnings.forEach(w -> {
            if (w.source() != null) {
                LOGGER.warn("{}:{}:{}: warning: {}", relativiseSourceName(w.source()), w.line(), w.column(), w.message());
            } else {
                LOGGER.warn("warning: {}", w.message());
            }
        });
    }

    /** What a capture warned of on its own, for a goal that runs no pass after it. */
    public static void logCaptureWarnings(CapturedSchema schemas) {
        logWarnings(ShownWarning.of(List.of(), schemas.catalogWarnings(), List.of()));
    }

    /**
     * The clang-style {@code file:line:col} emission the one-shot build goals keep. Called by the
     * entry points that want it rather than from inside the pipeline: the dev loop renders
     * {@code WatchErrorFormatter}'s grouped tree from the same list instead, and printing both is
     * what made a dev save with errors report itself twice.
     */
    private static void logErrors(List<ValidationError> errors) {
        errors.forEach(e -> {
            var loc = e.location();
            String label = e.kind().messageLabel();
            if (loc != null) {
                LOGGER.error("{}:{}:{}: {}: {}", relativiseSourceName(loc.getSourceName()), loc.getLine(), loc.getColumn(), label, e.message());
            } else {
                LOGGER.error("{}: {}", label, e.message());
            }
        });
    }

    /**
     * Relativise an SDL source path against the user's invocation directory so build logs show
     * 'opptak-subgraph/src/main/resources/schema/foo.graphqls' (when {@code mvn} is run from the
     * multi-module root) or 'src/main/resources/schema/foo.graphqls' (when run from the module
     * itself). Anchored on {@code user.dir} rather than the per-module {@code basedir} so the
     * printed path is always navigable from the shell that produced it; the per-module basedir
     * gives the wrong answer for reactor builds invoked from the parent. Falls back to the
     * original string when the source is null, not absolute, or sits outside the working
     * directory (where relativising would yield a hard-to-read '../...' path).
     */
    private static String relativiseSourceName(String sourceName) {
        if (sourceName == null) return null;
        Path src;
        try {
            src = Path.of(sourceName);
        } catch (java.nio.file.InvalidPathException ex) {
            return sourceName;
        }
        if (!src.isAbsolute()) return sourceName;
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path abs = src.normalize();
        if (!abs.startsWith(base)) return sourceName;
        return base.relativize(abs).toString();
    }

    /** Whether {@code coordinate}, {@code Type.field}, is a field the store owns whole. */
    private static boolean storeOwnedField(GraphitronSchema schema, String coordinate) {
        int dot = coordinate == null ? -1 : coordinate.indexOf('.');
        return dot > 0 && schema.field(coordinate.substring(0, dot), coordinate.substring(dot + 1))
            instanceof no.sikt.graphitron.rewrite.model.GraphitronField.StoreOwnedField;
    }

    /** Whether the store loads the child connection or list at {@code coordinate}, a type's field. */
    private static boolean childLoadAt(no.sikt.graphitron.emit.ChildLoadQuery.Loads childLoads, String coordinate) {
        int dot = coordinate.indexOf('.');
        return dot > 0 && childLoads.loadFor(coordinate.substring(0, dot), coordinate.substring(dot + 1)).isPresent();
    }
}

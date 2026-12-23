package no.sikt.graphitron.rewrite.compile;

import no.sikt.graphitron.model.test.CapturedGraphs;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import no.sikt.graphitron.plan.GeneratedUnits;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaFileObject;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The correctness-invariant acceptance harness, run over a realistically classified
 * schema (catalog table types, a table reference, a Relay connection, a DML insert that projects its
 * {@code @table} return). Three obligations:
 *
 * <ul>
 *   <li>the three-leg acceptance oracle over the plan-projected graph: (1) relation to emit,
 *       every projected edge endpoint names an emitted unit; (2) emit to relation, the graph is
 *       a superset of the references javac resolves when it compiles the files the run wrote
 *       ({@link JavacReferenceIndex}, falsifies incompleteness); (3) bounded gap, the graph's
 *       surplus over those references sits inside {@link PlanCompileGraph}'s declared superset
 *       (falsifies silent over-collection). Legs 2 and 3 are {@link CompileGraphOracle}'s
 *       functions, which the negative tests feed a graph with one edge dropped or added;</li>
 *   <li>clause (a): after a schema edit driven through the incremental engine, the
 *       {@code target/graphitron-classes} tree is byte-for-byte identical to a clean full compile of
 *       the edited sources;</li>
 *   <li>clause (b): the recompile set prunes a body-only edit's reverse-dependents and includes an ABI
 *       edit's transitive dependents.</li>
 * </ul>
 *
 * <p>The harness lives here rather than in graphitron-maven-plugin because real generation over the
 * jOOQ catalog is a graphitron-module capability; the maven-plugin dev-mojo tests run without a real
 * catalog ({@code skipInitial=true}). {@code DevMojo} wires the same pieces into the dev loop.
 */
@PipelineTier
class IncrementalCompileHarnessTest {

    private static final String OUTPUT_PACKAGE = TestConfiguration.DEFAULT_OUTPUT_PACKAGE;

    /**
     * Base schema: exercises root table read, child table reference, connection, DML insert projection,
     * plus a node type with a {@code node(id:)} lookup so the oracle also covers the NodeType /
     * QueryNodeField arms and the precise NodeIdEncoder edges.
     *
     * <p>Corpus extension: {@code Language.films} is an inline list reference filtered by a
     * {@code @nodeId}-decoding input. Its inline emit composes {@code Film.$project(...)} (a same-package
     * nested-{@code $L} projection the oracle was blind to before), lifts a decode helper onto
     * the coordinate's glue class (exercising the condition row's {@code decodesNodeId} edges),
     * and calls the generated glue method from {@code Language.$project} (exercising the
     * projection row's glue-call edge). Nesting-hosted attribution is covered in
     * {@code PlanCompileGraphTest}.
     *
     * <p>Corpus extension: {@code Film.meta: FilmMeta} is a fetcher-owning plain-object nesting
     * type ({@code FilmMeta { language: Language @reference }}); FilmMeta shares Film's table context,
     * emits a {@code FilmMetaFetchers} class its {@code FilmMetaType} schema-shape wires, and its one
     * nested field is an inline single-valued {@code TableField} whose reified read references no
     * generated unit, so the fixture exercises exactly the schema-shape-to-fetcher wiring edge (the
     * node the {@code addNestedFetcherNodes} walk registers) and not the deferred nested-fetcher
     * per-field outgoing gap (filed separately as a Backlog stub).
     *
     * <p>Corpus extension: {@code Film.textRating: TextRating} reads a varchar column through the
     * enum's {@code knownOrNull} helper, so {@code FilmFetchers} references {@code TextRatingType};
     * leg 2 holds the graph's leaf-derived edge for it against the emitted source.
     *
     * <p>Corpus extension: {@code Query.filmList} is a root list read in its default order, so
     * {@code QueryFetchers} calls the order's method on {@code FilmOrders} and orders by the
     * {@code Ordered} carrier it returns; the oracle holds those edges and the order units' own.
     */
    private static final String SCHEMA = """
        interface Node { id: ID! }

        type Query {
          film: Film
          films: [Film!]! @asConnection
          filmList: [Film!]!
          node(id: ID!): Node
        }

        type Film implements Node @table(name: "film") @node {
          id: ID! @nodeId
          title: String
          textRating: TextRating @field(name: "text_rating")
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
          meta: FilmMeta
        }

        type FilmMeta {
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
        }

        type Language @table(name: "language") {
          name: String
          films(filter: FilmFilter): [Film!] @reference(path: [{key: "film_language_id_fkey"}])
        }

        input FilmFilter {
          ids: [ID!] @nodeId(typeName: "Film")
        }

        input FilmInput { title: String }

        enum TextRating { G PG PG_13 @field(name: "PG-13") R NC_17 @field(name: "NC-17") }

        type Mutation {
          createFilm(in: FilmInput!): Film @mutation(typeName: INSERT)
        }
        """;

    /** The edit for clause (a): a new column-backed field on Film ({@code description} is a real film column). */
    private static final String SCHEMA_EDITED = """
        interface Node { id: ID! }

        type Query {
          film: Film
          films: [Film!]! @asConnection
          filmList: [Film!]!
          node(id: ID!): Node
        }

        type Film implements Node @table(name: "film") @node {
          id: ID! @nodeId
          title: String
          description: String
          textRating: TextRating @field(name: "text_rating")
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
          meta: FilmMeta
        }

        type FilmMeta {
          language: Language @reference(path: [{key: "film_language_id_fkey"}])
        }

        type Language @table(name: "language") {
          name: String
          films(filter: FilmFilter): [Film!] @reference(path: [{key: "film_language_id_fkey"}])
        }

        input FilmFilter {
          ids: [ID!] @nodeId(typeName: "Film")
        }

        input FilmInput { title: String }

        enum TextRating { G PG PG_13 @field(name: "PG-13") R NC_17 @field(name: "NC-17") }

        type Mutation {
          createFilm(in: FilmInput!): Film @mutation(typeName: INSERT)
        }
        """;

    @Test
    void threeLegOracle_projectedGraphMatchesTheEmitArtifact() throws Exception {
        Generated generated = oracleRun();
        var projection = generated.projection();
        var graph = projection.graph();
        var references = javacReferences(generated);

        // Leg 1, relation -> emit: the projected node set is exactly the emitted unit set (every
        // endpoint names an emitted unit, and every emitted unit is a node the recompile walk
        // can reach). Committed-refs-as-nodes is what retired the builder's phantom nodes.
        assertThat(fqcns(graph.nodes()))
            .as("projected nodes == emitted units")
            .containsExactlyInAnyOrderElementsOf(generated.emittedUnits.keySet());

        // Leg 2, emit -> relation: every reference javac resolves between two generated units is a
        // projected edge, or the graph is incomplete. Frozen-scaffold units are exempt as sources;
        // modeling their template-internal references would mean reverse-engineering the fixed
        // runtime templates, which the frozen-scaffold design deliberately avoids.
        assertThat(CompileGraphOracle.gaps(graph, references, frozenScaffoldFqcns(generated)))
            .as("projected graph gaps vs javac's references")
            .isEmpty();

        // Leg 3, bounded gap: the graph's surplus over javac's references sits inside the DECLARED
        // over-approximation (the frozen-scaffold blanket, the wiring hub, the fetcher edge
        // relation's families, the leaf-derived write-side encoder edges), read from the same
        // code the projection uses. Silent over-collection in the precise sources fails here.
        assertThat(CompileGraphOracle.undeclared(graph, projection.declaredSuperset(), references))
            .as("projected edges neither referenced nor declared as superset")
            .isEmpty();
    }

    /**
     * Leg 2 exempts frozen-scaffold units as sources, which is sound only while every unit they
     * reference keeps the members they call stable across schemas and configurations. Pinning
     * their references makes a new edge out of a frozen unit a reviewed diff here rather than a
     * silent pass: check the new target's members before extending the list.
     */
    @Test
    void frozenScaffoldSources_referenceOnlyThePinnedUnits() throws Exception {
        Generated generated = oracleRun();
        var references = javacReferences(generated);
        var frozenReferences = new java.util.TreeMap<String, Set<String>>();
        frozenScaffoldFqcns(generated).forEach(unit -> {
            if (!references.get(unit).isEmpty()) {
                frozenReferences.put(unit.substring(OUTPUT_PACKAGE.length() + 1),
                    new java.util.TreeSet<>(references.get(unit).stream()
                        .map(ref -> ref.substring(OUTPUT_PACKAGE.length() + 1)).toList()));
            }
        });
        assertThat(frozenReferences).isEqualTo(Map.of(
            // BatchSizeLimit: one abstract method on an interface emitted the same in every build.
            "schema.ErrorRouter", Set.of("schema.BatchSizeLimit", "schema.FetcherErrorLog",
                "schema.FetcherErrorResponse", "schema.GraphitronClientException", "schema.OwnedConnections"),
            "util.ConnectionHelper", Set.of("schema.GraphitronClientException", "schema.GraphitronContext",
                "util.ColumnValues"),
            "util.SelectionOccurrences", Set.of("schema.GraphitronClientException"),
            // TableAliases: refuses an over-deep nesting through the client exception's one constructor.
            "util.TableAliases", Set.of("schema.GraphitronClientException")));
    }

    @Test
    void emitLeg_reportsAnEdgeDroppedFromTheGraph() throws Exception {
        Generated generated = oracleRun();
        var graph = generated.projection().graph();
        var references = javacReferences(generated);
        Set<String> frozen = frozenScaffoldFqcns(generated);
        var units = new GeneratedUnits(OUTPUT_PACKAGE);

        // Language.$project composes Film.$project by its same-package simple name.
        var language = units.typeClass("Language");
        var film = units.typeClass("Film");
        assertThat(CompileGraphOracle.gaps(EditedGraph.dropping(graph, language, film), references, frozen))
            .containsExactlyEntriesOf(Map.of(language.fqcn(), Set.of(film.fqcn())));

        // The context interface names its carrier through a package-less ClassName, which the
        // TypeSpec walk could not attribute; javac resolves it.
        var context = units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronContext");
        var ownedConnections = units.ownedConnections();
        assertThat(CompileGraphOracle.gaps(EditedGraph.dropping(graph, context, ownedConnections), references, frozen))
            .containsExactlyEntriesOf(Map.of(context.fqcn(), Set.of(ownedConnections.fqcn())));
    }

    @Test
    void boundedGapLeg_reportsAnUndeclaredEdgeAddedToTheGraph() throws Exception {
        Generated generated = oracleRun();
        var projection = generated.projection();
        var references = javacReferences(generated);
        var units = new GeneratedUnits(OUTPUT_PACKAGE);

        var language = units.typeClass("Language");
        var textRating = units.schemaShape("TextRating");
        assertThat(references.get(language.fqcn())).doesNotContain(textRating.fqcn());
        var added = EditedGraph.adding(projection.graph(), language, textRating);
        assertThat(CompileGraphOracle.undeclared(added, projection.declaredSuperset(), references))
            .containsExactlyEntriesOf(Map.of(language.fqcn(), Set.of(textRating.fqcn())));
    }

    private static Set<String> fqcns(Set<no.sikt.graphitron.command.UnitRef> units) {
        var out = new java.util.LinkedHashSet<String>();
        units.forEach(unit -> out.add(unit.fqcn()));
        return out;
    }

    @Test
    void clauseA_incrementalTreeEqualsCleanFullCompile(@TempDir Path incWork, @TempDir Path fullWork,
                                                       @TempDir Path incClasses, @TempDir Path fullClasses)
            throws Exception {
        List<Path> classpath = runtimeClasspath();

        // Baseline: generate S0 and compile the whole tree into the incremental output dir.
        Generated g0 = generate(incWork, SCHEMA);
        Map<String, String> hashes0 = abiHashes(g0.emittedUnits);
        try (var incEngine = new IncrementalCompileEngine(incClasses, classpath)) {
            var baseline = incEngine.compile(sources(g0.emittedUnits, g0.emittedUnits.keySet()));
            assertThat(baseline.success())
                .as("baseline compile of generated sources: %s", baseline.diagnostics())
                .isTrue();

            // Edit S0 -> S1 in the same source dir: the writer reports the delta.
            Generated g1 = generate(incWork, SCHEMA_EDITED);
            Map<String, String> hashes1 = abiHashes(g1.emittedUnits);
            var graph1 = g1.projection().graph();
            Set<String> abiChanged = RecompileSet.abiChanged(g1.changedUnits, hashes0, hashes1);
            Set<String> recompile = RecompileSet.compute(graph1, g1.changedUnits, abiChanged);

            assertThat(g1.changedUnits).as("an edit must produce a non-empty delta").isNotEmpty();
            var round = incEngine.compile(sources(g1.emittedUnits, recompile));
            assertThat(round.success()).as("incremental recompile: %s", round.diagnostics()).isTrue();
            incEngine.sweepOrphans(g1.emittedUnits.keySet());
        }

        // Reference: generate S1 fresh and compile the whole tree into the full output dir.
        Generated g1full = generate(fullWork, SCHEMA_EDITED);
        try (var fullEngine = new IncrementalCompileEngine(fullClasses, classpath)) {
            var full = fullEngine.compile(sources(g1full.emittedUnits, g1full.emittedUnits.keySet()));
            assertThat(full.success()).as("full compile: %s", full.diagnostics()).isTrue();
        }

        // The incremental tree must be byte-for-byte identical to the clean full compile.
        Map<String, byte[]> inc = classFileBytes(incClasses);
        Map<String, byte[]> full = classFileBytes(fullClasses);
        var onlyInc = new java.util.TreeSet<>(inc.keySet());
        onlyInc.removeAll(full.keySet());
        var onlyFull = new java.util.TreeSet<>(full.keySet());
        onlyFull.removeAll(inc.keySet());
        var differingBytes = new java.util.TreeSet<String>();
        for (String key : inc.keySet()) {
            if (full.containsKey(key) && !java.util.Arrays.equals(inc.get(key), full.get(key))) {
                differingBytes.add(key);
            }
        }
        assertThat(onlyInc).as("classes only in incremental tree").isEmpty();
        assertThat(onlyFull).as("classes only in full tree").isEmpty();
        assertThat(differingBytes).as("classes with differing bytes").isEmpty();
    }

    @Test
    void clauseB_bodyEditPrunesButAbiEditPropagates(@TempDir Path workDir) throws Exception {
        Generated g = generate(workDir, SCHEMA);
        var graph = g.projection().graph();
        var units = new GeneratedUnits(OUTPUT_PACKAGE);
        String filmType = units.typeClass("Film").fqcn();            // referenced by the root + DML fetchers
        String queryFetchers = units.fetchers("Query").fqcn();
        String mutationFetchers = units.fetchers("Mutation").fqcn();

        // Sanity: the graph really does route both fetchers at the Film projection.
        assertThat(fqcns(graph.directDependents(units.typeClass("Film"))))
            .contains(queryFetchers, mutationFetchers);

        // Body-only edit to the Film projection: nothing propagates.
        assertThat(RecompileSet.compute(graph, Set.of(filmType), Set.of()))
            .containsExactly(filmType);

        // ABI edit to the Film projection: its transitive dependents are pulled in.
        assertThat(RecompileSet.compute(graph, Set.of(filmType), Set.of(filmType)))
            .contains(filmType, queryFetchers, mutationFetchers,
                units.singleton(GeneratedUnits.SUB_SCHEMA, "GraphitronSchema").fqcn());
    }

    // ------------------------------------------------------------------------------------------------

    /** The fixed, schema-independent runtime scaffolds; exempt as oracle sources (see the oracle test). */
    private static Set<String> frozenScaffoldFqcns(Generated generated) {
        var frozen = new java.util.LinkedHashSet<String>();
        PlanCompileGraph.frozenScaffoldUnits(generated.plan, generated.fixedRuntime).forEach(unit -> frozen.add(unit.fqcn()));
        return frozen;
    }

    /** One run's products, its compile-graph projection made while its store was open, which it reads. */
    private record Generated(GraphitronSchema model, no.sikt.graphitron.plan.EmitPlan plan,
                             List<no.sikt.graphitron.rewrite.generators.schema.FixedRuntimeEmitter.Unit> fixedRuntime,
                             Map<String, TypeSpec> emittedUnits, Set<String> changedUnits, Path sourceRoot,
                             PlanCompileGraph.Projection projection) {}

    @TempDir
    static Path oracleWorkDir;
    private static Generated oracleRun;

    /** One generation of {@link #SCHEMA}, shared by the oracle tests, which only read it. */
    private static synchronized Generated oracleRun() throws Exception {
        if (oracleRun == null) {
            oracleRun = generate(oracleWorkDir, SCHEMA);
        }
        return oracleRun;
    }

    /**
     * javac's account of what each emitted unit references, compiled from the files the run wrote
     * and against the classpath clause (a)'s engines compile with.
     */
    private static Map<String, Set<String>> javacReferences(Generated generated) {
        return JavacReferenceIndex.ofGeneratedSources(generated.sourceRoot, generated.emittedUnits.keySet(),
            runtimeClasspath());
    }

    /** A projected graph with one edge dropped or added, to show the legs report it. */
    private record EditedGraph(CompileDependencyGraph base, no.sikt.graphitron.command.UnitRef from,
                               no.sikt.graphitron.command.UnitRef to, boolean add)
            implements CompileDependencyGraph {

        static CompileDependencyGraph dropping(CompileDependencyGraph base, no.sikt.graphitron.command.UnitRef from,
                                               no.sikt.graphitron.command.UnitRef to) {
            assertThat(base.directReferences(from)).as("edge to drop").contains(to);
            return new EditedGraph(base, from, to, false);
        }

        static CompileDependencyGraph adding(CompileDependencyGraph base, no.sikt.graphitron.command.UnitRef from,
                                             no.sikt.graphitron.command.UnitRef to) {
            assertThat(base.directReferences(from)).as("edge to add").doesNotContain(to);
            return new EditedGraph(base, from, to, true);
        }

        @Override
        public Set<no.sikt.graphitron.command.UnitRef> nodes() {
            return base.nodes();
        }

        @Override
        public Set<no.sikt.graphitron.command.UnitRef> directReferences(no.sikt.graphitron.command.UnitRef node) {
            return node.equals(from) ? edited(base.directReferences(node), to) : base.directReferences(node);
        }

        @Override
        public Set<no.sikt.graphitron.command.UnitRef> directDependents(no.sikt.graphitron.command.UnitRef node) {
            return node.equals(to) ? edited(base.directDependents(node), from) : base.directDependents(node);
        }

        private Set<no.sikt.graphitron.command.UnitRef> edited(Set<no.sikt.graphitron.command.UnitRef> edges,
                                                             no.sikt.graphitron.command.UnitRef other) {
            var out = new java.util.LinkedHashSet<>(edges);
            if (add) {
                out.add(other);
            } else {
                out.remove(other);
            }
            return out;
        }
    }

    private static Generated generate(Path workDir, String schemaText) throws Exception {
        Files.createDirectories(workDir);
        Path schemaFile = workDir.resolve("schema.graphqls");
        Files.writeString(schemaFile, schemaText);

        RunContext ctx = new RunContext(
            List.of(SchemaInput.file(schemaFile)),
            workDir, "IncrementalCompileHarnessTest",
            workDir.resolve("generated-sources"),
            OUTPUT_PACKAGE,
            TestConfiguration.DEFAULT_JOOQ_PACKAGE);

        // The model, from the same SDL the generator classified (plain untagged schema, so a direct
        // parse + buildBundle matches the generator's attributed pipeline). The plan rides the
        // result: the projection reads what the run actually rendered from, and the store it read,
        // so it is made inside the run's window.
        TypeDefinitionRegistry registry = new SchemaParser().parse(directivesPrelude() + schemaText);
        var model = GraphitronSchemaBuilder.buildBundle(registry, ctx).model();
        record Run(GraphQLRewriteGenerator.GenerationResult result, PlanCompileGraph.Projection projection) {}
        var run = CapturedGraphs.read(ctx, store -> {
            var result = new GraphQLRewriteGenerator(ctx, store.handle(), store.schema()).generate();
            return new Run(result, PlanCompileGraph.project(result.plan(), result.fixedRuntime(),
                result.schemaShapes(), model, store.handle()));
        });
        var result = run.result();
        return new Generated(model, result.plan(), result.fixedRuntime(), result.emittedUnits(),
            result.changedUnits(), ctx.outputDirectory(), run.projection());
    }

    /** Renders the selected emitted units to in-memory source compilation units. */
    private static List<JavaFileObject> sources(Map<String, TypeSpec> emittedUnits, Set<String> select) {
        List<JavaFileObject> out = new ArrayList<>();
        for (var entry : emittedUnits.entrySet()) {
            if (!select.contains(entry.getKey())) {
                continue;
            }
            String fqcn = entry.getKey();
            int lastDot = fqcn.lastIndexOf('.');
            String packageName = lastDot < 0 ? "" : fqcn.substring(0, lastDot);
            out.add(JavaFile.builder(packageName, entry.getValue()).indent("    ").build().toJavaFileObject());
        }
        return out;
    }

    private static Map<String, String> abiHashes(Map<String, TypeSpec> emittedUnits) {
        var hashes = new LinkedHashMap<String, String>();
        emittedUnits.forEach((fqcn, spec) -> hashes.put(fqcn, AbiSignature.hash(spec)));
        return hashes;
    }

    /** Relative path -> bytes for every {@code .class} under {@code dir}, for byte-for-byte comparison. */
    private static Map<String, byte[]> classFileBytes(Path dir) throws Exception {
        var out = new java.util.TreeMap<String, byte[]>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".class"))::iterator) {
                out.put(dir.relativize(p).toString(), Files.readAllBytes(p));
            }
        }
        return out;
    }

    private static List<Path> runtimeClasspath() {
        List<Path> cp = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                cp.add(Path.of(entry));
            }
        }
        return cp;
    }

    private static String directivesPrelude() {
        try (InputStream is = SchemaLoader.class.getResourceAsStream("directives.graphqls")) {
            if (is == null) throw new IllegalStateException("directives.graphqls not found on classpath");
            return new String(is.readAllBytes(), StandardCharsets.UTF_8) + "\n";
        } catch (Exception e) {
            throw new IllegalStateException("Could not load directives", e);
        }
    }
}

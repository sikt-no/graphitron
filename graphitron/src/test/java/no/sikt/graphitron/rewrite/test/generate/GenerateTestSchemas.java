package no.sikt.graphitron.rewrite.test.generate;

import no.sikt.graphitron.model.config.DependencyVersions;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.config.SessionStateConfig;
import no.sikt.graphitron.model.lint.LintConfig;
import no.sikt.graphitron.model.test.CapturedGraphs;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaRecipe;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.test.ClasspathCorpus;
import no.sikt.graphitron.model.test.FactDocuments;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.model.test.TestRunContext;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Generates the module's test schemas, for the tests of generated code: every fact scenario, the
 * documents under {@code graphitron-model}'s {@code facts/scenarios}, as a generating run would,
 * without the plugin and so without the language server or the MCP server it brings.
 *
 * <p>A generating run, whole: each scenario is a {@link RunContext} declaring its output
 * coordinates, captured by {@link CapturedGraphs#open(RunContext)} and generated from what that
 * captured. So everything the run declares reaches the store the way it does in production, and an
 * emitter reading the run's configuration from the store finds it there. What the scenario is captured
 * over is what {@code FactExpectationTest} checks: the folder {@link Scenario} renders for it, the
 * sakila catalog and the classpath corpus.
 *
 * <p>A scenario is a fact document the store records no defect for, which is the folder's claim and
 * {@code FactExpectationTest}'s to check; a scenario this refuses is a defect the store does not
 * record. A scenario stating the configuration its graph is captured under is about how the store
 * reads a configuration, and is not generated, with one exception: a file annotation, the tag and
 * the description note a schema input entry configures on its file, travels with the inputs, so a
 * scenario stating only those generates as a build configured with them would, under the
 * annotations its last reading ran under.
 *
 * <p>A scenario naming a classpath fixture ({@code @withConfiguration(classpath:)}) is skipped too,
 * for a reason of its own: the code generated here is compiled and run on this module's test
 * classpath, which holds the classpath corpus and none of a fixture's roots. Generating it over the
 * fixture would read one classpath and compile against another, so the generated code would name
 * classes, a fixture library's among them, that the compile cannot see or sees elsewhere.
 *
 * <p>Test code, because it opens the store: the generator is handed one and never decides which, a
 * mojo or a test does ({@code FactTierBoundaryTest}). {@code graphitron}'s {@code pom.xml} compiles
 * this package ahead of the rest of the test sources, in {@code generate-test-sources}, and runs it
 * forked on the test classpath, so the services and the jOOQ catalog the schemas name load as they
 * do when the generated code compiles and runs.
 *
 * <p>Arguments: {@code <outputDirectory> <packagePrefix>}. Each scenario is its own graph, generated
 * under {@code <packagePrefix>.<name>}, its file name with each hyphen an underscore.
 *
 * <p>The scenarios run side by side, as many at once as the population has stores
 * ({@code graphitron.populationShards}, which the pom sets beside the fork's heap) and the machine
 * has processors. A run captures holding one store's lock and generates without it, and each run
 * lands in the store with the fewest captures under way, so concurrent runs capture into different
 * stores. Every scenario writes only its own package, so what is written does not depend on the
 * order the runs finish in. A failing scenario stops none of the others; once all have run, the
 * failures are thrown in scenario order, the first with the rest suppressed on it.
 */
public final class GenerateTestSchemas {

    private GenerateTestSchemas() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: GenerateTestSchemas <outputDirectory> <packagePrefix>");
        }
        var outputDirectory = Path.of(args[0]).toAbsolutePath();
        var packagePrefix = args[1];
        // The directory is this launcher's alone, so it starts empty: a scenario that left the
        // folder, or now states a configuration, would otherwise go on compiling from a past run.
        if (Files.exists(outputDirectory)) {
            delete(outputDirectory);
        }
        var directory = Files.createTempDirectory("graphitron-test-schemas");
        var loader = Thread.currentThread().getContextClassLoader();
        var stores = Integer.getInteger("graphitron.populationShards", 1);
        var threads = Math.max(1, Math.min(stores, Runtime.getRuntime().availableProcessors()));
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var runs = new ArrayList<Future<?>>();
            var paths = new ArrayList<String>();
            for (var scenario : FactDocuments.documents(FactDocuments.Claim.SCENARIO)) {
                // A classpath fixture is run configuration too, and skipped for the reason the class
                // comment gives: the generated code compiles against this module's test classpath.
                if (FactDocuments.statesRunConfiguration(scenario)) {
                    continue;
                }
                var path = FactDocuments.path(FactDocuments.Claim.SCENARIO, scenario);
                var outputPackage = packagePrefix + "." + scenario.id().replace('-', '_');
                paths.add(path);
                runs.add(pool.submit(() -> {
                    run(path, directory.resolve(path), outputPackage, outputDirectory, loader);
                    return null;
                }));
            }
            failIfAny(paths, runs);
        } finally {
            delete(directory);
        }
    }

    /**
     * One scenario, rendered into {@code folder} and generated. The scenario's final folder, as the
     * engine renders it, and the configuration its last reading ran under; the generating run is the
     * build that reads it, so no capture is asked of the engine here.
     */
    private static void run(String path, Path folder, String outputPackage, Path outputDirectory,
                            ClassLoader loader) throws IOException {
        var last = new String[] {""};
        Scenario.load(path).run(folder, (dir, at, first, configuration) -> last[0] = configuration,
            claim -> { });
        generate(FactDocuments.annotated(folder, filesIn(folder),
                FactDocuments.fileAnnotations(last[0])),
            path, outputPackage, outputDirectory, loader);
    }

    /** Waits for every run, then throws the failures in scenario order, the first with the rest on it. */
    private static void failIfAny(List<String> paths, List<Future<?>> runs) {
        IllegalStateException thrown = null;
        for (int i = 0; i < runs.size(); i++) {
            try {
                runs.get(i).get();
            } catch (ExecutionException e) {
                var failure = new IllegalStateException(paths.get(i) + " did not generate", e.getCause());
                if (thrown == null) {
                    thrown = failure;
                } else {
                    thrown.addSuppressed(failure);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted waiting for " + paths.get(i), e);
            }
        }
        if (thrown != null) {
            throw thrown;
        }
    }

    /** One scenario's run: its context, its capture, and the generator over what it captured. */
    private static void generate(List<SchemaInput> inputs, String graph, String outputPackage,
                                 Path outputDirectory, ClassLoader loader) {
        var ctx = new RunContext(
            inputs,
            ((SchemaSource.File) inputs.getFirst().source()).path().getParent(),
            graph,
            outputDirectory,
            outputDirectory.getParent().resolve("generated-resources-graphitron"),
            outputPackage,
            TestRunContext.JOOQ_PACKAGE,
            ClasspathCorpus.entries(),
            loader,
            List.of(),
            LintConfig.empty(),
            SessionStateConfig.none(),
            null,
            DependencyVersions.empty(),
            null,
            SchemaRecipe.literalOver(inputs, RunContext.DEFAULT_SCHEMA_FILE_EXTENSIONS),
            null,
            null);
        CapturedGraphs.run(ctx, captured -> {
            new GraphQLRewriteGenerator(ctx, captured.handle(), captured.schema()).generate();
        });
    }

    private static List<Path> filesIn(Path folder) throws IOException {
        try (var paths = Files.walk(folder)) {
            return paths.filter(file -> file.toString().endsWith(".graphqls")).sorted().toList();
        }
    }

    private static void delete(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }
}

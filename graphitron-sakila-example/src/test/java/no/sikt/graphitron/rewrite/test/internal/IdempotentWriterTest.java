package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.model.run.CapturedGraph;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

/**
 * Writer-level unit tests: tamper-detection (content-idempotent write),
 * orphan sweep inside owned sub-packages, and scope preservation for
 * files outside owned sub-packages. Runs against a trivial two-type SDL
 * because the writer mechanics don't depend on emitter breadth: the sweep
 * walks the sub-packages it owns whatever the schema emitted, so an orphan
 * planted in each is swept here as it would be under the full fixture.
 *
 * <p>The schema is captured once for the class: every case reruns the generator over that one
 * capture, since the writer is the subject and the capture is the same in each. Where a run writes is
 * the captured configuration's, so the cases share its output directory, emptied before each; the
 * module runs one class's methods one at a time.
 */
@UnitTier
class IdempotentWriterTest {

    private static final String SCHEMA_SDL = """
        type Film @table(name: "film") { title: String }
        type Query { films: [Film] }
        """;

    @TempDir
    static Path schemaDir;

    private static RunContext context;

    private static CapturedGraph captured;

    /** Where every run writes: the output directory the capture's configuration names. */
    private static Path outDir;

    @BeforeAll
    static void captureOnce() throws IOException {
        Path schemaFile = schemaDir.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        outDir = schemaDir.resolve("out");
        context = new RunContext(
            List.of(new SchemaInput(SchemaSource.file(schemaFile), Optional.empty(), Optional.empty())),
            schemaDir, "IdempotentWriterTest",
            outDir,
            DEFAULT_OUTPUT_PACKAGE,
            DEFAULT_JOOQ_PACKAGE
        );
        captured = CapturedGenerator.capture(context);
    }

    @AfterAll
    static void closeCapture() {
        if (captured != null) {
            captured.close();
        }
    }

    /** Each case starts from an empty output directory, as a first run does. */
    @BeforeEach
    void emptyOutput() throws IOException {
        if (Files.exists(outDir)) {
            try (var walk = Files.walk(outDir)) {
                for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
        Files.createDirectories(outDir);
    }

    private static GraphQLRewriteGenerator generator() {
        return new GraphQLRewriteGenerator(context, captured);
    }

    @Test
    void firstRunReportsEveryJavaUnitAsChanged() throws IOException {

        var result = generator().generate();

        // Fresh output dir: every emitted compilation unit is a first write, so changed == the
        // .java subset of emitted. The SDL resource is emitted but never counted as changed.
        assertThat(result.changed()).isNotEmpty();
        assertThat(result.changed()).allMatch(p -> p.toString().endsWith(".java"));
        assertThat(result.changed())
            .isEqualTo(result.emitted().stream()
                .filter(p -> p.toString().endsWith(".java"))
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new)));
    }

    @Test
    void identicalRerunReportsEmptyDelta() throws IOException {

        var first = generator().generate();
        var second = generator().generate();

        // Nothing changed on disk between runs: the delta is empty, but the emitted set is stable.
        assertThat(second.changed()).isEmpty();
        assertThat(second.emitted()).isEqualTo(first.emitted());
    }

    @Test
    void tamperedFileIsReportedInDelta() throws IOException {

        generator().generate();

        Path anyFile;
        try (var walk = Files.walk(outDir)) {
            anyFile = walk.filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".java"))
                .findFirst().orElseThrow();
        }
        Files.writeString(anyFile, "// CORRUPTED\n" + Files.readString(anyFile), StandardCharsets.UTF_8);

        var afterTamper = generator().generate();

        // Only the tampered unit differs from disk, so the delta is exactly that file.
        assertThat(afterTamper.changed()).containsExactly(anyFile);
    }

    @Test
    void tamperedFileIsOverwritten() throws IOException {

        generator().generate();

        Path anyFile;
        try (var walk = Files.walk(outDir)) {
            anyFile = walk.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        String original = Files.readString(anyFile, StandardCharsets.UTF_8);
        Files.writeString(anyFile, "// CORRUPTED\n" + original, StandardCharsets.UTF_8);

        generator().generate();

        assertThat(Files.readString(anyFile, StandardCharsets.UTF_8)).isEqualTo(original);
    }

    @Test
    void orphanFileInEveryOwnedSubpackageIsDeleted() throws IOException {

        generator().generate();
        List<Path> emitted;
        try (var walk = Files.walk(outDir)) {
            emitted = walk.filter(Files::isRegularFile).toList();
        }

        // Plant an orphan in each sub-package the sweep owns, whether or not this schema emits into
        // it: the sweep walks its owned list, not what the schema happened to produce.
        var orphans = new java.util.ArrayList<Path>();
        for (String subpackage : List.of("util", "schema", "types", "conditions", "fetchers", "inputs")) {
            Path dir = outDir;
            for (String seg : (DEFAULT_OUTPUT_PACKAGE + "." + subpackage).split("\\.")) {
                dir = dir.resolve(seg);
            }
            Files.createDirectories(dir);
            Path orphan = dir.resolve("StaleOrphan.java");
            Files.writeString(orphan, "// orphan", StandardCharsets.UTF_8);
            orphans.add(orphan);
        }

        generator().generate();

        assertThat(orphans).allSatisfy(orphan -> assertThat(orphan).doesNotExist());
        assertThat(emitted)
            .as("the sweep removes the orphans and nothing the run emitted")
            .allSatisfy(file -> assertThat(file).exists());
    }

    @Test
    void sweepDoesNotDeleteFilesOutsideOwnedSubpackages() throws IOException {

        generator().generate();

        // Plant a file in a sub-package the generator does NOT own
        Path foreignDir = outDir;
        for (String seg : (DEFAULT_OUTPUT_PACKAGE + ".resolvers").split("\\.")) {
            foreignDir = foreignDir.resolve(seg);
        }
        Files.createDirectories(foreignDir);
        Path foreign = foreignDir.resolve("LegacyResolver.java");
        Files.writeString(foreign, "// not ours", StandardCharsets.UTF_8);

        generator().generate();

        assertThat(foreign).exists();
    }
}

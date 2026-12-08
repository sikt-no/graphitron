package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;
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
 */
@UnitTier
class IdempotentWriterTest {

    private static final String SCHEMA_SDL = """
        type Film @table(name: "film") { title: String }
        type Query { films: [Film] }
        """;

    private static RunContext contextFor(Path schemaFile, Path outputDir) {
        return new RunContext(
            List.of(new SchemaInput(SchemaSource.file(schemaFile), Optional.empty(), Optional.empty())),
            schemaFile.getParent(), "IdempotentWriterTest",
            outputDir,
            DEFAULT_OUTPUT_PACKAGE,
            DEFAULT_JOOQ_PACKAGE
        );
    }

    @Test
    void firstRunReportsEveryJavaUnitAsChanged(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var result = CapturedGenerator.with(contextFor(schemaFile, outDir), GraphQLRewriteGenerator::generate);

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
    void identicalRerunReportsEmptyDelta(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var ctx = contextFor(schemaFile, outDir);
        var first = CapturedGenerator.with(ctx, GraphQLRewriteGenerator::generate);
        var second = CapturedGenerator.with(ctx, GraphQLRewriteGenerator::generate);

        // Nothing changed on disk between runs: the delta is empty, but the emitted set is stable.
        assertThat(second.changed()).isEmpty();
        assertThat(second.emitted()).isEqualTo(first.emitted());
    }

    @Test
    void tamperedFileIsReportedInDelta(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var ctx = contextFor(schemaFile, outDir);
        CapturedGenerator.generate(ctx);

        Path anyFile;
        try (var walk = Files.walk(outDir)) {
            anyFile = walk.filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".java"))
                .findFirst().orElseThrow();
        }
        Files.writeString(anyFile, "// CORRUPTED\n" + Files.readString(anyFile), StandardCharsets.UTF_8);

        var afterTamper = CapturedGenerator.with(ctx, GraphQLRewriteGenerator::generate);

        // Only the tampered unit differs from disk, so the delta is exactly that file.
        assertThat(afterTamper.changed()).containsExactly(anyFile);
    }

    @Test
    void tamperedFileIsOverwritten(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var ctx = contextFor(schemaFile, outDir);
        CapturedGenerator.generate(ctx);

        Path anyFile;
        try (var walk = Files.walk(outDir)) {
            anyFile = walk.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        String original = Files.readString(anyFile, StandardCharsets.UTF_8);
        Files.writeString(anyFile, "// CORRUPTED\n" + original, StandardCharsets.UTF_8);

        CapturedGenerator.generate(ctx);

        assertThat(Files.readString(anyFile, StandardCharsets.UTF_8)).isEqualTo(original);
    }

    @Test
    void orphanFileInEveryOwnedSubpackageIsDeleted(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var ctx = contextFor(schemaFile, outDir);
        CapturedGenerator.generate(ctx);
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

        CapturedGenerator.generate(ctx);

        assertThat(orphans).allSatisfy(orphan -> assertThat(orphan).doesNotExist());
        assertThat(emitted)
            .as("the sweep removes the orphans and nothing the run emitted")
            .allSatisfy(file -> assertThat(file).exists());
    }

    @Test
    void sweepDoesNotDeleteFilesOutsideOwnedSubpackages(@TempDir Path root) throws IOException {
        Path schemaFile = root.resolve("schema.graphqls");
        Files.writeString(schemaFile, SCHEMA_SDL, StandardCharsets.UTF_8);
        Path outDir = root.resolve("out");
        Files.createDirectories(outDir);

        var ctx = contextFor(schemaFile, outDir);
        CapturedGenerator.generate(ctx);

        // Plant a file in a sub-package the generator does NOT own
        Path foreignDir = outDir;
        for (String seg : (DEFAULT_OUTPUT_PACKAGE + ".resolvers").split("\\.")) {
            foreignDir = foreignDir.resolve(seg);
        }
        Files.createDirectories(foreignDir);
        Path foreign = foreignDir.resolve("LegacyResolver.java");
        Files.writeString(foreign, "// not ours", StandardCharsets.UTF_8);

        CapturedGenerator.generate(ctx);

        assertThat(foreign).exists();
    }
}

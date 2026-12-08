package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.test.CapturedGraphs;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.lint.ReferencePathFanout;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.BuildWarning;
import no.sikt.graphitron.model.lint.LintConfig;
import no.sikt.graphitron.model.lint.LintRule;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * That the fan-out advisory reaches the build's report, and that a run reads its own schema's rows
 * from a store an earlier run left behind.
 *
 * <p>The model module's suite proves which intermediates fan out and which fields are worded; it does
 * not say a warning arrives in the report a build reads. A rule nobody is shown is a rule nobody is
 * subject to.
 *
 * <p>The second-run guard keeps its own store, its subject being the store a run leaves behind:
 * {@code film -> inventory -> store} fans out, {@code inventory} keyed on its own surrogate
 * {@code inventory_id} which neither hop binds, and {@code film -> film_actor -> actor} beside it does
 * not, that table's key being exactly the two columns the hops bind.
 */
@PipelineTier
class ReferencePathFanoutPipelineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /** The fan-out shape: a junction keyed on something neither hop binds. */
    private static final String FANNING = """
        type Store @table(name: "store") { storeId: Int @field(name: "store_id") }
        type Film @table(name: "film") {
          title: String
          stores: [Store!] @reference(path: [
            {key: "inventory_film_id_fkey"}, {key: "inventory_store_id_fkey"}])
        }
        type Query { film: Film }
        """;

    /** The same two-hop shape through a table whose key is exactly the pair the hops bind. */
    private static final String COVERED = """
        type Actor @table(name: "actor") { actorId: Int @field(name: "actor_id") }
        type Film @table(name: "film") {
          title: String
          actors: [Actor!] @reference(path: [
            {key: "film_actor_film_id_fkey"}, {key: "film_actor_actor_id_fkey"}])
        }
        type Query { film: Film }
        """;

    /**
     * The warning arrives in the report at each list field over a fanning intermediate of the
     * {@code scenarios/field-path-fanout} document, at the {@code @reference} application's own
     * position so an editor underlines what was written, with its remedy beside it. Which fields draw
     * one, and which types the configuration keeps them off, is the model module's
     * {@code ReferencePathFanoutTest}; whether a disabled rule leaves the report is
     * {@code LintSuppressionPipelineTest}'s.
     */
    @Test
    void eachFanningListFieldWarnsInTheReportWithItsRemedy(@TempDir Path tmp) {
        var ctx = new RunContext(List.of(), tmp, "ReferencePathFanoutPipelineTest", tmp,
            DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE);
        FACTS.read("scenarios/field-path-fanout", graph -> {
            var findings = fanoutFindings(new GraphQLRewriteGenerator(ctx, graph.handle(), graph.schema())
                .buildOutput().report());
            var fanning = ReferencePathFanout.intermediates(graph.handle()).stream()
                .filter(row -> row.typeName().equals("Film") && row.fieldName().equals("credits")
                    || row.typeName().equals("StintPerson") && row.fieldName().equals("crews"))
                .map(ReferencePathFanout.Intermediate::location)
                .distinct()
                .toList();
            assertThat(findings).extracting(BuildWarning.LintFinding::location)
                .containsExactlyInAnyOrderElementsOf(fanning);
            assertThat(findings).allSatisfy(finding -> assertThat(finding.fix())
                .as("the remedy travels with the finding, for an editor to offer").isPresent());
            return null;
        });
    }

    /**
     * The guard on where the read sits. The store is a warm cache that survives a run, so a
     * producer reading it from outside the capture window would answer from the previous run's
     * rows: findings at coordinates the edited schema no longer has, and silence at the ones it
     * does. The dev loop, which reruns the pass on every save, is where that bites first.
     *
     * <p>This passes on the day it is written, the assembly point already sitting inside the
     * window with the live handle. Its job is to fail on the day someone moves it back out.
     */
    @Test
    void aSecondRunAgainstOneStoreDescribesTheSecondSchema(@TempDir Path tmp) throws IOException {
        Path store = Files.createDirectories(tmp.resolve("store"));

        assertThat(fanoutFindings(report(tmp, FANNING, LintConfig.empty(), store)))
            .as("the first run's schema fans out")
            .hasSize(1);

        assertThat(fanoutFindings(report(tmp, COVERED, LintConfig.empty(), store)))
            .as("the second run reads its own rows, not the rows the first left behind")
            .isEmpty();
    }

    // ===== Helpers =====

    private static List<BuildWarning.LintFinding> fanoutFindings(ValidationReport report) {
        return report.warnings().stream()
            .filter(BuildWarning.LintFinding.class::isInstance)
            .map(BuildWarning.LintFinding.class::cast)
            .filter(f -> f.rule() == LintRule.REFERENCE_PATH_FANS_OUT)
            .toList();
    }

    private static ValidationReport report(Path tmp, String sdl, LintConfig lint, Path store)
        throws IOException {
        Path schema = Files.createTempFile(tmp, "schema", ".graphqls");
        Files.writeString(schema, sdl);
        var ctx = new RunContext(
            List.of(new SchemaInput(SchemaSource.file(schema), Optional.empty(), Optional.empty())),
            tmp, "ReferencePathFanoutPipelineTest", tmp,
            DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE
        ).withLintConfig(lint);
        var run = store == null ? ctx : ctx.withStoreDirectory(store);
        return CapturedGraphs.read(run, opened -> new GraphQLRewriteGenerator(run, opened.handle(), opened.schema()).buildOutput().report());
    }
}

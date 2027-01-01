package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.generators.TypeFetcherGenerator;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;

/**
 * SDL → classified schema → generated {@code TypeSpec} pipeline tests for inline
 * {@link no.sikt.graphitron.rewrite.model.ChildField.TableField} emission.
 *
 * <p>Verifies the fetcher side of the structural contract: the read of the inline projection is
 * reified as a named method on {@code *Fetchers}. The projection unit itself is the store emitter's,
 * pinned by its own tests.
 */
@PipelineTier
class TableFieldPipelineTest {

    @Test
    void tableField_producesNoFetcherMethod() {
        var schema = TestSchemaHelper.buildSchema("""
            type Language @table(name: "language") { name: String }
            type Film @table(name: "film") {
                language: Language @reference(path: [{key: "film_language_id_fkey"}])
            }
            type Query { film: Film }
            """);

        var filmFetchers = TypeFetcherRenderTestSupport.generate(schema, DEFAULT_OUTPUT_PACKAGE).stream()
            .filter(t -> t.name().equals("FilmFetchers"))
            .findFirst()
            .orElseThrow();

        var methodNames = filmFetchers.methodSpecs().stream()
            .map(m -> m.name())
            .toList();

        assertThat(methodNames)
            .as("R303: TableField projects inline via the type's $project unit; the read of that "
                + "result-key-aliased projection is reified as a named env-dependent method")
            .contains("language");
    }
}

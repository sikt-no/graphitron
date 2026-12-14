package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.model.diagnostics.ValidationFailedException;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.test.CapturedGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_JOOQ_PACKAGE;
import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The generator's one refusal of {@code @construct}: the record is built from slot columns only a unit
 * the store emits selects, so a construct under a parent whose unit {@code ProjectionFlip} holds back
 * is refused at generation, naming why it is held. The near miss is the same graph without what holds
 * the parent's unit back, which generates.
 */
@PipelineTier
class ConstructHeldUnitPipelineTest {

    private static final String SDL = """
        type Film @table(name: "film") {
          title: String
          stub: LanguageStub @construct(argMapping: "language_id: original_language_id, label: title")
          %s
        }

        type LanguageStub {
          languageId: Int @field(name: "language_id")
          label: String
        }

        type Outer { inner: Inner }
        type Inner { title: String }

        type Query { films: [Film!]! }
        """;

    @Test
    void aConstructUnderAParentTheStoreEmits_generates(@TempDir Path tmp) throws IOException {
        assertThat(errors(tmp, SDL.formatted(""))).isEmpty();
    }

    @Test
    void aConstructUnderAParentWhoseUnitIsHeldBack_isRefusedNamingWhy(@TempDir Path tmp) throws IOException {
        assertThat(errors(tmp, SDL.formatted("outer: Outer")))
            .singleElement().asString()
            .contains("Film.stub").contains("LanguageStub").contains("@construct")
            .contains("a nesting field of it nests another");
    }

    private static List<String> errors(Path tmp, String sdl) throws IOException {
        Path schema = tmp.resolve("schema.graphqls");
        Files.writeString(schema, sdl);
        var ctx = new RunContext(
            List.of(SchemaInput.file(schema)), tmp, "ConstructHeldUnitPipelineTest",
            tmp.resolve("generated-sources"), DEFAULT_OUTPUT_PACKAGE, DEFAULT_JOOQ_PACKAGE);
        try {
            CapturedGraphs.run(ctx, store -> {
                new GraphQLRewriteGenerator(ctx, store.handle(), store.schema()).generate();
            });
            return List.of();
        } catch (ValidationFailedException e) {
            return e.errors().stream().map(ValidationError::message).toList();
        }
    }
}

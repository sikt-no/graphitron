package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.ErrorFieldQuery.Field;
import no.sikt.graphitron.emit.ErrorFieldQuery.Value;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where an {@code @error} type's fields come from, read off the store. What the emitted class answers is
 * {@code ErrorTypeFetchersTest}'s to show.
 */
@PipelineTier
class ErrorFieldQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aFieldIsSynthesisedAPropertyOrTheIdOfOneAndAConstructedOneIsAbsent() throws Exception {
        var byType = FACTS.read("scenarios/error-field-read", graph -> ErrorFieldQuery.read(graph.handle())).byType();
        assertThat(byType).containsOnlyKeys("FilmInvalid");
        var fields = byType.get("FilmInvalid");
        assertThat(fields).extracting(Field::fieldName)
            .containsExactly("path", "message", "localizedMessage", "attempted", "attemptedFilm");
        assertThat(fields.subList(0, 4)).extracting(Field::value).containsExactly(
            new Value.Synthesised(), new Value.Synthesised(),
            new Value.Property("localizedMessage"), new Value.Property("attemptedId"));
        assertThat(fields.get(4).value()).isInstanceOfSatisfying(Value.Id.class, id -> {
            assertThat(id.name()).isEqualTo("attemptedId");
            assertThat(id.node().typeName()).isEqualTo("Film");
        });
    }
}

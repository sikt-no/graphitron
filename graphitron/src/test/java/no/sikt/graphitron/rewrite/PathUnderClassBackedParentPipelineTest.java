package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @reference} path written under a parent a Java object backs. The store judges no such path
 * yet, so the walk answers for one that does not hold, naming the element rather than failing as a
 * fault of the generator's own.
 */
@PipelineTier
class PathUnderClassBackedParentPipelineTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        {key: "note_event_fk"}                                          | names a foreign key in each of the schemas
        {key: "film_language_id_fkey"}, {key: "customer_store_id_fkey"} | does not connect to table 'language', where the path stands
        {key: "film_language_id_fkey"}, {key: "film_pkey"}              | which table 'language' does not have
        """)
    void aPathThatDoesNotHoldIsRefused(String path, String reason) {
        assertThat(language(path)).isInstanceOfSatisfying(UnclassifiedField.class,
            field -> assertThat(field.rejection().message()).contains(reason));
    }

    @Test
    void aPathThatHoldsIsTaken() {
        assertThat(language("{key: \"film_language_id_fkey\"}")).isNotInstanceOf(UnclassifiedField.class);
    }

    private static Object language(String path) {
        return TestSchemaHelper.buildSchema("""
            type Language @table(name: "language") { name: String }
            type Payload { language: Language @reference(path: [%s]) }
            input Rating { filmId: Int rate: String }
            type Query { film: Language }
            type Mutation {
              rate(in: [Rating!]!): Payload @service(service: {
                className: "no.sikt.graphitron.rewrite.test.services.FilmRatingService",
                method: "rateFilmsWithLanguage", argMapping: "ratings: in"})
            }
            """.formatted(path)).field("Payload", "language");
    }
}

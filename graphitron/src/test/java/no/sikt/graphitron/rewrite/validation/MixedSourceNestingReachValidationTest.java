package no.sikt.graphitron.rewrite.validation;

import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mixed-source nesting reach negatives. A directiveless type reached both as a nesting projection of a
 * {@code @table} parent and as a producer-backed result now classifies and validates when every field is
 * readable in both shapes; this test pins a child readable in only one shape. The
 * jOOQ-record-carrier mix is the store's RESULT_SHAPES_CONFLICT, pinned by
 * {@code defects/fetcher-readers.graphqls}.
 *
 * <p>The former table-and-service clash this test's predecessor asserted (the dissolved
 * {@code ConstructorField}: a {@code @table} parent embedding a record-backed child) is now the
 * <em>positive</em> mixed-source case (a plain value type freely reused across source shapes, served by a
 * run-time {@code source instanceof Record} dispatch).
 */
@PipelineTier
class MixedSourceNestingReachValidationTest {

    // FilmDetails is reached both ways; `rating` resolves on both arms, but `description` is a film column
    // with no accessor on the backing FilmDetailsRating record — readable only as a column. The result-axis
    // own visit rejects it through the existing accessor path.
    private static final String CHILD_READABLE_ONLY_AS_COLUMN = """
        type FilmDetails { rating: String description: String }
        type Film @table(name: "film") { details: FilmDetails }
        type Query {
            film: Film
            prodFilmDetails: FilmDetails @service(service: {className: "no.sikt.graphitron.codereferences.dummyreferences.DummyService", method: "makeFilmDetailsRating"})
        }
        """;

    @Test
    void childReadableOnlyAsColumn_rejectsViaAccessorPath() {
        GraphitronSchema schema = TestSchemaHelper.buildSchema(CHILD_READABLE_ONLY_AS_COLUMN);

        GraphitronField description = schema.field("FilmDetails", "description");
        assertThat(description).isInstanceOf(UnclassifiedField.class);
        assertThat(validate(schema))
            .extracting(ValidationError::message)
            .anyMatch(m -> m.contains("FilmDetails.description"));
    }
}

package no.sikt.graphitron.rewrite.validation;

import no.sikt.graphitron.model.test.CorpusDocuments;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validator-tier coverage for a near-miss of the {@code @service} record-composite payload
 * carrier. The {@code CorpusDocuments} pins the positive classification only (a successful
 * classification); the build-time rejection is asserted here, in the per-shape {@code *ValidationTest}
 * style ({@code MixedSourceNestingReachValidationTest}), so the admitted shape and its near-miss are
 * pinned together rather than the rejection riding as unpinned prose.
 *
 * <p>Per <em>Validator mirrors classifier invariants</em>, the near-miss surfaces through an existing
 * recognizer rather than a new bespoke predicate kept complementary by hope: the unresolvable
 * {@code @field}-mapped child through the record-backed accessor-resolution rejection. Two producers
 * disagreeing on the composite element's backing class is the store's
 * {@code TYPE_BACKING_CONTESTED}, pinned by {@code defects/type-backing-contested}.
 */
@PipelineTier
class ServiceRecordCompositeCarrierValidationTest {

    private static final String TABLES = """
        type Film @table(name: "film") { title: String }
        type Actor @table(name: "actor") { firstName: String @field(name: "first_name") }
        type DbErr @error(handlers: [{handler: DATABASE}]) { path: [String!]!  message: String! }
        union CreateError = DbErr
        """;

    /**
     * The composite element binds, but a {@code @field}-mapped child is neither {@code @table}-backed
     * nor a resolvable accessor on the composite. The record-backed accessor resolution rejects the
     * child with the accessor-mismatch diagnostic.
     */
    @Test
    void fieldMappedChild_noMatchingAccessor_rejects() {
        var schema = TestSchemaHelper.buildSchema(TABLES + """
            type CreateFilmsResult {
                film: Film! @field(name: "filmRecord")
                actors: [Actor] @field(name: "actorRecords")
                bogus: String @field(name: "doesNotExist")
            }
            type CreateFilmsPayload { results: [CreateFilmsResult]  errors: [CreateError] }
            type Query { x: String }
            type Mutation {
                createFilms: CreateFilmsPayload
                    @service(service: {className: "no.sikt.graphitron.rewrite.TestServiceStub", method: "createFilmsWithActors"})
            }
            """);

        assertThat(validate(schema))
            .extracting(ValidationError::message)
            .anyMatch(m -> m.contains("CreateFilmsResult.bogus")
                && m.contains("no accessor")
                && m.contains("doesNotExist"));
    }

}

package no.sikt.graphitron.rewrite.validation;

import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.model.diagnostics.ValidationError;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.rewrite.validation.FieldValidationTestHelper.validate;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whole-schema validator passes over an outcome type, driven through {@code validate(schema)}
 * rather than per-field classification: an outcome's {@code @table}-bound data field beside its
 * errors field validates.
 */
@UnitTier
class OutcomeTypeValidationTest {

    /** The outcome's producer: a hop-less {@code @routine} write returning {@code SakPayload}. */
    private static final String ROUTINE_SAK = """
            type Rental @table(name: "rental") { rentalId: Int! @field(name: "rental_id") }
            type Query { x: String }
            type Mutation {
              sak(inventoryId: Int!, customerId: Int!): SakPayload
                @routine(name: "rent_film", argMapping: "pInventoryId: inventoryId, pCustomerId: customerId")
            }
            """;

    @Test
    void outcomePayloadWithTableDataField_isNotRejected() {
        // A @table-bound DataLoader data field (BatchedTableField) sibling to a WrapperArm
        // errors field under a root producer's payload must validate. The retired allow-list rejected
        // it (BatchedTableField was not on OUTCOME_TYPE_ARM_SWITCHED_DATA_CHANNEL_VARIANTS) even
        // though the field arm-switches correctly inside its generated DataLoader fetcher; a
        // @table-bound DataLoader data field is a generator capability, not an author error. The
        // structural check replacing the allow-list rejects only siblings that would fall through to
        // graphql-java's default PropertyDataFetcher, which a BatchedTableField does not. See the
        // emission counterpart in FetcherPipelineTest.outcomePayload_tableDataField_* and the
        // execution round-trip in GraphQLQueryTest.submitFilmReviewWithFilm_*.
        var schema = TestSchemaHelper.buildSchema("""
            type ValidationErr @error(handlers: [{handler: VALIDATION}]) {
                path: [String!]!
                message: String!
            }
            type DbErr @error(handlers: [{handler: DATABASE, sqlState: "23503"}]) {
                path: [String!]!
                message: String!
            }
            union SakError = ValidationErr | DbErr
            type SakPayload {
                rental: Rental
                errors: [SakError]
            }
            """ + ROUTINE_SAK);

        // Precondition: the @table sibling classifies as a DataLoader-backed BatchedTableField (the
        // variant the allow-list excluded), and the errors field is on the WrapperArm transport, so
        // the structural pass actually exercises the pairing rather than passing vacuously.
        assertThat(schema.field("SakPayload", "rental")).isInstanceOf(ChildField.BatchedTableField.class);
        assertThat(schema.field("SakPayload", "errors")).isInstanceOf(ChildField.ErrorsField.class);

        assertThat(validate(schema))
            .extracting(ValidationError::message)
            .noneMatch(m -> m.contains("PropertyDataFetcher")
                || m.contains("arm-switch")
                || m.contains("WrapperArm errors transport requires"));
    }
}

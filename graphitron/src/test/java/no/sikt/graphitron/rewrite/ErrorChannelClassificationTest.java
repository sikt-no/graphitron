package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ErrorChannel;
import no.sikt.graphitron.rewrite.model.GraphitronField.UnclassifiedField;
import no.sikt.graphitron.rewrite.model.MutationField;
import no.sikt.graphitron.rewrite.model.QueryField;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Carrier classifier: every {@link no.sikt.graphitron.rewrite.model.MutationField} variant carries an {@link ErrorChannel} when the payload type's field set
 * declares an {@code errors}-shaped field: a nullable list of a union or an interface whose every
 * member is {@code @error}, or of one {@code @error} type itself. The channel rides the {@code Outcome} wrapper; no payload class is
 * constructed. The channel rules are exercised through a payload-returning DML {@code @mutation}
 * ({@code DML_SAK}); the cases whose subject is the {@code @service} outcome path itself (the
 * handler accessor check, child producers, a backing class's own errors member) use
 * {@code SakPayload} (in {@code dummyreferences}) as the payload a service returns.
 */
@UnitTier
class ErrorChannelClassificationTest {

    private static final String SERVICE_DECL =
        "@service(service: {className: \"no.sikt.graphitron.rewrite.TestServiceStub\", method: \"runSak\"})";

    /**
     * The producer the channel rules are exercised through: a single-row DML UPDATE returning
     * {@code SakPayload}, whose one data field is a {@code Film}. Each test declares its own
     * {@code SakPayload} and {@code @error} types ahead of it.
     */
    private static final String DML_SAK = """
            type Film @table(name: "film") { title: String }
            input FilmInput { filmId: Int! @field(name: "film_id") title: String @field(name: "title") }
            type Query { x: String }
            type Mutation { sak(in: FilmInput!): SakPayload @mutation(typeName: UPDATE, table: "film") }
            """;

    private static final String UNION_ERROR_DML_PAYLOAD_SDL = """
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
                film: Film
                errors: [SakError]
            }
            """;

    private static final String SAK_ERRORS_SDL = """
            type ValidationErr @error(handlers: [{handler: VALIDATION}]) {
                path: [String!]!
                message: String!
            }
            union SakError = ValidationErr
            """;

    // ===== Carrier-walk error channel binding =====

    private static final String CARRIER_WALK_ERROR_SDL = """
            type SimpleErr @error(handlers: [{handler: GENERIC, className: "java.lang.RuntimeException"}]) {
                path: [String!]!
                message: String!
            }
            union CarrierError = SimpleErr
            type Film @table(name: "film") { title: String }
            input FilmInput { filmId: Int! @field(name: "film_id") title: String }
            """;

    @Test
    void payloadErrorsField_classifiesAsErrorsFieldWithWrapperArmTransport() {
        // A plain SDL Object carrier (bound to a JooqTableRecordType after promotion) with an
        // errors-shaped field admits at the structural DML-payload scan. The errors field
        // classifies as ChildField.ErrorsField, which FetcherEmitter reads at emit time. The
        // mutation classifies as
        // MutationBulkDmlRecordField and FieldBuilder.detectStructuralDmlErrorChannel wires
        // the channel onto its Optional<ErrorChannel> slot.
        var schema = TestSchemaHelper.buildSchema(CARRIER_WALK_ERROR_SDL + """
            type FilmPayload { films: [Film!] errors: [CarrierError!] }
            type Query { x: String }
            type Mutation { updateFilms(in: [FilmInput!]!): FilmPayload @mutation(typeName: UPDATE, table: "film") }
            """);

        var errorsField = schema.field("FilmPayload", "errors");
        assertThat(errorsField).isInstanceOf(no.sikt.graphitron.rewrite.model.ChildField.ErrorsField.class);
        var ef = (no.sikt.graphitron.rewrite.model.ChildField.ErrorsField) errorsField;
        assertThat(ef).isInstanceOf(no.sikt.graphitron.rewrite.model.ChildField.ErrorsField.class);
        assertThat(ef.errorTypes()).extracting(et -> et.name()).containsExactly("SimpleErr");
    }

    // ===== The single @error type as the errors field's element =====

    private static final String DB_ERR_SDL = """
            type DbErr @error(handlers: [{handler: DATABASE, sqlState: "23503"}]) {
                path: [String!]!
                message: String!
            }
            """;

    @Test
    void singleErrorTypeElement_backingClassWithoutErrorsMember_bindsAndCarries() {
        // The backing class declares the data field only. The binding pass runs before the error
        // index exists and reads the SDL alone, so it must not take the @error-typed list for the
        // payload's one data field: the payload binds to DataOnlyPayload and its errors field forms.
        var schema = build(DB_ERR_SDL + """
            type ReviewPayload {
                data: String
                errors: [DbErr]
            }
            type Query {
                review: ReviewPayload @service(service: {className: "no.sikt.graphitron.rewrite.TestServiceStub", method: "runDataOnly"})
            }
            """);

        assertThat(schema.field("ReviewPayload", "errors")).isInstanceOf(ChildField.ErrorsField.class);
        assertThat(schema.field("ReviewPayload", "data")).isNotInstanceOf(UnclassifiedField.class);
    }

    private static Optional<? extends ErrorChannel> channelOf(GraphitronSchema schema) {
        return ((no.sikt.graphitron.rewrite.model.MutationField) schema.field("Mutation", "sak")).errorChannel();
    }

    private GraphitronSchema build(String schemaText) {
        return TestSchemaHelper.buildSchema(schemaText);
    }
}

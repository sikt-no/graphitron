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

    @Test
    void dmlPayloadHasErrorsField_populatesErrorChannel() {
        var schema = build(UNION_ERROR_DML_PAYLOAD_SDL + DML_SAK);

        var channel = channelOf(schema);
        // The channel rides the Outcome wrapper as ErrorChannel.Mapped; no developer payload
        // class is constructed on the error path.
        assertThat(channel).get().isInstanceOf(ErrorChannel.Mapped.class);
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("ValidationErr", "DbErr");
    }

    @Test
    void payloadWithoutErrorsField_producesNoChannel() {
        var schema = build("""
            type SakPayload {
                film: Film
            }
            """ + DML_SAK);

        assertThat(channelOf(schema)).isEmpty();
    }

    private static final String SAK_ERRORS_SDL = """
            type ValidationErr @error(handlers: [{handler: VALIDATION}]) {
                path: [String!]!
                message: String!
            }
            union SakError = ValidationErr
            """;

    @Test
    void nonNullListSuccessProjectionField_isAccepted() {
        // A non-null plain list answers [] on the ErrorList arm, so it has a value to give there and
        // the carrier classifies; the list's element nullability does not matter. A list data field
        // pairs with a bulk input, so the producer is a bulk DML UPDATE.
        for (var dataType : java.util.List.of("[Film!]!", "[Film]!")) {
            var schema = build(SAK_ERRORS_SDL + """
                type Film @table(name: "film") { title: String }
                input FilmInput { filmId: Int! @field(name: "film_id") title: String }
                type SakPayload {
                    films: %s
                    errors: [SakError]
                }
                type Query { x: String }
                type Mutation { sak(in: [FilmInput!]!): SakPayload @mutation(typeName: UPDATE, table: "film") }
                """.formatted(dataType));

            assertThat(schema.field("Mutation", "sak"))
                .as("films: %s", dataType)
                .isInstanceOf(MutationField.MutationBulkDmlRecordField.class);
        }
    }

    @Test
    void validationCoexistsWithBroadExceptionHandler_isAccepted() {
        // VALIDATION runs as a wrapper pre-execution step and never reaches the dispatcher,
        // so a coexisting broad ExceptionHandler is not a shadowing risk. Each runtime arm has
        // its own source path: validation violations come back from Validator.validate ahead
        // of the body call; any post-body throw flows through the dispatch arm matched by the
        // GENERIC handler.
        var schema = build("""
            type ValidationErr @error(handlers: [{handler: VALIDATION}]) {
                path: [String!]!
                message: String!
            }
            type RuntimeErr @error(handlers: [{handler: GENERIC, className: "java.lang.RuntimeException"}]) {
                path: [String!]!
                message: String!
            }
            union SakError = ValidationErr | RuntimeErr
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("ValidationErr", "RuntimeErr");
    }

    @Test
    void validationCoexistsWithNarrowExceptionHandler_isAccepted() {
        // VALIDATION + a narrow ExceptionHandler is fine; both source paths are independent
        // (wrapper pre-step for validation, dispatcher source-order match for IAE).
        var schema = build("""
            type ValidationErr @error(handlers: [{handler: VALIDATION}]) {
                path: [String!]!
                message: String!
            }
            type ArgErr @error(handlers: [{handler: GENERIC, className: "java.lang.IllegalArgumentException"}]) {
                path: [String!]!
                message: String!
            }
            union SakError = ValidationErr | ArgErr
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("ValidationErr", "ArgErr");
    }

    @Test
    void rule8_crossVariantOverlapIsAccepted() {
        // ExceptionHandler(SQLException) and DatabaseHandler(SqlState "23503") are different
        // variants. They may both match the same SQLException; §3 source-order picks the first.
        // This is the canonical "specific arm before fallback" pattern and must NOT be rejected.
        var schema = build("""
            type FkErr @error(handlers: [{handler: DATABASE, sqlState: "23503"}]) {
                path: [String!]!
                message: String!
            }
            type DbErr @error(handlers: [{handler: GENERIC, className: "java.sql.SQLException"}]) {
                path: [String!]!
                message: String!
            }
            union SakError = FkErr | DbErr
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("FkErr", "DbErr");
    }

    @Test
    void rule8_genericSqlExceptionAndDatabaseWithSameMatches_bothAdmitted() {
        // {GENERIC, className: SQLException, matches: X} tests X against the SQLException's own
        // message; {DATABASE, matches: X} also tests the wrappers above it. Different variants
        // reaching different exceptions, so the overlap is admitted.
        var schema = build("""
            type Generic @error(handlers: [{handler: GENERIC, className: "java.sql.SQLException", matches: "BANKKONTONR"}]) {
                path: [String!]!
                message: String!
            }
            type Database @error(handlers: [{handler: DATABASE, matches: "BANKKONTONR"}]) {
                path: [String!]!
                message: String!
            }
            union SakError = Generic | Database
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("Generic", "Database");
    }

    @Test
    void rule8_distinctMatchesValuesDoNotCollide() {
        // Two ExceptionHandler entries with the same className but different `matches` substrings
        // are NOT a duplicate: tuple equality treats absent matches as distinct from any present
        // matches, and two present-matches values discriminate on the substring filter. Both
        // arms are reachable (different incoming messages select different mappings).
        var schema = build("""
            type WithMatches @error(handlers: [
                {handler: GENERIC, className: "java.lang.IllegalArgumentException", matches: "foo"}
            ]) {
                path: [String!]!
                message: String!
            }
            type WithoutMatches @error(handlers: [
                {handler: GENERIC, className: "java.lang.IllegalArgumentException"}
            ]) {
                path: [String!]!
                message: String!
            }
            union SakError = WithMatches | WithoutMatches
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        assertThat(channel.get().mappedErrorTypes())
            .extracting(et -> et.name())
            .containsExactly("WithMatches", "WithoutMatches");
    }

    @Test
    void mutationDmlField_tableReturn_carriesEmptyChannel() {
        // DML mutations return @table or ID. @table-returning fetchers build no ErrorChannel:
        // the carrier helper is gated on ResultReturnType, and a jOOQ Record return has no
        // payload-factory shape to construct into. Verifies the error-channel slot is wired
        // and the UPDATE variant produces an empty channel rather than null.
        var schema = build("""
            type Film @table(name: "film") { title: String }
            input FilmInput { filmId: Int! @field(name: "film_id") title: String }
            type Query { x: String }
            type Mutation { updateFilm(in: FilmInput!): Film @mutation(typeName: UPDATE) }
            """);

        var f = (MutationField.DmlTableField) schema.field("Mutation", "updateFilm");
        assertThat(f.errorChannel()).isEqualTo(Optional.<ErrorChannel>empty());
    }

    @Test
    void extraField_fieldDirectiveRemapsAccessor_classifiesWithOverride() {
        // @field(name:) on an extra field names the source-class accessor when it diverges
        // from the SDL field name. `detail` has no getDetail() on RuntimeException, but
        // @field(name: "localizedMessage") remaps to Throwable.getLocalizedMessage(), and the
        // classified ErrorType the channel carries holds the override.
        var schema = build("""
            type RemapErr @error(handlers: [{handler: GENERIC, className: "java.lang.RuntimeException"}]) {
                path: [String!]!
                message: String!
                detail: String @field(name: "localizedMessage")
            }
            union SakError = RemapErr
            type SakPayload {
                film: Film
                errors: [SakError]
            }
            """ + DML_SAK);

        var channel = channelOf(schema);
        assertThat(channel).isPresent();
        var errorType = channel.get().mappedErrorTypes().stream()
            .filter(et -> et.name().equals("RemapErr")).findFirst().orElseThrow();
        assertThat(errorType.accessorOverrides())
            .extracting(o -> o.sdlFieldName(), o -> o.accessorBase())
            .containsExactly(tuple("detail", "localizedMessage"));
        assertThat(errorType.accessorBaseFor("detail")).isEqualTo("localizedMessage");
    }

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

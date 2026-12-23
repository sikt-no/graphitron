package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline test for {@link ErrorRouterClassGenerator}: SDL-independent emission of the runtime
 * {@code ErrorRouter} class. Asserts the claim arm and sealed-style {@code Mapping} taxonomy
 * are present in the produced {@link TypeSpec}, and that the catch-arm and claim-record
 * signatures are the ones the emitted callers spell. What dispatch does is asserted on generated
 * code, in {@code ErrorDispatchOrderTest}.
 */
@UnitTier
class ErrorRouterClassGeneratorTest {

    @Test
    void emits_singleErrorRouterClass() {
        var specs = ErrorRouterClassGenerator.generate("com.example");
        assertThat(specs).hasSize(1);
        assertThat(specs.get(0).name()).isEqualTo("ErrorRouter");
        assertThat(specs.get(0).modifiers()).contains(Modifier.PUBLIC, Modifier.FINAL);
    }

    @Test
    void emits_mappingNestedInterfaceWithMatchDescriptionAndErrorType() {
        // Source-direct dispatch: Mapping has match(), description() and errorType() only. The
        // matched source goes into the errors list directly and graphql-java's
        // PropertyDataFetcher reads each declared @error field off the source.
        var router = generate();
        TypeSpec mapping = nested(router, "Mapping");
        assertThat(mapping.kind().name()).isEqualTo("INTERFACE");
        assertThat(mapping.methodSpecs()).extracting(MethodSpec::name)
            .containsExactlyInAnyOrder("match", "description", "errorType");
    }

    @Test
    void mapping_match_takesTheOuterExceptionAndTheCandidate() {
        // A DATABASE mapping's matches text is tested against every link from the outer
        // exception down to the candidate, so match sees both.
        var match = method(nested(generate(), "Mapping"), "match");
        assertThat(match.returnType().toString()).isEqualTo("boolean");
        assertThat(match.parameters()).extracting(p -> p.type().toString())
            .containsExactly("java.lang.Throwable", "java.lang.Throwable");
        assertThat(match.parameters()).extracting(p -> p.name())
            .containsExactly("outer", "candidate");
    }

    @Test
    void emits_twoConcreteMappingClassesTheTablesTheKindAndThePrivateClaimRecord() {
        // ValidationMapping retired with §5: validation runs as a wrapper pre-execution step,
        // not via the dispatcher, so its Mapping shape is no longer needed. Every DATABASE
        // discriminator is one DatabaseMapping.
        var router = generate();
        var nestedNames = router.typeSpecs().stream().map(TypeSpec::name).toList();
        assertThat(nestedNames).containsExactlyInAnyOrder(
            "Mapping",
            "ExceptionMapping",
            "DatabaseMapping",
            "Handlers",
            "OuterKind",
            "Claims",
            "OutboxEmitException");
        assertThat(nested(router, "Claims").modifiers()).contains(Modifier.PRIVATE, Modifier.STATIC);
    }

    @Test
    void exceptionMapping_carriesClassMatchesDescription_andOverridesMatchAndDescription() {
        var router = generate();
        var em = nested(router, "ExceptionMapping");
        assertThat(em.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL);
        assertThat(em.fieldSpecs()).extracting(f -> f.name())
            .containsExactly("errorType", "exceptionClass", "matches", "description");
        assertThat(em.methodSpecs()).extracting(MethodSpec::name)
            .contains("match", "description", "errorType")
            .doesNotContain("build");
    }

    @Test
    void databaseMapping_carriesBothDiscriminatorsMatchesAndDescription() {
        var router = generate();
        var dm = nested(router, "DatabaseMapping");
        assertThat(dm.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL);
        assertThat(dm.fieldSpecs()).extracting(f -> f.name())
            .containsExactly("errorType", "sqlState", "vendorCode", "matches", "description");
        var ctor = dm.methodSpecs().stream().filter(MethodSpec::isConstructor).findFirst().orElseThrow();
        assertThat(ctor.parameters()).extracting(p -> p.name())
            .containsExactly("errorType", "sqlState", "vendorCode", "matches", "description");
        assertThat(method(dm, "match").parameters()).extracting(p -> p.name())
            .containsExactly("outer", "candidate");
    }

    @Test
    void claim_signature_returnsTheClaimedThrowable() {
        var claim = method(generate(), "claim");
        assertThat(claim.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(claim.returnType().toString()).isEqualTo("java.lang.Throwable");
        assertThat(claim.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "Handlers",
            "graphql.schema.DataFetchingEnvironment");
    }

    @Test
    void claimedInAndClaimedAs_takeANameTheSourceAndTheContext() {
        for (var name : List.of("claimedIn", "claimedAs")) {
            var reader = method(generate(), name);
            assertThat(reader.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
            assertThat(reader.returnType().toString()).isEqualTo("Mapping");
            assertThat(reader.parameters()).extracting(p -> p.type().toString()).containsExactly(
                "java.lang.String",
                "java.lang.Throwable",
                "graphql.GraphQLContext");
        }
    }

    @Test
    void redact_signature_isGenericOnTheFieldsDataType() {
        var redact = method(generate(), "redact");
        assertThat(redact.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(redact.typeVariables()).extracting(t -> t.name()).containsExactly("P");
        assertThat(redact.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "graphql.schema.DataFetchingEnvironment");
    }

    @Test
    void newReference_signature_takesTheThrowAndTheEnvironment() {
        var newReference = method(generate(), "newReference");
        assertThat(newReference.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(newReference.returnType().toString()).isEqualTo("java.lang.String");
        assertThat(newReference.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "graphql.schema.DataFetchingEnvironment");
    }

    @Test
    void describe_signature_isPublic_andAnswersAnOptionalSummary() {
        // Public because a consumer's FetcherErrorLog and the tenant fan-out's default line call it.
        var describe = method(generate(), "describe");
        assertThat(describe.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(describe.returnType().toString()).isEqualTo("java.util.Optional<java.lang.String>");
        assertThat(describe.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "graphql.schema.DataFetchingEnvironment");
    }

    @Test
    void theUnmatchedReport_andTheFailureItKeysOn_arePrivate() {
        // Both unmatched dispositions report through one helper, which is the router's own business.
        var router = generate();
        var report = method(router, "reportUnmatched");
        assertThat(report.modifiers()).contains(Modifier.PRIVATE, Modifier.STATIC);
        assertThat(report.returnType().toString()).isEqualTo("java.lang.String");
        assertThat(report.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "graphql.schema.DataFetchingEnvironment",
            "java.lang.String");
        var failureOf = method(router, "failureOf");
        assertThat(failureOf.modifiers()).contains(Modifier.PRIVATE, Modifier.STATIC);
        assertThat(failureOf.returnType().toString()).isEqualTo("java.lang.Throwable");
    }

    @Test
    void theClaimRecord_keepsUnmatchedReferencesApartFromClaimedOnes() {
        // recordClaim reads a claimed source's reference as "matched was already called", so an
        // unmatched failure's reference lives in a map of its own, behind accessors of its own.
        var claims = nested(generate(), "Claims");
        assertThat(claims.fieldSpecs()).extracting(f -> f.name())
            .containsExactly("claims", "references", "unmatchedReferences");
        assertThat(claims.methodSpecs()).extracting(MethodSpec::name)
            .contains("referenceOf", "assignReference", "unmatchedReferenceOf", "assignUnmatchedReference");
    }

    @Test
    void loaderOptions_signature_isPublic_andAnswersTheLoadersOptions() {
        // Every loader construction names it, so it is public, and it is where the consumer's
        // BatchSizeLimit is asked.
        var loaderOptions = method(generate(), "loaderOptions");
        assertThat(loaderOptions.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(loaderOptions.returnType().toString()).isEqualTo("org.dataloader.DataLoaderOptions");
        assertThat(loaderOptions.parameters()).extracting(p -> p.type().toString())
            .containsExactly("graphql.schema.DataFetchingEnvironment");
        assertThat(ErrorRouterClassGenerator.batchSizeLimitClass("com.example").toString())
            .isEqualTo("com.example.schema.BatchSizeLimit");
    }

    @Test
    void clientMessage_signature_takesTheSourceTheDefaultAndTheEnvironment() {
        var clientMessage = method(generate(), "clientMessage");
        assertThat(clientMessage.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(clientMessage.returnType().toString()).isEqualTo("java.lang.String");
        assertThat(clientMessage.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "java.lang.Throwable",
            "java.lang.String",
            "graphql.schema.DataFetchingEnvironment");
    }

    @Test
    void defaultResponse_isAPrivateStaticFetcherErrorResponse() {
        // The generated defaults are spelled on the interface: the router answers through a
        // default instance rather than restating them, and settles only a missing message itself.
        var field = generate().fieldSpecs().stream()
            .filter(f -> f.name().equals("DEFAULT_RESPONSE"))
            .findFirst().orElseThrow();
        assertThat(field.modifiers()).contains(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL);
        assertThat(field.type().toString()).isEqualTo("com.example.schema.FetcherErrorResponse");
    }

    @Test
    void toConfiguredLog_signature_takesTheEnvironmentTheReferenceAndTheLogCall() {
        var router = generate();
        var toConfiguredLog = method(router, "toConfiguredLog");
        assertThat(toConfiguredLog.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(toConfiguredLog.returnType().toString()).isEqualTo("boolean");
        assertThat(toConfiguredLog.parameters()).extracting(p -> p.type().toString()).containsExactly(
            "graphql.schema.DataFetchingEnvironment",
            "java.lang.String",
            "java.util.function.Consumer<com.example.schema.FetcherErrorLog>");
    }

    @Test
    void surfaceClientErrorOrRedact_surfacesClientErrorElseFallsThroughToRedact() {
        // The no-channel disposition surfaces a GraphitronClientException's real message and
        // otherwise reuses redact unchanged (the privacy contract for internal faults).
        var router = generate();
        var surface = method(router, "surfaceClientErrorOrRedact");
        String body = surface.code().toString();
        assertThat(body)
            .contains("t = t.getCause()")
            .contains("instanceof com.example.schema.GraphitronClientException")
            .contains("return redact(thrown, env)");
    }

    @Test
    void noChannelRouterCall_emitsSurfaceClientErrorOrRedact() {
        // The one definition of the no-channel disposition every emit site consults —
        // sync catch arms and async .exceptionally arms alike route through
        // surfaceClientErrorOrRedact, parameterised on the local throwable's name.
        assertThat(ErrorRouterClassGenerator.noChannelRouterCall("com.example", "e").toString())
            .isEqualTo("com.example.schema.ErrorRouter.surfaceClientErrorOrRedact(e, env)");
        assertThat(ErrorRouterClassGenerator.noChannelRouterCall("com.example", "t").toString())
            .isEqualTo("com.example.schema.ErrorRouter.surfaceClientErrorOrRedact(t, env)");
    }

    @Test
    void noConstructor_otherThanPrivateNoArg() {
        var router = generate();
        var ctors = router.methodSpecs().stream()
            .filter(MethodSpec::isConstructor)
            .toList();
        assertThat(ctors).hasSize(1);
        assertThat(ctors.get(0).modifiers()).contains(Modifier.PRIVATE);
        assertThat(ctors.get(0).parameters()).isEmpty();
    }

    private static TypeSpec generate() {
        List<TypeSpec> specs = ErrorRouterClassGenerator.generate("com.example");
        return specs.get(0);
    }

    private static TypeSpec nested(TypeSpec parent, String name) {
        return parent.typeSpecs().stream()
            .filter(t -> name.equals(t.name()))
            .findFirst()
            .orElseThrow(() -> new AssertionError(
                "nested type '" + name + "' not found in " + parent.name()
                    + " (have: " + parent.typeSpecs().stream().map(TypeSpec::name).toList() + ")"));
    }

    private static MethodSpec method(TypeSpec spec, String name) {
        return spec.methodSpecs().stream()
            .filter(m -> name.equals(m.name()))
            .findFirst()
            .orElseThrow(() -> new AssertionError(
                "method '" + name + "' not found on " + spec.name()
                    + " (have: " + spec.methodSpecs().stream().map(MethodSpec::name).toList() + ")"));
    }
}

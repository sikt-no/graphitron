package no.sikt.graphitron.rewrite.generators.schema;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

@UnitTier
class GraphitronFacadeGeneratorTest {

    private static GraphitronSchema emptySchema() {
        return new GraphitronSchema(Map.of(), Map.of());
    }

    @Test
    void generate_returnsExactlyOneClassNamedGraphitron() {
        List<TypeSpec> result = GraphitronFacadeGenerator.generate(emptySchema(), "com.example");
        assertThat(result).hasSize(1);
        assertThat(result.get(0).name()).isEqualTo("Graphitron");
    }

    @Test
    void generatedClass_isPublicFinal() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0);
        assertThat(spec.modifiers()).contains(Modifier.PUBLIC, Modifier.FINAL);
    }

    @Test
    void generatedClass_exposesBuildSchemaBothFactoriesNewGraphQLAndRuntime() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0);
        assertThat(spec.methodSpecs()).extracting(m -> m.name())
            .containsExactly("buildSchema", "buildSchema", "newExecutionInput", "newOwnedExecutionInput", "newGraphQL",
                "runtime", "runtime", "schemaSdl", "requestRejection", "afterCommit");
    }

    @Test
    void anAcceptingBuildHasNoEscapeHatch_soTheFactoryIsNotWritten() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", false, false,
            no.sikt.graphitron.emit.SessionIdentityRows.empty(), true, false).get(0);
        assertThat(spec.methodSpecs()).extracting(m -> m.name())
            .doesNotContain("newExecutionInput")
            .contains("newOwnedExecutionInput", "requestRejection");
        assertThat(spec.toString()).doesNotContain("#newExecutionInput");
    }

    // ===== what an adapter reaches by method reference =====

    private static java.util.List<com.palantir.javapoet.MethodSpec> methodsNamed(String name) {
        return GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0).methodSpecs().stream()
            .filter(m -> m.name().equals(name))
            .toList();
    }

    @Test
    void buildSchema_hasANoArgumentFormAnAdapterCanPassAsASupplier() {
        var noArg = methodsNamed("buildSchema").stream().filter(m -> m.parameters().isEmpty()).toList();
        assertThat(noArg).hasSize(1);
        assertThat(noArg.get(0).modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(noArg.get(0).returnType().toString()).isEqualTo("graphql.schema.GraphQLSchema");
    }

    @Test
    void runtime_hasASettingsFormBesideTheDialectForm() {
        assertThat(methodsNamed("runtime")).extracting(m -> m.parameters().stream().map(p -> p.type().toString()).toList())
            .containsExactlyInAnyOrder(
                java.util.List.of("org.jooq.SQLDialect"),
                java.util.List.of("org.jooq.SQLDialect", "org.jooq.conf.Settings"));
        assertThat(methodsNamed("runtime")).allSatisfy(m -> {
            assertThat(m.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
            assertThat(m.returnType().toString()).isEqualTo("com.example.schema.GraphitronRuntime");
        });
    }

    @Test
    void requestRejection_takesAThrowableAndAnswersWhatRejectedTheRequestInEveryBuild() {
        // Present in every build, session identity or not, so an adapter's constructor argument
        // compiles whichever way the build is configured.
        var method = methodsNamed("requestRejection").get(0);
        assertThat(method.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(method.parameters()).extracting(p -> p.type().toString()).containsExactly("java.lang.Throwable");
        assertThat(method.returnType().toString()).isEqualTo("java.util.Optional<java.lang.Throwable>");
    }

    @Test
    void sessionHandle_isWrittenOnlyInAHandleBuild_typedAsTheHandleClass() {
        var handle = com.palantir.javapoet.ClassName.get("com.example.auth", "Innlogging");
        var handled = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", false, false,
            no.sikt.graphitron.rewrite.session.SessionIdentityFixtures.handled(handle), false, true).get(0);
        var read = handled.methodSpecs().stream().filter(m -> m.name().equals("sessionHandle")).toList();
        assertThat(read).hasSize(1);
        assertThat(read.get(0).modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(read.get(0).returnType()).isEqualTo(handle);
        assertThat(read.get(0).parameters()).extracting(p -> p.type().toString())
            .containsExactly("org.jooq.DSLContext");

        for (var identity : List.of(no.sikt.graphitron.emit.SessionIdentityRows.empty(),
                no.sikt.graphitron.emit.SessionIdentityRows.handleLess())) {
            var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", false, false,
                identity, false, true).get(0);
            assertThat(spec.methodSpecs()).extracting(m -> m.name()).doesNotContain("sessionHandle");
        }
    }

    @ParameterizedTest(name = "federationLink={0}, usesOneOf={1}")
    @CsvSource({"false, false", "true, false", "true, true"})
    void schemaSdl_isPublicStaticTakingTheSchemaReturningString(boolean federationLink, boolean usesOneOf) {
        var methods = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", federationLink, usesOneOf, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true)
            .get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("schemaSdl"))
            .toList();
        assertThat(methods).hasSize(1);
        var method = methods.get(0);
        assertThat(method.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(method.returnType().toString()).isEqualTo("java.lang.String");
        assertThat(method.parameters()).extracting(p -> p.type().toString())
            .containsExactly("graphql.schema.GraphQLSchema");
    }

    @Test
    void buildSchema_isPublicStaticReturningGraphQLSchema() {
        var method = findFirstMethod("buildSchema", false);
        assertThat(method.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(method.returnType().toString()).isEqualTo("graphql.schema.GraphQLSchema");
    }

    @Test
    void buildSchema_takesConsumerOfGraphQLSchemaBuilderNamedCustomizer() {
        var method = findFirstMethod("buildSchema", false);
        assertThat(method.parameters()).hasSize(1);
        assertThat(method.parameters().get(0).name()).isEqualTo("customizer");
        assertThat(method.parameters().get(0).type().toString())
            .isEqualTo("java.util.function.Consumer<graphql.schema.GraphQLSchema.Builder>");
    }

    @Test
    void buildSchema_delegatesToGraphitronSchemaBuild() {
        var body = findFirstMethod("buildSchema", false).code().toString();
        assertThat(body).contains("return com.example.schema.GraphitronSchema.build(customizer)");
    }

    @Test
    void buildSchema_javadocDocumentsTheAdditiveOnlyContract() {
        var javadoc = findFirstMethod("buildSchema", false).javadoc().toString();
        assertThat(javadoc)
            .contains("Use additive methods only")
            .contains(".query()")
            .contains(".mutation()")
            .contains(".subscription()")
            .contains("clearDirectives()")
            .contains(".codeRegistry(GraphQLCodeRegistry)")
            .contains("UnaryOperator");
    }

    // ===== newExecutionInput =====

    @Test
    void newExecutionInput_emptySchemaCollapsesToSingleDslContextParameter() {
        var newExecutionInput = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("newExecutionInput"))
            .findFirst()
            .orElseThrow();
        assertThat(newExecutionInput.parameters()).hasSize(1);
        assertThat(newExecutionInput.parameters().get(0).name()).isEqualTo("defaultDsl");
        assertThat(newExecutionInput.parameters().get(0).type().toString()).isEqualTo("org.jooq.DSLContext");
    }

    @Test
    void newExecutionInput_returnsExecutionInputBuilder() {
        var newExecutionInput = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("newExecutionInput"))
            .findFirst()
            .orElseThrow();
        assertThat(newExecutionInput.returnType().toString()).isEqualTo("graphql.ExecutionInput.Builder");
        assertThat(newExecutionInput.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
    }

    @Test
    void newExecutionInput_bodyPutsDslContextAndSingletonImplOnGraphQLContext() {
        var body = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("newExecutionInput"))
            .findFirst()
            .orElseThrow()
            .code()
            .toString();
        // The body null-checks defaultDsl, populates the graphQLContext with the DSLContext.class
        // key and the singleton GraphitronContextImpl under GraphitronContext.class, and attaches
        // a fresh DataLoaderRegistry.
        assertThat(body)
            .contains("java.util.Objects.requireNonNull(defaultDsl")
            .contains("b.put(org.jooq.DSLContext.class, defaultDsl)")
            .contains("com.example.schema.GraphitronContext.GraphitronContextImpl.INSTANCE")
            .contains("new org.dataloader.DataLoaderRegistry()");
    }

    // ===== newOwnedExecutionInput (owned-connection path) =====

    @Test
    void newOwnedExecutionInput_emptySchemaTakesTheConnectionSourceAlone() {
        // The request's connection source is the one leading parameter in every build; a mount's
        // payload parameters are ordinary contextArguments, so a schema declaring none takes
        // nothing else.
        var owned = ownedFactory(emptySchema());
        assertThat(owned.parameters()).extracting(p -> p.type() + " " + p.name())
            .containsExactly("com.example.schema.ConnectionSource source");
        assertThat(owned.returnType().toString()).isEqualTo("graphql.ExecutionInput.Builder");
        assertThat(owned.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
    }

    @Test
    void newOwnedExecutionInput_bodyWritesTheSingletonButNeverADslContext() {
        var body = ownedFactory(emptySchema()).code().toString();
        // The owned path publishes the singleton and the name-keyed contextArguments, but never
        // a DSLContext: the typed DSLContext.class key belongs to the escape-hatch factory
        // alone, which is what lets getDslContext distinguish the modes structurally.
        assertThat(body)
            .contains("com.example.schema.GraphitronContext.GraphitronContextImpl.INSTANCE")
            .contains("new org.dataloader.DataLoaderRegistry()")
            .doesNotContain("DSLContext.class")
            .doesNotContain("CLAIMS_KEY");
    }

    private static com.palantir.javapoet.MethodSpec ownedFactory(no.sikt.graphitron.rewrite.GraphitronSchema schema) {
        return GraphitronFacadeGenerator.generate(schema, "com.example").get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("newOwnedExecutionInput"))
            .findFirst()
            .orElseThrow();
    }

    // ===== newGraphQL =====

    @Test
    void newGraphQL_isPublicStaticReturningGraphQLBuilder() {
        var method = findFirstMethod("newGraphQL", false);
        assertThat(method.modifiers()).contains(Modifier.PUBLIC, Modifier.STATIC);
        assertThat(method.returnType().toString()).isEqualTo("graphql.GraphQL.Builder");
        assertThat(method.parameters()).isEmpty();
    }

    @Test
    void newGraphQL_emitsCallerOwnsEverythingNoticeOncePerProcess() {
        // The escape-hatch engine attaches no instrumentation, so the caller owns
        // transactions and identity; newGraphQL() warns that once, guarded by the AtomicBoolean so a
        // rebuilt engine does not re-log it.
        var body = findFirstMethod("newGraphQL", false).code().toString();
        assertThat(body)
            .contains("ESCAPE_HATCH_NOTICE_LOGGED.compareAndSet(false, true)")
            .contains("LOGGER.warn(")
            .contains("escape-hatch engine")
            .contains("owned-connection guarantees do not apply");
    }

    @Test
    void generatedClass_carriesTheLoggerAndEscapeHatchNoticeGuardFields() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example").get(0);
        assertThat(spec.fieldSpecs()).extracting(f -> f.name())
            .contains("LOGGER", "ESCAPE_HATCH_NOTICE_LOGGED");
        var guard = spec.fieldSpecs().stream()
            .filter(f -> f.name().equals("ESCAPE_HATCH_NOTICE_LOGGED"))
            .findFirst().orElseThrow();
        assertThat(guard.type().toString()).isEqualTo("java.util.concurrent.atomic.AtomicBoolean");
    }

    @Test
    void newGraphQL_isPresentExactlyOnceInFederationBuild() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", true, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0);
        var newGraphQLCount = spec.methodSpecs().stream()
            .filter(m -> m.name().equals("newGraphQL"))
            .count();
        assertThat(newGraphQLCount).isEqualTo(1);
    }

    // ===== federation overload =====
    // The no-argument buildSchema() is separate (see buildSchema_hasANoArgumentForm...); these count the
    // overloads that take a customizer.


    @Test
    void nonFederation_exposesSingleCustomizingBuildSchemaMethod() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", false, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0);
        var buildSchemaCount = spec.methodSpecs().stream()
            .filter(m -> m.name().equals("buildSchema") && !m.parameters().isEmpty())
            .count();
        assertThat(buildSchemaCount).isEqualTo(1);
    }

    @Test
    void federation_exposesTwoCustomizingBuildSchemaMethods() {
        var spec = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", true, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0);
        var buildSchemaCount = spec.methodSpecs().stream()
            .filter(m -> m.name().equals("buildSchema") && !m.parameters().isEmpty())
            .count();
        assertThat(buildSchemaCount).isEqualTo(2);
    }

    @Test
    void federation_secondBuildSchemaMethod_hasFederationCustomizerParameter() {
        var methods = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", true, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("buildSchema") && !m.parameters().isEmpty())
            .toList();
        var twoArg = methods.get(1);
        assertThat(twoArg.parameters()).hasSize(2);
        assertThat(twoArg.parameters().get(1).type().toString())
            .isEqualTo("java.util.function.Consumer<com.apollographql.federation.graphqljava.SchemaTransformer>");
    }

    @Test
    void federation_secondBuildSchemaMethod_delegatesToGraphitronSchemaBuildTwoArg() {
        var methods = GraphitronFacadeGenerator.generate(emptySchema(), "com.example", true, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0).methodSpecs().stream()
            .filter(m -> m.name().equals("buildSchema") && !m.parameters().isEmpty())
            .toList();
        var body = methods.get(1).code().toString();
        assertThat(body).contains(
            "return com.example.schema.GraphitronSchema.build(schemaCustomizer, federationCustomizer)");
    }

    private static com.palantir.javapoet.MethodSpec findFirstMethod(String name, boolean federation) {
        return GraphitronFacadeGenerator.generate(emptySchema(), "com.example", federation, false, no.sikt.graphitron.emit.SessionIdentityRows.empty(), false, true).get(0).methodSpecs().stream()
            .filter(m -> m.name().equals(name))
            .findFirst()
            .orElseThrow();
    }
}

package no.sikt.graphitron.rewrite.generators.schema;

import no.sikt.graphitron.rewrite.SchemaShapeRenderTestSupport;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;

@UnitTier
class AppliedDirectiveEmitterTest {

    // A federation @key entity is backed by a @table (the dispatcher SELECTs from it); the
    // federation @key check no longer incidentally registers a @table-less @key type as an
    // UnclassifiedType, which is what previously made ObjectTypeGenerator (it iterates the type
    // registry) emit a UserType for this fixture. The @table here makes User a real, emittable
    // TableType — the canonical valid federation entity — so the survivor-directive emission this
    // test asserts is exercised on a schema that also passes classification.
    private static final String FEDERATION_SDL = """
        directive @key(fields: String!) on OBJECT
        directive @external on FIELD_DEFINITION
        directive @shareable on OBJECT | FIELD_DEFINITION
        type Query { user: User }
        type User @table(name: "film") @key(fields: "id") @shareable {
          id: ID!
          name: String @external
        }
        """;

    private static final String CUSTOM_DIR_SDL = """
        directive @auth(roles: [String!]) on FIELD_DEFINITION
        type Query {
          secret: String @auth(roles: ["admin", "ops"])
        }
        """;

    @Test
    void objectType_emitsWithAppliedDirective_forSurvivorDirectives() {
        var userBody = findTypeBody(FEDERATION_SDL, "UserType");
        assertThat(userBody)
            .contains("graphql.schema.GraphQLAppliedDirective.newDirective()")
            .contains(".name(\"key\")")
            .contains(".name(\"shareable\")")
            .contains(".withAppliedDirective(")
            .contains("graphql.parser.Parser.parseValue(\"\\\"id\\\"\")");
    }

    @Test
    void fieldDefinition_emitsWithAppliedDirective_forFieldLevelSurvivors() {
        var userBody = findTypeBody(FEDERATION_SDL, "UserType");
        assertThat(userBody).contains(".name(\"external\")");
    }

    @Test
    void listArgumentValues_emitAsArrayValueLiteral() {
        var queryBody = findTypeBody(CUSTOM_DIR_SDL, "QueryType");
        assertThat(queryBody)
            .contains(".name(\"auth\")")
            .contains(".name(\"roles\")")
            .contains("graphql.parser.Parser.parseValue(")
            .contains("\\\"admin\\\"")
            .contains("\\\"ops\\\"");
    }

    /**
     * Regression guard: the previous hand-rolled emitter rendered {@code FloatValue} as a
     * {@code StringValue} (toPlainString()), changing the AST shape and breaking any consumer
     * (e.g. federation-jvm) that casts the literal to {@link graphql.language.FloatValue}.
     * Delegating to {@code ValuesResolver.valueToLiteral} preserves the FloatValue shape.
     */
    @Test
    void floatArgumentValues_preserveFloatValueShape() {
        String sdl = """
            directive @threshold(min: Float!) on FIELD_DEFINITION
            type Query {
              risky: String @threshold(min: 3.14)
            }
            """;
        var queryBody = findTypeBody(sdl, "QueryType");
        assertThat(queryBody)
            .contains(".name(\"threshold\")")
            .contains(".name(\"min\")")
            .contains("graphql.parser.Parser.parseValue(\"3.14\")");
    }

    /**
     * Regression guard: graphql-java coerces Boolean-valued arguments to Java {@code Boolean}
     * (internal state). Delegating to {@code ValuesResolver.valueToLiteral} renders them as
     * {@link graphql.language.BooleanValue}, which is the shape federation-jvm casts to for
     * arguments like {@code @key(resolvable: false)}.
     */
    @Test
    void booleanArgumentValues_emitAsBooleanValueLiteral() {
        String sdl = """
            directive @flag(on: Boolean!) on FIELD_DEFINITION
            type Query {
              x: String @flag(on: true)
            }
            """;
        var queryBody = findTypeBody(sdl, "QueryType");
        assertThat(queryBody)
            .contains(".name(\"flag\")")
            .contains(".name(\"on\")")
            .contains("graphql.parser.Parser.parseValue(\"true\")");
    }

    /**
     * Regression guard: when a directive application omits a nullable, no-default
     * argument that the directive declares, graphql-java leaves that argument slot in
     * {@code InputValueWithState.NOT_SET}. The emitter previously fed that state into
     * {@code ValuesResolver.valueToLiteral} and tripped {@code assertShouldNeverHappen}.
     * Now the slot is skipped; consumer-side schema build leaves the omitted arg absent on
     * the rebuilt application, matching the original SDL.
     */
    @Test
    void omittedArguments_areSkipped_notRenderedAsNotSetLiteral() {
        String sdl = """
            directive @audit(reason: String, ticket: String) on OBJECT
            type Query { user: User }
            type User @table(name: "film") @audit(reason: "pii") {
              id: ID!
            }
            """;
        var userBody = findTypeBody(sdl, "UserType");
        assertThat(userBody)
            .contains(".name(\"audit\")")
            .contains(".name(\"reason\")")
            .doesNotContain(".name(\"ticket\")");
    }

    @Test
    void generatorOnlyDirectives_areSkipped() {
        String sdl = """
            type Query { film: Film }
            type Film @table(name: "film_list") { x: String }
            """;
        var filmBody = findTypeBody(sdl, "FilmType");
        assertThat(filmBody).doesNotContain(".name(\"table\")");
        assertThat(filmBody).doesNotContain("film_list");
    }

    @Test
    void typesWithoutSurvivors_emitNoWithAppliedDirective() {
        String sdl = "type Query { film: Film } type Film @table(name: \"film\") { id: ID! }";
        var filmBody = findTypeBody(sdl, "FilmType");
        assertThat(filmBody).doesNotContain(".withAppliedDirective(");
    }

    /**
 * Schema-applied directives (e.g. {@code extend schema @link(...)})
     * round-trip through the schema-class emission so the runtime build can
     * attach them via {@code .withSchemaAppliedDirectives(...)}. Each
     * application reaches the schema body through a {@code private static}
     * factory method on {@code GraphitronSchema} that constructs the
     * {@code GraphQLAppliedDirective} value.
     */
    @Test
    void applicationsForSchema_emitsBlocksForSchemaLevelSurvivorDirectives() {
        String sdl = """
            directive @link(url: String!, import: [String!]) repeatable on SCHEMA
            extend schema @link(url: "https://specs.apollo.dev/federation/v2.10", import: ["@key"])
            type Query { x: String }
            """;
        var bundle = TestSchemaHelper.buildBundle(sdl);
        String rendered = SchemaShapeRenderTestSupport
            .schemaClass(bundle.model(), bundle.assembled()).get(0).toString();
        assertThat(rendered)
            .contains(".withSchemaAppliedDirectives(")
            .contains(".name(\"link\")")
            .contains(".name(\"url\")")
            .contains("https://specs.apollo.dev/federation/v2.10")
            .contains(".name(\"import\")")
            .contains("@key");
    }

    @Test
    void applicationsForSchema_skipsGeneratorOnlyDirectives() {
        String sdl = "type Query { x: String }";
        var bundle = TestSchemaHelper.buildBundle(sdl);
        String rendered = SchemaShapeRenderTestSupport
            .schemaClass(bundle.model(), bundle.assembled()).get(0).toString();
        assertThat(rendered).doesNotContain(".withSchemaAppliedDirectives(");
    }

    private static String findTypeBody(String sdl, String typeName) {
        var bundle = TestSchemaHelper.buildBundle(sdl);
        var specs = SchemaShapeRenderTestSupport.objectTypes(bundle.model(), bundle.assembled());
        TypeSpec spec = specs.stream()
            .filter(s -> s.name().equals(typeName))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no " + typeName + " in " + specs));
        // Render the full class — the emitter factors each non-trivial sub-value
        // (per field, per applied directive) into its own private static method, so the
        // assertion substrings live across the helper bodies as well as the type() method.
        return spec.toString();
    }

    @SuppressWarnings("unused")
    private static List<TypeSpec> all(String sdl) {
        var bundle = TestSchemaHelper.buildBundle(sdl);
        return SchemaShapeRenderTestSupport.objectTypes(bundle.model(), bundle.assembled());
    }
}

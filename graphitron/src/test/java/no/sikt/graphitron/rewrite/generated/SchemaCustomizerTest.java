package no.sikt.graphitron.rewrite.generated;

import graphql.Scalars;
import graphql.schema.FieldCoordinates;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLObjectType;
import graphql.schema.PropertyDataFetcher;
import no.sikt.graphitron.generated.facts.as_connection.schema.GraphitronSchema;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the generated {@code GraphitronSchema.build(customizer)} hands its caller's customizer, over
 * the fact scenario {@code as-connection.graphqls}: a builder already carrying the generated code
 * registry, which the customizer may add to or replace, and nothing built yet. The rest of what
 * {@code build} registers is held to the emitted schema file by the example's
 * {@code AdapterSchemaSdlTest}, and its wiring by every query the example's execution tests run.
 */
@UnitTier
class SchemaCustomizerTest {

    private static final FieldCoordinates QUERY_FILMS = FieldCoordinates.coordinates("Query", "films");

    @Test
    void theBuiltSchemaCarriesTheGeneratedCodeRegistry() {
        var schema = GraphitronSchema.build(builder -> {});
        assertThat(schema.getCodeRegistry().getDataFetcher(QUERY_FILMS, schema.getQueryType().getFieldDefinition("films")))
            .as("a root field is served by its generated fetcher, not graphql-java's property default")
            .isNotInstanceOf(PropertyDataFetcher.class);
    }

    @Test
    void theCustomizerRunsBeforeTheBuild() {
        var marker = GraphQLObjectType.newObject().name("CustomizerMarker")
            .field(field -> field.name("marked").type(Scalars.GraphQLString)).build();
        var schema = GraphitronSchema.build(builder -> builder.additionalType(marker));
        assertThat(schema.getType("CustomizerMarker")).as("a type the customizer adds").isSameAs(marker);
    }

    @Test
    void theCustomizerRunsAfterTheCodeRegistryIsAttached() {
        DataFetcher<Object> marker = environment -> null;
        var replacement = GraphitronSchema.build(builder -> {}).getCodeRegistry()
            .transform(registry -> registry.dataFetcher(QUERY_FILMS, marker));
        var schema = GraphitronSchema.build(builder -> builder.codeRegistry(replacement));
        assertThat(schema.getCodeRegistry().getDataFetcher(QUERY_FILMS, schema.getQueryType().getFieldDefinition("films")))
            .as("the customizer's registry stands, so the generated one was attached before it ran")
            .isSameAs(marker);
    }
}

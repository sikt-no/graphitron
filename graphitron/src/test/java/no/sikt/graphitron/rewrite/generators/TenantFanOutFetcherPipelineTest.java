package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronFacadeGenerator;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline coverage for the factory's tenant parameters in a build with fanned fields (classified
 * {@link no.sikt.graphitron.rewrite.model.TenantBinding.FanOut}), as {@code TypeSpec}-structure
 * assertions; the store emits the fanned fields themselves, and their behaviour (null placement,
 * error path, union order) is pinned at the execution tier per the behaviour-above-pipeline
 * discipline. Fixtures ride the real catalog with {@code film_id} as
 * the tenant column, mirroring {@link TenantRoutedFetcherPipelineTest}.
 */
@PipelineTier
class TenantFanOutFetcherPipelineTest {

    private static GraphitronSchema multiTenant(String sdl) {
        return TestSchemaHelper.buildSchema(
            sdl, TestConfiguration.testContext().withTenantColumn("film_id"));
    }

    /** The facade's factory methods by name, each overload rendered as its parameter list ({@code type name}). */
    private static java.util.Map<String, java.util.List<java.util.List<String>>> factoryParameters(GraphitronSchema schema) {
        TypeSpec facade = GraphitronFacadeGenerator.generate(schema, DEFAULT_OUTPUT_PACKAGE).stream()
            .filter(t -> GraphitronFacadeGenerator.CLASS_NAME.equals(t.name()))
            .findFirst()
            .orElseThrow();
        return facade.methodSpecs().stream()
            .filter(m -> m.name().equals("newExecutionInput") || m.name().equals("newOwnedExecutionInput"))
            .collect(java.util.stream.Collectors.groupingBy(MethodSpec::name,
                java.util.stream.Collectors.mapping(
                    m -> m.parameters().stream().map(p -> p.type() + " " + p.name()).toList(),
                    java.util.stream.Collectors.toList())));
    }

    @Test
    void factoriesAreTheSameInEveryMultiTenantBuild() {
        var fanned = multiTenant("""
            type Film @table(name: "film") { title: String }
            type Query { films: [Film] @tenantFanOut }
            """);
        // A routed-only schema has no fanned field: which tenants a request may reach is the
        // connection source's to say in either, so neither factory takes a tenant parameter.
        var routedOnly = multiTenant("""
            type Film @table(name: "film") { title: String }
            type Query {
                films(filmId: Int! @field(name: "film_id")): [Film!]!
            }
            """);

        for (var schema : java.util.List.of(fanned, routedOnly)) {
            // The factories are the same as a single-tenant build's: the owned form takes the
            // request's connection source, the escape hatch its DSLContext.
            var factories = factoryParameters(schema);
            assertThat(factories.get("newExecutionInput"))
                .containsExactly(java.util.List.of("org.jooq.DSLContext defaultDsl"));
            assertThat(factories.get("newOwnedExecutionInput")).containsExactly(
                java.util.List.of(DEFAULT_OUTPUT_PACKAGE + ".schema.ConnectionSource source"));
        }
    }

    @Test
    void factoriesTakeNoTenantsInASingleTenantBuild() {
        var singleTenant = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type Query { allFilms: [Film!]! }
            """);
        var factories = factoryParameters(singleTenant);
        assertThat(factories.get("newExecutionInput"))
            .containsExactly(java.util.List.of("org.jooq.DSLContext defaultDsl"));
        assertThat(factories.get("newOwnedExecutionInput"))
            .containsExactly(java.util.List.of(DEFAULT_OUTPUT_PACKAGE + ".schema.ConnectionSource source"));
    }
}

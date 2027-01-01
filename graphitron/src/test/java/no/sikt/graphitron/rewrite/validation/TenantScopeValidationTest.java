package no.sikt.graphitron.rewrite.validation;

import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.rewrite.GraphitronSchemaValidator;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.model.diagnostics.Rejection;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L4 validator-tier test for {@code validateTenantBindings}: the validator drains the
 * tenant-binding fold's findings, and a build configuring no tenant column or an agreed one
 * validates clean. The tenant column's own defects are the store's.
 */
@PipelineTier
class TenantScopeValidationTest {

    private static final String TRIVIAL_SDL = """
        type Language @table(name: "language") { name: String }
        type Query { languages: [Language!]! }
        """;

    @Test
    void validator_drainsNoTenantBindingIntoValidationErrors() {
        var ctx = TestConfiguration.testContext().withTenantColumn("film_id");
        var schema = TestSchemaHelper.buildSchema("""
            type Film @table(name: "film") { title: String }
            type Query { allFilms: [Film!]! }
            """, ctx);

        var errors = new GraphitronSchemaValidator().validate(schema);

        var unrouted = errors.stream()
            .filter(e -> e.rejection() instanceof Rejection.AuthorError.NoTenantBinding)
            .toList();
        assertThat(unrouted).hasSize(1);
        assertThat(unrouted.get(0).coordinate()).isEqualTo("Query.allFilms");
        var rejection = (Rejection.AuthorError.NoTenantBinding) unrouted.get(0).rejection();
        assertThat(rejection.tableName()).isEqualTo("film");
        assertThat(rejection.message()).contains("no tenant binding in scope");
    }

    @Test
    void agreedTenantColumnValidatesClean() {
        var ctx = TestConfiguration.testContext().withTenantColumn("tenant_id");
        var schema = TestSchemaHelper.buildSchema(TRIVIAL_SDL, ctx);

        assertThat(new GraphitronSchemaValidator().validate(schema)).isEmpty();
    }

    @Test
    void noTenantColumnValidatesCleanWithNoAxis() {
        var schema = TestSchemaHelper.buildSchema(TRIVIAL_SDL);

        assertThat(schema.tenantScopes())
            .isSameAs(no.sikt.graphitron.rewrite.model.TenantScopes.None.INSTANCE);
        assertThat(new GraphitronSchemaValidator().validate(schema)).isEmpty();
    }
}

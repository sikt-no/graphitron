package no.sikt.graphitron.rewrite.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit coverage for {@link AbstractRewriteMojo#effectiveTenantColumn}: an omitted or blank
 * {@code <tenantColumn>} is single-tenant, a plain name is carried trimmed, and a value that does not
 * compile as a regular expression fails the goal naming the parameter.
 */
class TenantColumnParameterTest {

    @Test
    void omitted_isSingleTenant() throws Exception {
        assertThat(mojoWith(null).effectiveTenantColumn()).isNull();
        assertThat(mojoWith("  ").effectiveTenantColumn()).isNull();
    }

    @Test
    void plainName_isCarriedTrimmed() throws Exception {
        assertThat(mojoWith(" film_id ").effectiveTenantColumn()).isEqualTo("film_id");
    }

    @Test
    void notARegularExpression_rejected() {
        assertThatThrownBy(mojoWith("film_(id")::effectiveTenantColumn)
            .isInstanceOf(MojoExecutionException.class)
            .hasMessageStartingWith("<tenantColumn> 'film_(id' is not a regular expression");
    }

    private static AbstractRewriteMojo mojoWith(String configured) {
        var mojo = new GenerateMojo();
        mojo.tenantColumn = configured;
        return mojo;
    }
}

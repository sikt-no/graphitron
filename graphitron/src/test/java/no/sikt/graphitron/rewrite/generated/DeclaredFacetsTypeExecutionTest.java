package no.sikt.graphitron.rewrite.generated;

import graphql.GraphQL;
import no.sikt.graphitron.generated.facts.facets_type_declared.Graphitron;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A facets type the author declares, its fields in another order than the filter's
 * ({@code facets-type-declared.graphqls}), executed against the shared database: each facet answers
 * its own column's buckets under its own name, and a field of the author's that is no facet is null.
 * Film 1 is 86 minutes and rents for 3 days, a value no film's length is.
 */
@ExecutionTier
class DeclaredFacetsTypeExecutionTest {

    @Test
    @SuppressWarnings("unchecked")
    void eachFacetAnswersItsOwnColumnUnderItsOwnName() {
        var graphQL = GraphQL.newGraphQL(Graphitron.buildSchema(builder -> { })).build();

        var result = graphQL.execute(Graphitron.newExecutionInput(TestDatabase.dsl())
            .query("{ films(filter: {rentals: [3], runtime: [86]}) { facets {"
                + " runtime { value count } rentals { value count } note } } }").build());

        assertThat(result.getErrors()).isEmpty();
        var films = (Map<String, Object>) ((Map<String, Object>) result.getData()).get("films");
        var facets = (Map<String, Object>) films.get("facets");
        assertThat((Iterable<Map<String, Object>>) facets.get("runtime")).extracting(b -> b.get("value"))
            .contains(86).doesNotContain(3);
        assertThat((Iterable<Map<String, Object>>) facets.get("rentals")).extracting(b -> b.get("value"))
            .contains(3).doesNotContain(86);
        assertThat(facets.get("note")).isNull();
    }
}

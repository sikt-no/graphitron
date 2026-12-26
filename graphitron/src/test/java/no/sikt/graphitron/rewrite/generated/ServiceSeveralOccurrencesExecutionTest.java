package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.generated.facts.service_several_occurrences.Graphitron;
import no.sikt.graphitron.generated.facts.service_several_occurrences.fetchers.FilmStatsFetchers;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A child {@code @service} on a type with no table of its own reached from two places, through the
 * generated facade of the fact scenario {@code service-several-occurrences.graphqls} against the
 * shared database: {@code FilmStats.servedBy} is read at {@code Film.stats.servedBy} and at
 * {@code FilmAlias.stats.servedBy}, a frame and a call each, and the field's one fetcher chooses the
 * occurrence a fetch serves by its execution path. The service answers each film the database it ran
 * on, so every parent under either occurrence answers that database's name.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class ServiceSeveralOccurrencesExecutionTest {

    private static final GraphQL GRAPHQL = Graphitron.newGraphQL().build();

    @Test
    void eachOccurrenceCallsTheServiceWithItsOwnParentsKeys() {
        String database = (String) TestDatabase.dsl().fetchValue("select current_database()");
        var data = execute("{ films { stats { servedBy } } aliases { stats { servedBy } } }");
        for (var root : List.of("films", "aliases")) {
            var parents = (List<Map<String, Object>>) data.get(root);
            assertThat(parents).as(root).isNotEmpty();
            assertThat(parents).as(root).allSatisfy(parent ->
                assertThat(((Map<String, Object>) parent.get("stats")).get("servedBy")).isEqualTo(database));
        }
    }

    @Test
    void theFieldsFetcherDispatchesToAFramePerOccurrence() throws Exception {
        assertThat(FilmStatsFetchers.class.getMethod("servedBy", DataFetchingEnvironment.class).getReturnType())
            .isEqualTo(Object.class);
        FilmStatsFetchers.class.getMethod("servedBy$Film$stats", DataFetchingEnvironment.class);
        FilmStatsFetchers.class.getMethod("servedBy$FilmAlias$stats", DataFetchingEnvironment.class);
    }

    private static Map<String, Object> execute(String query) {
        ExecutionResult result = GRAPHQL.execute(Graphitron.newExecutionInput(TestDatabase.dsl()).query(query).build());
        assertThat(result.getErrors()).as(query).isEmpty();
        return result.getData();
    }
}

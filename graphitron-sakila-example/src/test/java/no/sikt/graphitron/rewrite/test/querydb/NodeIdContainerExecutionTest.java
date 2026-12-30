package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A list of film ids, each decoded into its film record, reaching a parameter that gathers the records
 * in a {@code List}, a {@code Collection}, a {@code Set} or an array: at a {@code @service}, which answers the records it was
 * handed in the order it holds them, and at a {@code @condition}, which narrows the films to them; and
 * a {@code Set} or an array member of the input a {@code @service} takes. A malformed id in the list is
 * the client's error.
 */
@ExecutionTier
class NodeIdContainerExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"filmsHandedAsList", "filmsHandedAsCollection", "filmsHandedAsSet", "filmsHandedAsArray"})
    void aServiceTakesEachIdAsItsRecordInTheListsOrder(String field) {
        assertThat(filmIds(execute("{ %s(films: [\"%s\", \"%s\"]) { filmId } }"
            .formatted(field, film(3), film(1))), field)).containsExactly(3, 1);
        assertThat(errorsOf("{ %s(films: [\"%s\", \"not-a-node-id\"]) { filmId } }".formatted(field, film(1))))
            .as("a malformed id inside the list is the client's error").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"filmsAmongList", "filmsAmongSet", "filmsAmongArray"})
    void aConditionNarrowsToTheRecordsTheIdsDecodeInto(String field) {
        assertThat(filmIds(execute("{ %s(films: [\"%s\", \"%s\"]) { filmId } }"
            .formatted(field, film(4), film(2))), field)).containsExactly(2, 4);
        assertThat(errorsOf("{ %s(films: [\"%s\", \"not-a-node-id\"]) { filmId } }".formatted(field, film(1))))
            .as("a malformed id inside the list is the client's error").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"filmIdsOfSet", "filmIdsOfArray"})
    void aMemberTakesEachIdAsItsRecordInTheListsOrder(String field) {
        assertThat(execute("{ %s(in: {films: [\"%s\", \"%s\"]}) }".formatted(field, film(5), film(2))))
            .containsEntry(field, "5,2");
    }

    private static String film(int filmId) {
        return NodeIdEncoder.encode("Film", filmId);
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> filmIds(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream()
            .map(row -> (Integer) row.get("filmId"))
            .toList();
    }

    private Map<String, Object> execute(String query) {
        ExecutionResult result = run(query);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private List<graphql.GraphQLError> errorsOf(String query) {
        return run(query).getErrors();
    }

    private ExecutionResult run(String query) {
        ExecutionInput input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }
}

package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Orders a root by a sort key whose path names a table and no key. A list of customers reaches
 * address by the one key joining the two, so the seeded customers sort by their address's district:
 * Alberta (customers 1, 3 and 4, at addresses 1 and 3) before Lazio (customers 2 and 5, at address 2),
 * each district's customers by their customer_id, which the order is completed with.
 *
 * <p>A routine read's result carries no foreign key; films_for_actor's exposes film_id, so a path
 * naming film reaches it by film's primary key. Actor 1 plays in films 1, 2 and 3, rented at 0.99, 4.99
 * and 2.99: the default order, by rental rate descending, reads 2, 3, 1, and the RENTAL_RATE choice
 * reads 1, 3, 2 ascending and 2, 3, 1 descending. Neither is the function's own film_id order.
 *
 * <p>Other classes insert customers into the database this one shares, and may cast actor 1 in films
 * of their own or in other seeded films, so a list is judged on the seeded rows: the relative order of
 * the seeded rows is the query's doing, while which other rows sit between them is not.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class SortKeyPathHopExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    private static final List<Integer> SEEDED_CUSTOMER_IDS = List.of(1, 2, 3, 4, 5);

    /** The films {@code init.sql} casts actor 1 in. */
    private static final List<Integer> SEEDED_CAST_OF_ACTOR_1 = List.of(1, 2, 3);

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    @Test
    void inferredKey_ordersByTheRelatedTablesColumn() {
        var customers = (List<Map<String, Object>>) execute("{ customersByDistrict { customerId } }")
            .get("customersByDistrict");
        assertThat(idsOf(customers, "customerId").stream().filter(SEEDED_CUSTOMER_IDS::contains).toList())
            .containsExactly(1, 3, 4, 2, 5);
    }

    @Test
    void matchedKey_defaultOrderReadsTheFilmTheResultNames() {
        assertThat(filmIdsOf("filmsForActorByRentalRate(actorId: 1, minLength: 0)")).containsExactly(2, 3, 1);
    }

    @Test
    void matchedKey_choiceReadsTheFilmTheResultNamesInBothDirections() {
        assertThat(filmIdsOf("filmsForActorByRentalRate(actorId: 1, minLength: 0,"
            + " order: {field: RENTAL_RATE, direction: ASC})")).containsExactly(1, 3, 2);
        assertThat(filmIdsOf("filmsForActorByRentalRate(actorId: 1, minLength: 0,"
            + " order: {field: RENTAL_RATE, direction: DESC})")).containsExactly(2, 3, 1);
    }

    private static List<Integer> filmIdsOf(String field) {
        var data = execute("{ " + field + " { filmId } }");
        var ids = idsOf((List<Map<String, Object>>) data.get("filmsForActorByRentalRate"), "filmId");
        assertThat(ids).as("each film once").doesNotHaveDuplicates();
        return ids.stream().filter(SEEDED_CAST_OF_ACTOR_1::contains).toList();
    }

    private static List<Integer> idsOf(List<Map<String, Object>> nodes, String idKey) {
        return nodes.stream().map(node -> ((Number) node.get(idKey)).intValue()).toList();
    }

    private static Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).as(query).isEmpty();
        return result.getData();
    }
}

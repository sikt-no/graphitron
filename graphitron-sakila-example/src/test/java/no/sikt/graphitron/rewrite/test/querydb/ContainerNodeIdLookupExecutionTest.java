package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import graphql.GraphQLError;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A root lookup on {@code customer} keyed by ids named for {@code AddressOccupant = Customer | Staff}:
 * one position per key in key order, a Customer id answering its row, a Staff id a valid member keying
 * no customer and answering null at its position, and an id of no member a client error naming both.
 * Seed: customer 1 is Mary, 3 Linda.
 */
@ExecutionTier
class ContainerNodeIdLookupExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private static String query(String... ids) {
        return "{ customersByOccupantIds(ids: [%s]) { firstName } }".formatted(String.join(", ",
            Arrays.stream(ids).map(id -> "\"" + id + "\"").toList()));
    }

    @SuppressWarnings("unchecked")
    private List<String> names(String... ids) {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query(ids)).build());
        assertThat(result.getErrors()).isEmpty();
        return ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("customersByOccupantIds"))
            .stream().map(r -> r == null ? null : (String) r.get("firstName")).toList();
    }

    @Test
    void eachKeyAnswersItsPositionInKeyOrder() {
        assertThat(names(NodeIdEncoder.encode("Customer", 3), NodeIdEncoder.encode("Staff", 1),
            NodeIdEncoder.encode("Customer", 1))).containsExactly("Linda", null, "Mary");
    }

    @Test
    void aStaffIdAloneAnswersNull() {
        assertThat(names(NodeIdEncoder.encode("Staff", 2))).containsExactly((String) null);
    }

    @Test
    void anIdOfNoMemberIsAClientError() {
        List<GraphQLError> errors = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query(query(NodeIdEncoder.encode("Customer", 1), NodeIdEncoder.encode("Film", 1))).build()).getErrors();
        assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\"").contains("expected an id of one of: Customer, Staff"));
    }
}

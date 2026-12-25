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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A filter by an id named for {@code AddressOccupant = Customer | Staff} on fields reading
 * {@code customer}: a Customer id finds its row, a Staff id is a valid member matching no customer
 * and answers empty, an id of no member (a Film's, or a malformed one) is a client error naming both
 * members, and a list mixing members keeps the customers. As an argument, a list, an input field and
 * on a child list. Seed: customer 1 is Mary and 3 Linda; Mary is in store 1, Linda in store 2.
 */
@ExecutionTier
class ContainerNodeIdFilterExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private static String customerId(int id) {
        return NodeIdEncoder.encode("Customer", id);
    }

    private static String staffId(int id) {
        return NodeIdEncoder.encode("Staff", id);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query) {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private List<GraphQLError> errorsOf(String query) {
        return graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build()).getErrors();
    }

    @SuppressWarnings("unchecked")
    private static List<String> names(Map<String, Object> data, String field) {
        return ((List<Map<String, Object>>) data.get(field)).stream().map(r -> (String) r.get("firstName")).toList();
    }

    @Test
    void aCustomerIdFindsItsRow() {
        var data = execute("{ customersByOccupant(occupant: \"%s\") { firstName } }".formatted(customerId(1)));
        assertThat(names(data, "customersByOccupant")).containsExactly("Mary");
    }

    @Test
    void aStaffIdIsAValidMemberThatMatchesNoCustomer() {
        var data = execute("{ customersByOccupant(occupant: \"%s\") { firstName } }".formatted(staffId(1)));
        assertThat(names(data, "customersByOccupant")).isEmpty();
    }

    @Test
    void anAbsentIdFiltersNothing() {
        var data = execute("{ customersByOccupant { firstName } }");
        assertThat(names(data, "customersByOccupant")).hasSize(5);
    }

    @Test
    void anIdOfNoMemberIsAClientErrorNamingBoth() {
        var errors = errorsOf("{ customersByOccupant(occupant: \"%s\") { firstName } }"
            .formatted(NodeIdEncoder.encode("Film", 1)));
        assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\"").contains("expected an id of one of: Customer, Staff"));
        var malformed = errorsOf("{ customersByOccupant(occupant: \"not-an-id\") { firstName } }");
        assertThat(malformed).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("not a valid id, expected an id of one of: Customer, Staff"));
    }

    @Test
    void aListMixingMembersKeepsTheCustomers() {
        var data = execute("{ customersByOccupants(occupants: [\"%s\", \"%s\", \"%s\"]) { firstName } }"
            .formatted(customerId(1), staffId(2), customerId(3)));
        assertThat(names(data, "customersByOccupants")).containsExactly("Mary", "Linda");
        var staffOnly = execute("{ customersByOccupants(occupants: [\"%s\"]) { firstName } }".formatted(staffId(2)));
        assertThat(names(staffOnly, "customersByOccupants")).isEmpty();
    }

    @Test
    void oneIdOfNoMemberInAListFailsTheField() {
        var errors = errorsOf("{ customersByOccupants(occupants: [\"%s\", \"%s\"]) { firstName } }"
            .formatted(customerId(1), NodeIdEncoder.encode("Film", 1)));
        assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\""));
    }

    @Test
    void anInputFieldFiltersAlike() {
        var data = execute("{ customersByOccupantFilter(filter: {occupant: \"%s\"}) { firstName } }"
            .formatted(customerId(3)));
        assertThat(names(data, "customersByOccupantFilter")).containsExactly("Linda");
        var staff = execute("{ customersByOccupantFilter(filter: {occupant: \"%s\"}) { firstName } }"
            .formatted(staffId(1)));
        assertThat(names(staff, "customersByOccupantFilter")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void overTheUnionEachTableKeepsItsOwnMembersIds() {
        var data = execute("""
            { occupantsByOccupants(occupants: ["%s", "%s"]) {
                __typename
                ... on Customer { firstName }
                ... on Staff { firstName }
            } }
            """.formatted(customerId(1), staffId(2)));
        assertThat((List<Map<String, Object>>) data.get("occupantsByOccupants"))
            .extracting(r -> r.get("__typename") + " " + r.get("firstName"))
            .containsExactlyInAnyOrder("Customer Mary", "Staff Jon");
        assertThat(errorsOf("{ occupantsByOccupants(occupants: [\"%s\"]) { __typename } }"
                .formatted(NodeIdEncoder.encode("Film", 1))))
            .singleElement().satisfies(e -> assertThat(e.getMessage()).contains("Customer, Staff"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChildListFiltersPerParent() {
        var data = execute("{ storeById(store_id: [1, 2]) { storeId customersByOccupant(occupant: \"%s\") { firstName } } }"
            .formatted(customerId(1)));
        var stores = (List<Map<String, Object>>) data.get("storeById");
        assertThat(stores).extracting(s -> s.get("storeId"),
                s -> ((List<Map<String, Object>>) s.get("customersByOccupant")).stream().map(c -> c.get("firstName")).toList())
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(1, List.of("Mary")),
                org.assertj.core.groups.Tuple.tuple(2, List.of()));
    }
}

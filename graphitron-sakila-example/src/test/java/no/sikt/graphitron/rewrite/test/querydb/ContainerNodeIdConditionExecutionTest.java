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
 * An id named for {@code AddressOccupant = Customer | Staff} handed to a field's {@code @condition}
 * whose parameter is {@code UpdatableRecord<?>}: the id arrives as its member's own record, and the
 * fixture branches on the record's class, reading the customers living at the occupant's address. Seed:
 * Mary (1) and Barbara (4) live at address 1, Patricia (2) and Elizabeth (5) at 2, Linda (3) at 3;
 * staff Mike (1) lives at address 3 and Jon (2) at 2.
 */
@ExecutionTier
class ContainerNodeIdConditionExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    @SuppressWarnings("unchecked")
    private List<String> livingWith(String occupant) {
        var query = occupant == null ? "{ customersLivingWith { firstName } }"
            : "{ customersLivingWith(occupant: \"%s\") { firstName } }".formatted(occupant);
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("customersLivingWith"))
            .stream().map(r -> (String) r.get("firstName")).toList();
    }

    @Test
    void aCustomerIdArrivesAsTheCustomersRecord() {
        assertThat(livingWith(NodeIdEncoder.encode("Customer", 1))).containsExactly("Mary", "Barbara");
    }

    @Test
    void aStaffIdArrivesAsTheStaffMembersRecord() {
        assertThat(livingWith(NodeIdEncoder.encode("Staff", 1))).containsExactly("Linda");
        assertThat(livingWith(NodeIdEncoder.encode("Staff", 2))).containsExactly("Patricia", "Elizabeth");
    }

    @Test
    void anAbsentIdArrivesAsNull() {
        assertThat(livingWith(null)).hasSize(5);
    }

    @Test
    void anIdOfNoMemberIsAClientError() {
        List<GraphQLError> errors = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query("{ customersLivingWith(occupant: \"%s\") { firstName } }".formatted(NodeIdEncoder.encode("Film", 1)))
            .build()).getErrors();
        assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
            .contains("decodes to type \"Film\"").contains("expected an id of one of: Customer, Staff"));
    }
}

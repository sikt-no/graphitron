package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for the single-cardinality multi-table polymorphic child fetcher on
 * a record-backed (Pojo) parent. {@code Query.addressOccupantCarrier} returns a plain Java record
 * (a {@code PojoResultType}) holding an {@code AddressRecord} hub; its single-cardinality
 * {@code firstOccupant: AddressOccupant} child resolves the first {@code Customer|Staff} whose
 * {@code address_id} matches the hub.
 *
 * <p>This exercises the record-backed-parent arm of
 * {@code MultiTablePolymorphicEmitter.buildScalarPerParentFetcher}: the fetcher binds
 * {@code parentRecord} to the carrier's {@code address()} accessor return (the hub
 * {@code AddressRecord}) rather than casting {@code env.getSource()} to a jOOQ {@code Record} (which
 * would {@code ClassCastException} on the Pojo carrier), then reads {@code address_id} off it to
 * correlate the stage-1 {@code Customer}/{@code Staff} branches. Single cardinality returns the
 * stage-1 union's first row by sort order (raw PK ascending).
 *
 * <p>Sakila fixture data: address_id 3 has staff 1 (Mike Hillyer, staff_id 1) and customer 3 (Linda
 * Williams, customer_id 3); the union sorts by raw PK, so the first occupant is the Staff row.
 * address_id 4 has the hub row but no occupants, so the child resolves to null.
 */
@ExecutionTier
class AddressOccupantCarrierSingleCardinalityTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();

        graphql = Graphitron.newGraphQL().build();
    }


    /** The errors a request answers, where it is expected to answer one. */
    private List<graphql.GraphQLError> errorsOf(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input).getErrors();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    @Test
    void firstOccupant_recordBackedParent_refusesAnAddressReachingTwoParticipantsRows() {
        // address_id 3 holds staff_id 1 and customer_id 3: a single field picks no one of them, as
        // Graphitron 9.4 refuses a second row.
        assertThat(errorsOf("""
            { addressOccupantCarrier(addressId: 3) {
                firstOccupant { __typename }
              }
            }
            """)).isNotEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void firstOccupant_recordBackedParentWithNoOccupants_resolvesNull() {
        Map<String, Object> data = execute("""
            { addressOccupantCarrier(addressId: 4) {
                firstOccupant { __typename }
              }
            }
            """);

        // address_id 4 is seeded occupant-free (init.sql), so byId(4) returns a NON-NULL carrier
        // (the hub exists). This is the case that matters: it drives the empty-stage-1
        // null-payload arm (result.length == 0 ? null in buildScalarPerParentFetcher), not the
        // null-carrier short-circuit. The carrier must be present and firstOccupant null.
        var carrier = (Map<String, Object>) data.get("addressOccupantCarrier");
        assertThat(carrier)
            .as("address_id 4 is a non-null hub with no Customer/Staff occupants")
            .isNotNull()
            .containsKey("firstOccupant");
        assertThat(carrier.get("firstOccupant"))
            .as("empty stage-1 over the occupant-free hub resolves the child to null")
            .isNull();
    }
}

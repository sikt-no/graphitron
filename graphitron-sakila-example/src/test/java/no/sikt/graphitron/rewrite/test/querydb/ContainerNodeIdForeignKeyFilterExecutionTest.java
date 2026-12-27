package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A filter by an id named for {@code AddressOccupant = Customer | Staff} on fields reading
 * {@code payment}, which neither member is on: each member is compared over its own foreign key, a
 * Customer id on {@code payment.customer_id} and a Staff id on {@code payment.staff_id}. An id of no
 * member is a client error naming both. And a bare id over {@code OccupantOrStore}, whose store
 * participant is no node: an id finds its own participant's row and no store.
 *
 * <p>The seed has no payment, so each case writes a rental and three payments in a transaction it
 * rolls back: customer 1 served by staff 1, customer 1 served by staff 2, customer 3 served by staff 2.
 */
@ExecutionTier
class ContainerNodeIdForeignKeyFilterExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private static final class RollbackSentinel extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private record Payments(int first, int second, int third) {}

    /** Runs {@code body} against three payments written in a transaction that is rolled back. */
    private static void withPayments(java.util.function.BiConsumer<DSLContext, Payments> body) {
        inRolledBackTransaction(tx -> {
            int rental = tx.insertInto(DSL.table("rental"))
                .set(DSL.field("rental_date"), LocalDateTime.of(2026, 1, 1, 12, 0))
                .set(DSL.field("inventory_id"), tx.select(DSL.min(DSL.field("inventory_id", Integer.class)))
                    .from(DSL.table("inventory")).fetchOne().value1())
                .set(DSL.field("customer_id"), 1)
                .set(DSL.field("staff_id"), 1)
                .returningResult(DSL.field("rental_id", Integer.class))
                .fetchOne().value1();
            body.accept(tx, new Payments(payment(tx, rental, 1, 1), payment(tx, rental, 1, 2),
                payment(tx, rental, 3, 2)));
        });
    }

    private static int payment(DSLContext tx, int rental, int customer, int staff) {
        return tx.insertInto(DSL.table("payment"))
            .set(DSL.field("customer_id"), customer)
            .set(DSL.field("staff_id"), staff)
            .set(DSL.field("rental_id"), rental)
            .set(DSL.field("amount"), new BigDecimal("1.00"))
            .set(DSL.field("payment_date"), LocalDateTime.of(2026, 1, 1, 12, 0))
            .returningResult(DSL.field("payment_id", Integer.class))
            .fetchOne().value1();
    }

    private static void inRolledBackTransaction(Consumer<DSLContext> body) {
        try {
            dsl.transaction(cfg -> {
                body.accept(DSL.using(cfg));
                throw new RollbackSentinel();
            });
        } catch (RollbackSentinel rolledBack) {
            // expected: every case ends here
        }
    }

    private static ExecutionResult run(DSLContext ctx, String query) {
        return graphql.execute(Graphitron.newExecutionInput(ctx, "{}", "test-user").query(query).build());
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> paymentIds(DSLContext ctx, String query, String field) {
        var result = run(ctx, query);
        assertThat(result.getErrors()).isEmpty();
        return ((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get(field)).stream()
            .map(p -> (Integer) p.get("paymentId")).toList();
    }

    private static String customerId(int id) {
        return NodeIdEncoder.encode("Customer", id);
    }

    private static String staffId(int id) {
        return NodeIdEncoder.encode("Staff", id);
    }

    @Test
    void aCustomerIdFindsThatCustomersPayments() {
        withPayments((tx, p) -> assertThat(paymentIds(tx,
                "{ paymentsByParty(party: \"%s\") { paymentId } }".formatted(customerId(1)), "paymentsByParty"))
            .containsExactly(p.first(), p.second()));
    }

    @Test
    void aStaffIdFindsThatStaffMembersPayments() {
        withPayments((tx, p) -> assertThat(paymentIds(tx,
                "{ paymentsByParty(party: \"%s\") { paymentId } }".formatted(staffId(2)), "paymentsByParty"))
            .containsExactly(p.second(), p.third()));
    }

    @Test
    void aValidMemberIdMatchingNoRowAnswersEmpty() {
        withPayments((tx, p) -> assertThat(paymentIds(tx,
                "{ paymentsByParty(party: \"%s\") { paymentId } }".formatted(customerId(2)), "paymentsByParty"))
            .isEmpty());
    }

    @Test
    void aMixedListKeepsEachMembersPayments() {
        withPayments((tx, p) -> assertThat(paymentIds(tx,
                "{ paymentsByParties(parties: [\"%s\", \"%s\"]) { paymentId } }".formatted(customerId(3), staffId(1)),
                "paymentsByParties"))
            .containsExactly(p.first(), p.third()));
    }

    @Test
    void anInputFieldFiltersAlike() {
        withPayments((tx, p) -> assertThat(paymentIds(tx,
                "{ paymentsByPartyFilter(filter: {party: \"%s\"}) { paymentId } }".formatted(staffId(1)),
                "paymentsByPartyFilter"))
            .containsExactly(p.first()));
    }

    @Test
    void anIdOfNoMemberIsAClientErrorNamingBoth() {
        withPayments((tx, p) -> {
            var errors = run(tx, "{ paymentsByParty(party: \"%s\") { paymentId } }"
                .formatted(NodeIdEncoder.encode("Film", 1))).getErrors();
            assertThat(errors).singleElement().satisfies(e -> assertThat(e.getMessage())
                .contains("decodes to type \"Film\"").contains("expected an id of one of: Customer, Staff"));
            var inList = run(tx, "{ paymentsByParties(parties: [\"%s\", \"%s\"]) { paymentId } }"
                .formatted(customerId(1), NodeIdEncoder.encode("Film", 1))).getErrors();
            assertThat(inList).singleElement().satisfies(e -> assertThat(e.getMessage())
                .contains("decodes to type \"Film\""));
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBareIdFindsItsParticipantsRowAndNoStore() {
        var result = run(dsl, """
            { occupantsOrStoresByIds(ids: ["%s", "%s"]) {
                __typename
                ... on Customer { firstName }
                ... on Staff { firstName }
            } }
            """.formatted(customerId(1), staffId(2)));
        assertThat(result.getErrors()).isEmpty();
        assertThat((List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("occupantsOrStoresByIds"))
            .extracting(r -> r.get("__typename") + " " + r.get("firstName"))
            .containsExactlyInAnyOrder("Customer Mary", "Staff Jon");
    }
}

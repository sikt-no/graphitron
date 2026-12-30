package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.model.ParticipantCorrelation;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pipeline coverage: a multi-table polymorphic child field correlating through a foreign key
 * held on the <em>parent's</em> table (parent-holds-FK), so the parent-side correlation column is
 * the FK column, not the parent's primary key.
 *
 * <ul>
 *   <li>At single cardinality the field classifies (gap A is fixed by force-projecting the
 *       parent-side column via the {@code ParentRowDemand} capability); the resolved
 *       {@link ParticipantCorrelation.KeyTupleWhere} carries the parent's FK column as its
 *       {@code sourceSide()}.</li>
 *   <li>At list / connection cardinality the store refuses the field as
 *       {@code PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED}, claimed in its fact document; a
 *       list-cardinality child-holds-FK field (parent side = parent key) classifies.</li>
 * </ul>
 *
 * <p>Catalog-identity orientation notes (sakila): {@code customer.address_id -> address} and
 * {@code customer.store_id -> store} are parent-holds-FK (the FK column lives on customer, the
 * parent); {@code rental.customer_id -> customer} and {@code payment.customer_id -> customer} are
 * child-holds-FK (the FK column lives on the participant).
 */
@PipelineTier
class MultiTablePolymorphicParentHoldsFkPipelineTest {

    // ===== Single cardinality: parent-holds-FK classifies, off-key parent side =====

    @Test
    void crossTableParentHoldsFk_singleCardinality_classifiesWithOffKeyParentSide() {
        // customer holds address_id (FK to address) and store_id (FK to store); a single-valued
        // polymorphic field navigates to those participants. The parent side of each correlation is
        // the FK column on customer, not customer's PK (customer_id).
        var schema = TestSchemaHelper.buildSchema("""
            interface CustRef { rowId: Int }
            type AddressP implements CustRef @table(name: "address") { rowId: Int @field(name: "address_id") }
            type StoreP implements CustRef @table(name: "store") { rowId: Int @field(name: "store_id") }
            type Customer @table(name: "customer") {
              ref: CustRef
            }
            type Query { customer: Customer }
            """);
        var field = (ChildField.InterfaceField) schema.field("Customer", "ref");

        var addr = field.participantJoinPaths().get("AddressP");
        assertThat(addr).isInstanceOf(ParticipantCorrelation.KeyTupleWhere.class);
        var addrSlots = ((ParticipantCorrelation.KeyTupleWhere) addr).slots();
        assertThat(addrSlots).hasSize(1);
        // Parent side is customer.address_id (the FK column), participant side is address.address_id.
        assertThat(addrSlots.get(0).sourceSide().sqlName()).isEqualTo("address_id");
        assertThat(addrSlots.get(0).targetSide().sqlName()).isEqualTo("address_id");

        var store = field.participantJoinPaths().get("StoreP");
        assertThat(store).isInstanceOf(ParticipantCorrelation.KeyTupleWhere.class);
        var storeSlots = ((ParticipantCorrelation.KeyTupleWhere) store).slots();
        assertThat(storeSlots.get(0).sourceSide().sqlName()).isEqualTo("store_id");

        // The parent projects its source key, which the load over the participants binds its key from.
        assertThat(field.parentRowColumns().stream().map(c -> c.sqlName()).toList())
            .containsExactly("customer_id");
    }

    // ===== List cardinality: child-holds-FK classifies; the store refuses a parent-holds-FK list =====

    @Test
    void listCardinalityChildHoldsFk_stillClassifies() {
        // Child-holds-FK: rental.customer_id -> customer and payment.customer_id -> customer. A list
        // field collects the children pointing back; the parent side is customer's PK (on-key).
        var schema = TestSchemaHelper.buildSchema("""
            interface CustRef { rowId: Int }
            type RentalP implements CustRef @table(name: "rental") { rowId: Int @field(name: "rental_id") }
            type PaymentP implements CustRef @table(name: "payment") { rowId: Int @field(name: "payment_id") }
            type Customer @table(name: "customer") {
              refs: [CustRef]
            }
            type Query { customer: Customer }
            """);
        var field = (ChildField.BatchedInterfaceField) schema.field("Customer", "refs");
        var rental = field.participantJoinPaths().get("RentalP");
        assertThat(rental).isInstanceOf(ParticipantCorrelation.KeyTupleWhere.class);
        // Parent side is customer.customer_id (the parent key), participant side is rental.customer_id.
        assertThat(((ParticipantCorrelation.KeyTupleWhere) rental).slots().get(0).sourceSide().sqlName())
            .isEqualTo("customer_id");
        // List-cardinality batched key extraction reads the parent bound key.
        assertThat(field.parentRowColumns().stream().map(c -> c.sqlName()).toList())
            .containsExactly("customer_id");
    }
}

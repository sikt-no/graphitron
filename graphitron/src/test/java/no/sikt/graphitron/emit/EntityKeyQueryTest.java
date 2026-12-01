package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.EntityKeyQuery.Alternative;
import no.sikt.graphitron.emit.EntityKeyQuery.Column;
import no.sikt.graphitron.emit.EntityKeyQuery.Entity;
import no.sikt.graphitron.emit.EntityKeyQuery.Identity;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link EntityKeyQuery}'s entities and the order of their key alternatives: over
 * {@code scenarios/entity-key-alternatives}, keys over columns, an authored id key, minted node keys
 * and a compound key beside one this subgraph does not resolve by; over
 * {@code scenarios/node-id-decode-record}, a graph with nodes and no federation, where every
 * resolvable node is an entity by its id; over {@code scenarios/synthesized-node-type-id}, a
 * federation stub with no key of its own, which is no entity here; over
 * {@code scenarios/node-stub-entity-key}, a stub keyed by its own id, an entity here decoded by its
 * own type id; and over the accepting voucher scenarios, the section each
 * field of the key a voucher decodes onto is supplied by.
 */
@PipelineTier
class EntityKeyQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static List<Entity> federated;
    private static List<Entity> unfederated;
    private static List<Entity> withStub;
    private static List<Entity> keyedStub;

    @BeforeAll
    static void read() {
        federated = FACTS.read("scenarios/entity-key-alternatives", graph -> EntityKeyQuery.read(graph.handle()));
        unfederated = FACTS.read("scenarios/node-id-decode-record", graph -> EntityKeyQuery.read(graph.handle()));
        withStub = FACTS.read("scenarios/synthesized-node-type-id", graph -> EntityKeyQuery.read(graph.handle()));
        keyedStub = FACTS.read("scenarios/node-stub-entity-key", graph -> EntityKeyQuery.read(graph.handle()));
    }

    private static Entity entity(List<Entity> entities, String typeName) {
        return entities.stream().filter(e -> e.typeName().equals(typeName)).findFirst().orElseThrow();
    }

    @Test
    void entitiesAreTheKeyedTypesAndTheResolvableNodesInTypeNameOrder() {
        assertThat(federated).extracting(Entity::typeName)
            .isSortedAccordingTo(Comparator.naturalOrder())
            .contains("Rental", "Actor");
        assertThat(unfederated).extracting(Entity::typeName)
            .isSortedAccordingTo(Comparator.naturalOrder())
            .contains("Film");
    }

    @Test
    void aKeyOverColumnsPairsEachFieldWithItsColumnInKeyOrder() {
        var rental = entity(federated, "Rental");
        assertThat(rental.tableName()).isEqualTo("rental");
        assertThat(rental.alternatives()).extracting(Alternative::identity, Alternative::resolvable)
            .containsExactly(tuple(new Identity.Key(0), true), tuple(new Identity.Key(1), false));
        var compound = (Alternative.Direct) rental.alternatives().getFirst();
        assertThat(compound.fields()).extracting(f -> f.fieldName(), f -> f.column().columnName(),
                f -> f.column().javaName())
            .containsExactly(tuple("rentalId", "rental_id", "RENTAL_ID"),
                tuple("inventoryId", "inventory_id", "INVENTORY_ID"));
        assertThat(rental.resolvable()).isTrue();
    }

    @Test
    void theMintedNodeKeyComesAfterTheAuthoredOnes() {
        var film = entity(federated, "Film");
        assertThat(film.alternatives()).extracting(Alternative::identity)
            .containsExactly(new Identity.Key(0), new Identity.NodeId());
        assertThat(film.alternatives().get(1)).isEqualTo(new Alternative.NodeId("Film",
            List.of(new Column("film_id", "FILM_ID", Integer.class.getName(), Integer.class.getName())), true));
    }

    @Test
    void theNodesOwnIdIsItsOneAlternativeAuthoredOrMinted() {
        assertThat(nodeIdOnly(entity(federated, "Actor"))).isEqualTo("Actor");
        assertThat(nodeIdOnly(entity(federated, "Customer"))).isEqualTo("Customer");
    }

    @Test
    void aResolvableNodeNoKeyStatesIsResolvedByItsId() {
        assertThat(nodeIdOnly(entity(unfederated, "Film"))).isEqualTo("F");
        assertThat(((Alternative.NodeId) entity(unfederated, "Film").alternatives().getFirst()).keyColumns())
            .extracting(Column::columnName).containsExactly("film_id");
    }

    @Test
    void aNodeWhoseIdIsAColumnIsKeyedByThatColumnAndNeverDecoded() {
        var payment = entity(federated, "Payment");
        assertThat(payment.alternatives()).singleElement().isInstanceOf(Alternative.Direct.class);
        var key = (Alternative.Direct) payment.alternatives().getFirst();
        assertThat(key.identity()).isEqualTo(new Identity.Key(0));
        assertThat(key.fields()).extracting(f -> f.fieldName(), f -> f.column().columnName())
            .containsExactly(tuple("id", "payment_id"));
    }

    @Test
    void theSynthesisedKeyOverAColumnIdMatchesTheColumn() {
        var address = entity(federated, "Address");
        assertThat(address.alternatives()).singleElement().isInstanceOf(Alternative.Direct.class);
        var key = (Alternative.Direct) address.alternatives().getFirst();
        assertThat(key.identity()).isEqualTo(new Identity.Key(0));
        assertThat(key.fields()).extracting(f -> f.fieldName(), f -> f.column().columnName())
            .containsExactly(tuple("id", "address_id"));
    }

    @Test
    void aStubKeyedByItsOwnIdIsResolvedByItsIdDecodedWithItsOwnTypeId() {
        var stub = entity(keyedStub, "Level");
        assertThat(stub.alternatives()).singleElement().isInstanceOfSatisfying(Alternative.NodeId.class, id -> {
            assertThat(id.typeId()).isEqualTo("LV");
            assertThat(id.resolvable()).isTrue();
            assertThat(id.keyColumns()).extracting(Column::columnName).containsExactly("code");
        });
    }

    @Test
    void aStubWithNoKeyOfItsOwnIsNoEntityHere() {
        assertThat(withStub).extracting(Entity::typeName).contains("Film").doesNotContain("Level");
    }

    @Test
    void aVoucherKeyFieldNotVouchedForIsSuppliedByTheLookupSection() {
        var voucher = voucherOf(FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> EntityKeyQuery.read(graph.handle())), "VgsResultat");
        assertThat(voucher.vouchedFor()).extracting(f -> f.fieldName()).containsExactly("eierId");
        assertThat(voucher.key()).singleElement().isInstanceOfSatisfying(EntityKeyQuery.KeySource.Lookup.class,
            lookup -> assertThat(lookup.fieldName()).isEqualTo("id"));
        assertThat(voucher.lookupFields()).containsExactly("id");
    }

    @Test
    void aKeyWhollyVouchedForIsSuppliedByTheVouchedForSection_leavingTheLookupSectionEmpty() {
        var voucher = voucherOf(FACTS.read("scenarios/voucher-accept-per-entity",
            graph -> EntityKeyQuery.read(graph.handle())), "CaseEventLog");
        assertThat(voucher.vouchedFor()).extracting(f -> f.fieldName()).containsExactly("caseId");
        assertThat(voucher.key()).containsExactly(new EntityKeyQuery.KeySource.VouchedFor(0));
        assertThat(voucher.lookupFields()).isEmpty();
    }

    @Test
    void aMixedKeyTakesEachFieldFromItsOwnSection_inKeyOrder() {
        var voucher = voucherOf(FACTS.read("scenarios/voucher-accept-mixed-key",
            graph -> EntityKeyQuery.read(graph.handle())), "Enrolment");
        assertThat(voucher.vouchedFor()).extracting(f -> f.fieldName()).containsExactly("orgId", "personId");
        assertThat(voucher.key()).hasSize(2);
        assertThat(voucher.key().get(0)).isEqualTo(new EntityKeyQuery.KeySource.VouchedFor(0));
        assertThat(voucher.key().get(1)).isInstanceOfSatisfying(EntityKeyQuery.KeySource.Lookup.class,
            lookup -> assertThat(lookup.column().columnName()).isEqualTo("case_id"));
        assertThat(voucher.lookupFields()).containsExactly("caseId");
    }

    private static Alternative.Voucher voucherOf(List<Entity> entities, String typeName) {
        return entity(entities, typeName).alternatives().stream()
            .filter(Alternative.Voucher.class::isInstance).map(Alternative.Voucher.class::cast)
            .findFirst().orElseThrow();
    }

    /** The type id of the entity's one alternative, which must be a resolvable node id alternative. */
    private static String nodeIdOnly(Entity entity) {
        assertThat(entity.alternatives()).singleElement().isInstanceOf(Alternative.NodeId.class);
        var nodeId = (Alternative.NodeId) entity.alternatives().getFirst();
        assertThat(nodeId.resolvable()).isTrue();
        return nodeId.typeId();
    }
}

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
 * {@code scenarios/node-id-decode-record}, a graph with nodes and no federation, which states no
 * entity, {@code Query.node} resolving its nodes apart; over
 * {@code scenarios/node-stub-entity-key}, a stub keyed by its own id, an entity here decoded by its
 * own type id, beside a stub with no key of its own, which is no entity here; and over the accepting voucher scenarios, the section each
 * field of the key a voucher decodes onto is supplied by.
 */
@PipelineTier
class EntityKeyQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static List<Entity> federated;
    private static List<Entity> unfederated;
    private static List<Entity> keyedStub;

    @BeforeAll
    static void read() {
        federated = FACTS.read("scenarios/entity-key-alternatives", graph -> EntityKeyQuery.read(graph.handle()));
        unfederated = FACTS.read("scenarios/node-id-decode-record", graph -> EntityKeyQuery.read(graph.handle()));
        keyedStub = FACTS.read("scenarios/node-stub-entity-key", graph -> EntityKeyQuery.read(graph.handle()));
    }

    private static Entity entity(List<Entity> entities, String typeName) {
        return entities.stream().filter(e -> e.typeName().equals(typeName)).findFirst().orElseThrow();
    }

    @Test
    void entitiesAreTheKeyedTypesInTypeNameOrder() {
        assertThat(federated).extracting(Entity::typeName)
            .isSortedAccordingTo(Comparator.naturalOrder())
            .contains("Rental", "Actor");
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
    void aNodeOfAGraphWithNoFederationIsNoEntity() {
        // No key states it an entity: the minted node key is a federation-linked graph's, and Query.node
        // resolves the node by its id apart from the entity dispatch.
        assertThat(unfederated).isEmpty();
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
        // In a federation-linked graph, beside a stub keyed by its id and a node keyed by its minted key.
        assertThat(keyedStub).extracting(Entity::typeName).contains("Level", "Film").doesNotContain("BareLevel");
    }

    @Test
    void aVoucherIsNoKey_theAcceptingEntityIsReachedByItsAuthoredKey() {
        var entity = entity(FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> EntityKeyQuery.read(graph.handle())), "VgsResultat");
        assertThat(entity.alternatives()).singleElement().isInstanceOfSatisfying(Alternative.Direct.class,
            direct -> assertThat(direct.fields()).extracting(f -> f.fieldName()).containsExactly("id"));
        var accept = entity.accept().orElseThrow();
        assertThat(accept.voucherField()).isEqualTo("internalGraphitronVoucher");
        assertThat(accept.scope()).isEqualTo("vgs-resultater");
        assertThat(accept.vouchedFor()).extracting(f -> f.fieldName()).containsExactly("eierId");
        assertThat(entity.typeGuarded()).isTrue();
    }

    @Test
    void theVouchedForFieldsAreInVouchesForOrder() {
        var accept = entity(FACTS.read("scenarios/voucher-accept-mixed-key",
            graph -> EntityKeyQuery.read(graph.handle())), "Enrolment").accept().orElseThrow();
        assertThat(accept.vouchedFor()).extracting(f -> f.fieldName()).containsExactly("orgId", "personId");
        assertThat(accept.vouchedFor()).extracting(f -> f.column().columnName()).containsExactly("org_id", "person_id");
    }

    /**
     * Each accepting type's values read on an arm of its own, so each type's vouched-for fields are in its
     * own order: two types vouching for the same fields in opposite orders keep them.
     */
    @Test
    void eachAcceptingTypesFieldsAreInItsOwnOrder() {
        var entities = FACTS.read("scenarios/voucher-accept-two-orders", graph -> EntityKeyQuery.read(graph.handle()));
        assertThat(entity(entities, "Enrolment").accept().orElseThrow().vouchedFor())
            .extracting(f -> f.fieldName()).containsExactly("orgId", "personId");
        assertThat(entity(entities, "Registration").accept().orElseThrow().vouchedFor())
            .extracting(f -> f.fieldName()).containsExactly("personId", "orgId");
    }

    /**
     * The generated key's row takes its components from {@link ConnectionKeyShape}, and the dispatch
     * constructs it positionally from {@link EntityAcceptQuery}: the two read one order per type. Both
     * columns are {@code Int} here, so a disagreement would swap values silently rather than fail to
     * compile.
     */
    @Test
    void theKeysRowAndTheDispatchsConstructionAgreeOnEachTypesOrder() {
        FACTS.read("scenarios/voucher-accept-two-orders", graph -> {
            var shape = ConnectionKeyShape.read(graph.handle(), null);
            var entities = EntityKeyQuery.read(graph.handle());
            assertThat(shape.accepting()).extracting(ConnectionKeyShape.AcceptingKey::typeName)
                .containsExactly("Enrolment", "Registration");
            for (var accepting : shape.accepting()) {
                assertThat(entity(entities, accepting.typeName()).accept().orElseThrow().vouchedFor())
                    .as(accepting.typeName()).extracting(f -> f.fieldName())
                    .containsExactlyElementsOf(accepting.parts().stream()
                        .map(ConnectionKeyShape.AcceptingKey.Part::name).toList());
            }
            return null;
        });
    }

    @Test
    void anAcceptingTypeGuardedByItsFieldsIsNoGuardedEntity() {
        var entity = entity(FACTS.read("scenarios/voucher-guard-field",
            graph -> EntityKeyQuery.read(graph.handle())), "Sak");
        assertThat(entity.accept()).isPresent();
        assertThat(entity.typeGuarded()).isFalse();
    }

    /** The type id of the entity's one alternative, which must be a resolvable node id alternative. */
    private static String nodeIdOnly(Entity entity) {
        assertThat(entity.alternatives()).singleElement().isInstanceOf(Alternative.NodeId.class);
        var nodeId = (Alternative.NodeId) entity.alternatives().getFirst();
        assertThat(nodeId.resolvable()).isTrue();
        return nodeId.typeId();
    }
}

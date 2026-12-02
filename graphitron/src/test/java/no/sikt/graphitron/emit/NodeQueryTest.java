package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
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
 * {@link NodeQuery}'s nodes over the {@code scenarios/node-served-by-id} and
 * {@code scenarios/node-served-by-id-tenant} fact documents: each row carries the node's name, the wire
 * type id its ids answer to, the classes its table is reached through, its key columns in key order and
 * the tenant column's place among them, in type name order. Which nodes draw a row is
 * {@code graphitron_node_served_by_id}'s population, claimed by the documents themselves, so this
 * asserts what a row holds.
 */
@PipelineTier
class NodeQueryTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static List<NodeQuery.Node> nodes;
    private static List<NodeQuery.Node> tenanted;

    @BeforeAll
    static void read() {
        nodes = FACTS.read("scenarios/node-served-by-id", graph -> NodeQuery.read(graph.handle()));
        tenanted = FACTS.read("scenarios/node-served-by-id-tenant", graph -> NodeQuery.read(graph.handle()));
    }

    private static NodeQuery.Node named(List<NodeQuery.Node> in, String typeName) {
        return in.stream().filter(n -> n.typeName().equals(typeName)).findFirst().orElseThrow();
    }

    @Test
    void eachRowCarriesTheTypeIdItsNodesIdsAnswerTo() {
        assertThat(nodes).extracting(NodeQuery.Node::typeName, NodeQuery.Node::typeId)
            .contains(tuple("Customer", "Customer"), tuple("Film", "F"));
    }

    @Test
    void theRowsAreInTypeNameOrder() {
        assertThat(nodes).extracting(NodeQuery.Node::typeName).isSortedAccordingTo(Comparator.naturalOrder());
    }

    @Test
    void eachRowNamesItsTableThroughTheGeneratedClasses_andItsKeyInKeyOrder() {
        var customer = named(nodes, "Customer");
        assertThat(customer.tableClass()).endsWith(".Customer");
        assertThat(customer.tableField()).isEqualTo("CUSTOMER");
        assertThat(customer.tablesClass()).endsWith(".Tables");
        assertThat(customer.keyColumns()).extracting(ColumnRef::sqlName).containsExactly("customer_id");
    }

    @Test
    void aBuildWithoutATenantColumnHasNoTenantPosition() {
        assertThat(nodes).extracting(NodeQuery.Node::tenantPosition).containsOnlyNulls();
    }

    @Test
    void theTenantPositionIsTheTenantColumnsPlaceInTheKey() {
        var film = named(tenanted, "Film");
        assertThat(film.tenantPosition()).isEqualTo(0);
        var filmActor = named(tenanted, "FilmActor");
        assertThat(filmActor.keyColumns()).extracting(ColumnRef::sqlName)
            .containsExactlyInAnyOrder("actor_id", "film_id");
        assertThat(filmActor.tenantPosition()).isNotNull();
        assertThat(filmActor.keyColumns().get(filmActor.tenantPosition()).sqlName()).isEqualTo("film_id");
    }

    @Test
    void aNodeOverATableWithoutTheTenantColumnIsGlobal() {
        assertThat(named(tenanted, "Language").tenantPosition()).isNull();
    }

    @Test
    void aNodeKeyedWithoutItsTablesTenantColumnHasNoTenantPosition() {
        assertThat(named(tenanted, "Inventory").tenantPosition()).isNull();
    }
}

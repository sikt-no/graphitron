package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link VoucherRuntime#roles}, the gates on the voucher runtime, read apart: a graph minting an issue
 * key issues, over {@code scenarios/voucher-issue}; a graph minting an accept key accepts, over
 * {@code scenarios/voucher-accept-subgraph}; a federated graph minting only node keys does neither,
 * over {@code scenarios/entity-key-alternatives}.
 */
@PipelineTier
class VoucherRuntimeGateTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aGraphMintingAnIssueKeyIssuesAndAcceptsNothing() {
        var roles = FACTS.read("scenarios/voucher-issue", graph -> VoucherRuntime.roles(graph.handle()));
        assertThat(roles).isEqualTo(new VoucherRuntime.Roles(true, false));
        assertThat(roles.any()).isTrue();
    }

    @Test
    void aGraphMintingAnAcceptKeyAcceptsAndIssuesNothing() {
        var roles = FACTS.read("scenarios/voucher-accept-subgraph", graph -> VoucherRuntime.roles(graph.handle()));
        assertThat(roles).isEqualTo(new VoucherRuntime.Roles(false, true));
        assertThat(roles.any()).isTrue();
    }

    @Test
    void aGraphMintingOnlyNodeKeysNeitherIssuesNorAccepts() {
        var roles = FACTS.read("scenarios/entity-key-alternatives", graph -> VoucherRuntime.roles(graph.handle()));
        assertThat(roles).isEqualTo(VoucherRuntime.Roles.none());
        assertThat(roles.any()).isFalse();
    }

    @Test
    void anAcceptingGraphsConnectionKeyHasAnArmPerAcceptingTypeWithAPartPerFieldTypedByItsColumn() {
        var shape = FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> ConnectionKeyShape.read(graph.handle(), null));
        assertThat(shape.accepting()).singleElement().isEqualTo(new ConnectionKeyShape.AcceptingKey("VgsResultat",
            List.of(new ConnectionKeyShape.AcceptingKey.Part("eierId", ClassName.get(String.class)))));
        assertThat(shape.hasTenant()).isFalse();
        assertThat(shape.accepts()).isTrue();
        assertThat(shape.hasParts()).isTrue();
    }

    @Test
    void differentlyShapedAcceptingTypesEachHaveAnArmOfTheirOwnInTheirOwnOrder() {
        var shape = FACTS.read("scenarios/voucher-accept-shapes",
            graph -> ConnectionKeyShape.read(graph.handle(), null));
        var string = ClassName.get(String.class);
        var integer = ClassName.get(Integer.class);
        assertThat(shape.accepting()).containsExactly(
            new ConnectionKeyShape.AcceptingKey("Actor", List.of(new ConnectionKeyShape.AcceptingKey.Part("firstName", string))),
            new ConnectionKeyShape.AcceptingKey("Customer", List.of(
                new ConnectionKeyShape.AcceptingKey.Part("lastName", string),
                new ConnectionKeyShape.AcceptingKey.Part("customerId", integer))),
            new ConnectionKeyShape.AcceptingKey("Rental", List.of(new ConnectionKeyShape.AcceptingKey.Part("firstName", integer))),
            new ConnectionKeyShape.AcceptingKey("Staff", List.of(new ConnectionKeyShape.AcceptingKey.Part("firstName", string))));
    }

    @Test
    void aGraphAcceptingNothingHasAConnectionKeyWithNoPart() {
        var shape = FACTS.read("scenarios/voucher-issue", graph -> ConnectionKeyShape.read(graph.handle(), null));
        assertThat(shape.hasParts()).isFalse();
    }
}

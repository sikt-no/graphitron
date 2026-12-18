package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.emit.ChildLoadQuery;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A connection over an interface a discriminator tells apart that the store routes by its entity's
 * voucher passes the vouched-route invariant only where the store's child load takes it, the keyed
 * page being what reads it on the voucher's connection; read off
 * {@code scenarios/discriminated-child-connection-routed}.
 */
@PipelineTier
class VouchedRouteInvariantPipelineTest {

    private static final String DOCUMENT = "scenarios/discriminated-child-connection-routed";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void aVouchedDiscriminatedConnectionPassesOnlyWhereTheChildLoadTakesIt() {
        var model = TestSchemaHelper.walkBundle(Scenario.load(DOCUMENT).composed()).model();
        assertThat(model.field("Stream", "events")).isInstanceOf(ChildField.BatchedTableInterfaceField.class);
        var loads = FACTS.read(DOCUMENT, graph -> ChildLoadQuery.read(graph.handle()));
        assertThat(loads.loadFor("Stream", "events")).isPresent();

        assertThatCode(() -> GraphitronSchemaBuilder.requireVouchedRoutesBatched(model, Set.of("Stream.events"), loads))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> GraphitronSchemaBuilder.requireVouchedRoutesBatched(model, Set.of("Stream.events"),
                ChildLoadQuery.Loads.none()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("'Stream.events' is routed by its entity's voucher")
            .hasMessageContaining("the store's child load does not take");
    }
}

package no.sikt.graphitron.rewrite.generators;

import no.sikt.graphitron.emit.ConnectionKeyShape;
import no.sikt.graphitron.emit.VoucherRouteQuery;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.schema.AttributedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.rewrite.model.ChildField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static no.sikt.graphitron.common.configuration.TestConfiguration.testContext;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A field the store routes by its parent entity's voucher, over {@code scenarios/voucher-guard-field}
 * ({@code Sak.hendelser}, marked {@code @requiresVoucher} on an accepting type, no {@code @splitQuery}
 * written): the emit side reads the route off the store and hands it to the emitters on the key shape,
 * and the walk classifies the field batched because of it. Over {@code scenarios/voucher-accept-subgraph},
 * whose accepting type the type marker guards, no field is routed. What the emitted dispatch and fetcher
 * do with the route is run, compiled, by {@code VoucherFieldDispatchTest}.
 */
@PipelineTier
class VoucherRouteEmissionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private record Read(Set<String> routes, ConnectionKeyShape shape, GraphitronSchema routed,
                        GraphitronSchema unrouted) {}

    private static Read guarded;
    private static Set<String> typeMarkerRoutes;

    @BeforeAll
    static void read() {
        guarded = FACTS.read("scenarios/voucher-guard-field", graph -> {
            var ctx = testContext();
            var routes = VoucherRouteQuery.read(graph.handle());
            var attributed = AttributedRegistry.of(graph.schema().written(),
                new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader()), graph.handle());
            var assembled = GraphitronSchemaBuilder.assembleOrFail(SchemaAssembly.of(attributed.registry()));
            var routed = GraphitronSchemaBuilder.buildBundle(attributed, assembled, ctx, Set.of(), Map.of(),
                Map.of(), List.of(), Set.of(), List.of(), routes);
            var unrouted = GraphitronSchemaBuilder.buildBundle(attributed, assembled, ctx, Set.of(), Map.of(),
                Map.of(), List.of(), Set.of(), List.of(), Set.of());
            return new Read(routes, ConnectionKeyShape.read(graph.handle(), null), routed.model(),
                unrouted.model());
        });
        typeMarkerRoutes = FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> VoucherRouteQuery.read(graph.handle()));
    }

    @Test
    void theRouteIsReadOffTheStoredConnection_andHandedToTheEmittersOnTheKeyShape() {
        assertThat(guarded.routes()).containsExactly("Sak.hendelser");
        assertThat(guarded.shape().vouchedRoutes()).containsExactly("Sak.hendelser");
        assertThat(guarded.shape().routesByVoucher("Sak")).isTrue();
        assertThat(typeMarkerRoutes).as("a type marker routes no field").isEmpty();
    }

    @Test
    void theRoutedFieldClassifiesBatched_withNoSplitQueryWritten() {
        assertThat(guarded.routed().field("Sak", "hendelser")).isInstanceOf(ChildField.BatchedTableField.class);
        assertThat(guarded.unrouted().field("Sak", "hendelser"))
            .as("the stored route, not the directive, is what splits it")
            .isInstanceOf(ChildField.TableField.class);
        assertThat(guarded.routed().diagnostics()).isEmpty();
    }
}

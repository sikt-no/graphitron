package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.emit.ConnectionKeyShape;
import no.sikt.graphitron.emit.EntityKeyQuery;
import no.sikt.graphitron.emit.VoucherRouteQuery;
import no.sikt.graphitron.model.jooq.JooqCatalog;
import no.sikt.graphitron.model.schema.AttributedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.GraphitronSchema;
import no.sikt.graphitron.rewrite.GraphitronSchemaBuilder;
import no.sikt.graphitron.rewrite.generators.util.EntityFetcherDispatchClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.EntityTenantRouting;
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
 * written): the emit side reads the route off the store, the walk classifies the field batched because
 * of it, the dispatch carries the representation's voucher onto the entity's slot, the field's fetcher
 * admits it through the dispatch's shared admission, and its rows method acquires on the vouched key the
 * batch closes. Over {@code scenarios/voucher-accept-subgraph}, whose accepting type the type marker
 * guards, no field is routed and the dispatch carries nothing.
 */
@PipelineTier
class VoucherRouteEmissionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "voucherroute";

    private record Emitted(Set<String> routes, ConnectionKeyShape shape, GraphitronSchema routed,
                           GraphitronSchema unrouted, String dispatch, String sakFetchers) {}

    private static Emitted guarded;
    private static Set<String> typeMarkerRoutes;
    private static String typeMarkerDispatch;

    @BeforeAll
    static void read() {
        guarded = FACTS.read("scenarios/voucher-guard-field", graph -> {
            var ctx = testContext();
            var routes = VoucherRouteQuery.read(graph.handle());
            var shape = ConnectionKeyShape.read(graph.handle(), null);
            var attributed = AttributedRegistry.of(graph.schema().written(),
                new JooqCatalog(ctx.jooqPackage(), ctx.codegenLoader()), graph.handle());
            var assembled = GraphitronSchemaBuilder.assembleOrFail(SchemaAssembly.of(attributed.registry()));
            var routed = GraphitronSchemaBuilder.buildBundle(attributed, assembled, ctx, Set.of(), Map.of(),
                Map.of(), List.of(), Set.of(), List.of(), routes);
            var unrouted = GraphitronSchemaBuilder.buildBundle(attributed, assembled, ctx, Set.of(), Map.of(),
                Map.of(), List.of(), Set.of(), List.of(), Set.of());
            var dispatch = EntityFetcherDispatchClassGenerator.generate(EntityKeyQuery.read(graph.handle()),
                EntityTenantRouting.none(), shape, PACKAGE);
            var plan = no.sikt.graphitron.plan.EmitPlan.produce(routed.model(), routed.federationLink(),
                routed.usesOneOf(), PACKAGE,
                no.sikt.graphitron.model.derive.ResolvedKeyProjections.Projections.empty(), graph.handle());
            var fetchers = TypeFetcherGenerator.generate(routed.model(), routed.assembled(), PACKAGE,
                plan.launchers(), plan.typeUnits().fetchers(), plan.typeUnits().errorFetchers(),
                plan.routineWrites(),
                no.sikt.graphitron.emit.RootFrame.Rows.framed(plan.rootReads(),
                    no.sikt.graphitron.emit.FrameQuery.read(graph.handle()),
                    no.sikt.graphitron.emit.ConnectionQuery.read(graph.handle()),
                    no.sikt.graphitron.emit.ConnectionQuery.tenantType(graph.handle())),
                plan.keyProjections(), plan.errorChannels(), plan.outboxes(),
                no.sikt.graphitron.emit.RecordAccessorQuery.read(graph.handle()),
                no.sikt.graphitron.emit.ServiceEmission.none(), shape, plan.projections().flip());
            return new Emitted(routes, shape, routed.model(), unrouted.model(), only(dispatch),
                simple(fetchers.stream().filter(t -> t.name().equals("SakFetchers")).findFirst().orElseThrow()));
        });
        typeMarkerRoutes = FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> VoucherRouteQuery.read(graph.handle()));
        typeMarkerDispatch = FACTS.read("scenarios/voucher-accept-subgraph",
            graph -> only(EntityFetcherDispatchClassGenerator.generate(EntityKeyQuery.read(graph.handle()),
                EntityTenantRouting.none(), ConnectionKeyShape.read(graph.handle(), null), PACKAGE)));
    }

    private static String only(List<TypeSpec> specs) {
        assertThat(specs).hasSize(1);
        return simple(specs.getFirst());
    }

    /** {@code spec}'s source with every package qualifier dropped, so a type reads by its simple name. */
    private static String simple(TypeSpec spec) {
        return spec.toString().replaceAll("\\b[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)*\\.(?=[A-Z])", "");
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

    @Test
    void theDispatchCarriesTheRepresentationsVoucherOntoTheSlot_readingTheRowOnTheCallersOwnKey() {
        assertThat(guarded.dispatch())
            .contains("ConnectionKey key = ConnectionKey.defaultSource();")
            .contains("Object carriedVoucher = rep.get(\"internalGraphitronVoucher\");")
            .contains(".localContext(new ConnectionKey.Carried(key, carriedVoucher))")
            .contains("public static void admitSakVoucher(")
            .doesNotContain("pending.defer(");
        assertThat(typeMarkerDispatch)
            .as("the type marker admits through the shared admission and carries no voucher")
            .contains("admitVgsResultatVoucher(env, presented);")
            .contains("pending.defer(")
            .doesNotContain("ConnectionKey.Carried");
    }

    @Test
    void theFieldsFetcherAdmitsTheCarriedVoucher_andItsRowsMethodAcquiresOnTheClosedVouchedSet() {
        assertThat(guarded.sakFetchers())
            .contains("Object voucher = OwnedConnections.voucherHandedDown(env);")
            .contains("EntityFetcherDispatch.admitSakVoucher(env, voucher);")
            .contains(".localContext(OwnedConnections.of(env).closeVouched())")
            .contains("DSLContext dsl = OwnedConnections.dslFor(env, OwnedConnections.of(env).closeVouched());");
        var fetcher = guarded.sakFetchers();
        assertThat(fetcher.indexOf("voucherHandedDown(env)"))
            .as("the voucher is admitted before the loader is named or loaded")
            .isLessThan(fetcher.indexOf("handedDownLoaderName(env"));
    }
}

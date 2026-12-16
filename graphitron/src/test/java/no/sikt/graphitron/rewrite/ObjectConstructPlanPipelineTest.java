package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.command.TypeUnitCommand;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.emit.ConstructEmission;
import no.sikt.graphitron.emit.ServiceEmission;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.plan.EmitPlan;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import no.sikt.graphitron.model.schema.AttributedRegistry;
import no.sikt.graphitron.model.schema.SchemaAssembly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where a {@code @construct} under a service's object lands in the plan, read from the
 * {@code defects/construct-object-accessor} fact document: the construct field is the store's whole,
 * so the walk classifies it a store-owned field resolving nothing, and the type it builds is planned its
 * fetchers class through the store's channel beside the service's object hosting the construct's own
 * fetcher.
 */
@PipelineTier
class ObjectConstructPlanPipelineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String DOCUMENT = "defects/construct-object-accessor";

    @Test
    @DisplayName("the construct field under the object is store-owned, and both types are planned a fetchers class")
    void storeOwnedAndPlanned() {
        var ctx = TestConfiguration.testContext();
        var registry = TestSchemaHelper.parseRegistryWithPrelude(Scenario.load(DOCUMENT).composed());
        no.sikt.graphitron.model.schema.input.FederationLinkApplier.apply(registry);
        var attributed = AttributedRegistry.from(registry);
        var assembled = GraphitronSchemaBuilder.assembleOrFail(SchemaAssembly.of(registry));
        var plan = FACTS.read(DOCUMENT, graph -> {
            // The walk as a run builds it, handed the constructs the store states.
            var constructs = ConstructEmission.read(graph.handle());
            var bundle = GraphitronSchemaBuilder.buildBundle(attributed, assembled, ctx, Set.of(), Map.of(),
                Map.of(), List.of(), Set.of(), List.of(), Set.of(), constructs);
            assertThat(bundle.model().field("LanguageHolder", "stub"))
                .isInstanceOf(GraphitronField.StoreOwnedField.class);
            return EmitPlan.produce(bundle.model(), bundle.federationLink(), bundle.usesOneOf(),
                ctx.outputPackage(), graph.handle(),
                FetcherOwnership.of(ServiceEmission.read(graph.handle()), constructs));
        });
        assertThat(plan.typeUnits().fetchers()).extracting(TypeUnitCommand.FetchersUnit::typeName)
            .contains("LanguageHolder", "LanguageStub");
    }
}

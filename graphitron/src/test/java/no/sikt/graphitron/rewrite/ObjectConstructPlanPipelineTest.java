package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.command.TypeUnitCommand;
import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.emit.ConstructEmission;
import no.sikt.graphitron.emit.ServiceEmission;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.plan.EmitPlan;
import no.sikt.graphitron.rewrite.model.GraphitronField;
import no.sikt.graphitron.rewrite.model.GraphitronType;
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
 * {@code scenarios/construct-object-parent} fact document, whose holder's only object field is the
 * construct: the service's class backs the holder itself, the construct field being built from it and
 * never a carrier's data field, so the walk classifies the holder a result type of that class, the
 * construct field a store-owned field resolving nothing, and nothing of the type the construct
 * builds; the plan gives the holder a fetchers class hosting the construct's own fetcher, and the
 * built type its fetchers class through the store's channel.
 */
@PipelineTier
class ObjectConstructPlanPipelineTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String DOCUMENT = "scenarios/construct-object-parent";

    private static final String HOLDER_CLASS = "no.sikt.graphitron.rewrite.test.services.LanguageHolder";

    @Test
    @DisplayName("the service's class backs the holder, whose construct field is store-owned and fetched, and both types are planned a fetchers class")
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
            var model = bundle.model();
            assertThat(model.type("LanguageHolder"))
                .isInstanceOfSatisfying(GraphitronType.ResultType.class,
                    holder -> assertThat(holder.fqClassName()).isEqualTo(HOLDER_CLASS));
            var stub = model.field("LanguageHolder", "stub");
            assertThat(stub).isInstanceOf(GraphitronField.StoreOwnedField.class);
            assertThat(model.fieldsOf("LanguageHolder"))
                .noneMatch(field -> field instanceof GraphitronField.UnclassifiedField);
            assertThat(model.fieldsOf("LanguageStub"))
                .noneMatch(field -> field instanceof GraphitronField.UnclassifiedField);
            var ownership = FetcherOwnership.of(ServiceEmission.read(graph.handle()), constructs);
            assertThat(ownership.hasFetcher(stub)).as("the construct's own fetcher is planned").isTrue();
            return EmitPlan.produce(model, bundle.federationLink(), bundle.usesOneOf(),
                ctx.outputPackage(), graph.handle(), ownership);
        });
        assertThat(plan.typeUnits().fetchers()).extracting(TypeUnitCommand.FetchersUnit::typeName)
            .contains("LanguageHolder", "LanguageStub");
    }
}

package no.sikt.graphitron.plan;

import no.sikt.graphitron.common.configuration.TestConfiguration;
import no.sikt.graphitron.emit.ConstructEmission;
import no.sikt.graphitron.emit.ServiceEmission;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.model.test.Scenario;
import no.sikt.graphitron.rewrite.FetcherOwnership;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.generators.schema.FetcherRegistrationsEmitter;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fetchers row and registrations of a type a {@code @construct} builds. A type only constant
 * constructs on {@code @error} types build is reached by no nesting field, so the classified model
 * leaves it out, and it gets both from the store. A type a nesting field also reaches keeps the row
 * the reach gives it and gets no second one.
 */
@PipelineTier
class ConstructTypeUnitTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    /**
     * The type units the plan for the document at {@code path} states, its fetcher-hosting rows asking
     * the store's ownership, the constructs' included, as a run's plan does.
     */
    private static TypeUnitRelation units(String path) {
        var ctx = TestConfiguration.testContext();
        var bundle = TestSchemaHelper.walkBundle(Scenario.load(path).composed(), ctx);
        return FACTS.read(path, graph -> EmitPlan.produce(bundle.model(), bundle.federationLink(), bundle.usesOneOf(),
            ctx.outputPackage(), graph.handle(), FetcherOwnership.of(ServiceEmission.read(graph.handle()),
                ConstructEmission.read(graph.handle()), no.sikt.graphitron.emit.ChildLoadQuery.Loads.none(),
                no.sikt.graphitron.emit.HeldReadQuery.read(graph.handle()))).typeUnits());
    }

    /** The {@code registerFetchers} bodies of the document at {@code path}, by type, under the same ownership. */
    private static java.util.Map<String, com.palantir.javapoet.CodeBlock> registrations(String path) {
        var ctx = TestConfiguration.testContext();
        var bundle = TestSchemaHelper.walkBundle(Scenario.load(path).composed(), ctx);
        return FACTS.read(path, graph -> FetcherRegistrationsEmitter.emit(bundle.model(), ctx.outputPackage(),
            FetcherOwnership.of(ServiceEmission.read(graph.handle()), ConstructEmission.read(graph.handle()),
                no.sikt.graphitron.emit.ChildLoadQuery.Loads.none(),
                no.sikt.graphitron.emit.HeldReadQuery.read(graph.handle()))));
    }

    @Test
    @DisplayName("a type only constant constructs build gets one fetchers row, and its class registers them")
    void aTypeOnlyConstantsBuild() {
        var units = units("scenarios/error-constant-field");

        assertThat(units.fetchers()).filteredOn(row -> row.typeName().equals("Feilnavn")).singleElement()
            .extracting(row -> row.unit().simpleName()).isEqualTo("FeilnavnFetchers");
        assertThat(registrations("scenarios/error-constant-field")).containsKey("Feilnavn");
    }

    @Test
    @DisplayName("a type a nesting field also reaches gets no second row")
    void aTypeANestingFieldReaches() {
        var units = units("scenarios/construct-slot");

        assertThat(units.fetchers()).filteredOn(row -> row.typeName().equals("LanguageStub")).hasSize(1);
    }
}

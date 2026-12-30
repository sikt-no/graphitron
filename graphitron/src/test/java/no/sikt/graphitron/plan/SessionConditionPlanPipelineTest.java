package no.sikt.graphitron.plan;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.render.ProjectionUnitRenderer;
import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The plan and render half of a session-reading {@code @condition}: the condition row reads the
 * session, so its glue takes the statement's {@code dsl}, and the projection renderer has the units
 * of the types the store states read the session take it, with every nested unit spliced beneath one.
 *
 * <p>The schema is a cycle: {@code Store.customers} carries the session-reading condition and
 * {@code Customer.store} reaches {@code Store} back, so the store states both read the session, the
 * closure {@code scenarios/tabletype-session-sweep} pins; that answer is handed to the renderer as the
 * generator hands it. {@code Store.address} nests {@code StoreAddress}, whose unit reads Store's row.
 * {@code Language} reaches neither and keeps its signature.
 */
@PipelineTier
class SessionConditionPlanPipelineTest {

    private static final String SDL = """
        type Store @table(name: "store") {
            storeId: Int! @field(name: "STORE_ID")
            customers: [Customer!]! @condition(condition: {
                className: "no.sikt.graphitron.rewrite.TestConditionStub",
                method: "sessionBoxed",
                argMapping: "brukerId: $session.brukerId"})
            address: StoreAddress
        }
        type StoreAddress {
            addressId: Int @field(name: "ADDRESS_ID")
        }
        type Customer @table(name: "customer") {
            firstName: String! @field(name: "FIRST_NAME")
            store: Store
        }
        type Language @table(name: "language") {
            name: String @field(name: "NAME")
        }
        type Query { stores: [Store!]! languages: [Language!]! }
        """;

    private static no.sikt.graphitron.rewrite.GraphitronSchema schema() {
        return TestSchemaHelper.buildSchema(SDL);
    }

    @Test
    void conditionRow_readsTheSession() {
        var schema = schema();
        var conditions = ConditionCommands.produce(schema, DEFAULT_OUTPUT_PACKAGE);

        var row = conditions.rows().stream()
            .filter(r -> r.coordinate().getFieldName().equals("customers")).findFirst().orElseThrow();
        assertThat(row.readsSession()).isTrue();
        assertThat(row.readsRequestContext()).isFalse();
    }

    @Test
    void renderedProjections_takeDslExactlyForTheSessionTypesAndTheUnitsNestedInThem() {
        var schema = schema();
        var conditions = ConditionCommands.produce(schema, DEFAULT_OUTPUT_PACKAGE);
        var relation = ProjectionCommands.produce(schema, conditions, DEFAULT_OUTPUT_PACKAGE);
        var units = new GeneratedUnits(DEFAULT_OUTPUT_PACKAGE);

        List<TypeSpec> rendered = ProjectionUnitRenderer.render(relation.rows(),
            Set.of(units.typeClass("Store"), units.typeClass("Customer")), DEFAULT_OUTPUT_PACKAGE);
        var byName = rendered.stream().collect(java.util.stream.Collectors.toMap(TypeSpec::name, t -> t));

        assertThat(project(byName.get("Store")).parameters()).extracting(p -> p.name())
            .containsExactly("grouped", "table", "env", "rowGate", "dsl");
        assertThat(project(byName.get("Customer")).parameters()).extracting(p -> p.name())
            .containsExactly("grouped", "table", "env", "rowGate", "dsl");
        assertThat(project(byName.get("StoreStoreAddress")).parameters()).extracting(p -> p.name())
            .as("Store's nested unit, spliced into Store's row")
            .containsExactly("grouped", "table", "env", "rkPath", "dsl");
        assertThat(project(byName.get("Language")).parameters()).extracting(p -> p.name())
            .containsExactly("grouped", "table", "env", "rowGate");
    }

    private static com.palantir.javapoet.MethodSpec project(TypeSpec unit) {
        return unit.methodSpecs().stream().filter(m -> m.name().equals("$project")).findFirst().orElseThrow();
    }
}

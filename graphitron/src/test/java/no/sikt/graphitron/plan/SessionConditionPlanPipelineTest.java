package no.sikt.graphitron.plan;

import no.sikt.graphitron.rewrite.TestSchemaHelper;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static no.sikt.graphitron.common.configuration.TestConfiguration.DEFAULT_OUTPUT_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The plan half of a session-reading {@code @condition}: the condition row reads the session, so its
 * glue takes the statement's {@code dsl}. The projection units taking it are the store's
 * ({@code ProjectionEmitterExecutionTest}, the session scenario).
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
}

package no.sikt.graphitron.rewrite.test.querydb;

import graphql.ExecutionResult;
import graphql.schema.DataFetchingEnvironment;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.schema.FetcherErrorResponse;
import no.sikt.graphitron.generated.schema.GraphitronClientException;
import no.sikt.graphitron.generated.schema.GraphitronRuntime;
import no.sikt.graphitron.generated.schema.NodeIdLimit;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage of {@link NodeIdLimit}, the consumer hook that bounds how many ids one
 * operation may give {@code nodes}, through the generated engine: the lists of an operation are summed
 * across aliases, a field past the limit answers {@code null} with one client error at its own path and
 * a field before it keeps its rows, and the limit is the runtime's or, on the escape hatch, the request
 * context's. The refusal is a client error like any other, so {@code FetcherErrorResponse} rewords it.
 */
@ExecutionTier
class KeyLimitExecutionTest {

    private static final String TWO_ALIASED_NODES = """
        query ($ids: [ID!]!) {
          first: nodes(ids: $ids) { ... on Customer { customerId } }
          second: nodes(ids: $ids) { ... on Customer { customerId } }
        }""";

    private static final List<String> TWO_CUSTOMERS =
        List.of(NodeIdEncoder.encode("Customer", 1), NodeIdEncoder.encode("Customer", 2));

    @Test
    @SuppressWarnings("unchecked")
    void twoAliasedFieldsAreSummed_theLaterFailsAlone_andTheEarlierKeepsItsRows() {
        var result = run(Graphitron.runtime(SQLDialect.POSTGRES).withNodeIdLimit(env -> 3));

        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getPath()).isEqualTo(List.of("second"));
            assertThat(error.getMessage()).isEqualTo(
                "nodes takes at most 3 ids in one request, and this request gives more. Split the ids over several requests.");
        });
        var data = (Map<String, Object>) result.getData();
        assertThat((List<Map<String, Object>>) data.get("first"))
            .extracting(row -> row.get("customerId")).containsExactly(1, 2);
        assertThat(data.get("second")).isNull();
    }

    @Test
    void eitherListAloneMeetsTheLimit() {
        var result = run(Graphitron.runtime(SQLDialect.POSTGRES).withNodeIdLimit(env -> 4));
        assertThat(result.getErrors()).isEmpty();
    }

    @Test
    void theEscapeHatchEngine_readsTheLimitFromTheRequestsContext() {
        NodeIdLimit limit = env -> 3;
        var dsl = DSL.using(SakilaDatabase.url(), SakilaDatabase.user(), SakilaDatabase.password());
        var result = Graphitron.newGraphQL().build().execute(Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query(TWO_ALIASED_NODES)
            .variables(Map.of("ids", TWO_CUSTOMERS))
            .graphQLContext(b -> b.put(NodeIdLimit.class, limit))
            .build());
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getPath()).isEqualTo(List.of("second")));
    }

    @Test
    void theRefusalIsReworded_asAnyClientErrorIs() {
        var response = new FetcherErrorResponse() {
            @Override
            public String clientErrorMessage(GraphitronClientException error, DataFetchingEnvironment env) {
                return "Too many ids.";
            }
        };
        var result = run(Graphitron.runtime(SQLDialect.POSTGRES).withNodeIdLimit(env -> 3)
            .withFetcherErrorResponse(response));
        assertThat(result.getErrors()).singleElement()
            .satisfies(error -> assertThat(error.getMessage()).isEqualTo("Too many ids."));
    }

    @Test
    void theDefaultIsAThousand() {
        assertThat(GraphitronRuntime.DEFAULT_NODE_ID_LIMIT).isEqualTo(1000);
    }

    private static ExecutionResult run(GraphitronRuntime runtime) {
        var dataSource = new org.postgresql.ds.PGSimpleDataSource();
        dataSource.setUrl(SakilaDatabase.url());
        dataSource.setUser(SakilaDatabase.user());
        dataSource.setPassword(SakilaDatabase.password());
        var engine = runtime.newGraphQL(Graphitron.buildSchema(b -> {})).build();
        return engine.execute(Graphitron.newOwnedExecutionInput(
                no.sikt.graphitron.sakila.example.app.SakilaSessions.of("{\"sub\":\"test-user\"}", dataSource),
                "{\"sub\":\"test-user\"}", "test-user")
            .query(TWO_ALIASED_NODES)
            .variables(Map.of("ids", TWO_CUSTOMERS))
            .build());
    }
}

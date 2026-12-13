package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.facts.root_routine_payload.Graphitron;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A routine read on the query root returning a payload, through the generated facade of the fact
 * scenario {@code root-routine-payload.graphqls} against the shared database: the read calls
 * {@code films_for_actor} and hands its payload the film keys the routine's rows name, and the data
 * field re-reads those films off {@code film} in a statement of its own, in the order the routine
 * returned them. The oracle is the routine's own rows, read directly.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class RoutinePayloadExecutionTest {

    private static final GraphQL GRAPHQL = Graphitron.newGraphQL().build();

    @Test
    void theDataFieldReReadsTheFilmsTheRoutineReturned_inItsOrder() {
        var expected = TestDatabase.dsl()
            .fetch("select title from films_for_actor(1, 1) with ordinality order by ordinality")
            .getValues(0, String.class);
        assertThat(expected).as("actor 1 has films of at least a minute in the seeded catalog").isNotEmpty();

        var payload = (Map<String, Object>) execute("{ wrapped(actorId: 1, minLength: 1) { films { title } } }")
            .get("wrapped");

        assertThat(((List<Map<String, Object>>) payload.get("films")).stream().map(f -> f.get("title")).toList())
            .containsExactlyElementsOf(expected);
    }

    @Test
    void aRoutineReturningNoRowsHandsAnEmptyList() {
        var payload = (Map<String, Object>) execute("{ wrapped(actorId: 1, minLength: 100000) { films { title } } }")
            .get("wrapped");

        assertThat((List<?>) payload.get("films")).isEmpty();
    }

    private static Map<String, Object> execute(String query) {
        ExecutionResult result = GRAPHQL.execute(Graphitron.newExecutionInput(TestDatabase.dsl()).query(query).build());
        assertThat(result.getErrors()).as(query).isEmpty();
        return result.getData();
    }
}

package no.sikt.graphitron.rewrite.generated;

import no.sikt.graphitron.generated.facts.condition_parent_keys.Graphitron;
import no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record1;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact scenario {@code condition-parent-keys.graphqls} generated and run against the shared
 * database: a batched child whose {@code @condition} takes the batch's parent keys through
 * {@code $parentKeys} returns each actor exactly its own counts from the grouping view it reaches,
 * its condition called once with the batch's actors, and the same holds under a nesting type.
 */
@ExecutionTier
// Shares ParentKeyConditionFixtures.RECEIVED, which each test clears and reads.
@ResourceLock("ParentKeyConditionFixtures.RECEIVED")
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class ConditionParentKeysExecutionTest {

    @BeforeEach
    void reset() {
        ParentKeyConditionFixtures.RECEIVED.clear();
    }

    private static Map<String, Object> execute(String query) {
        var result = Graphitron.newGraphQL().build()
            .execute(Graphitron.newExecutionInput(TestDatabase.dsl()).query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** Each actor's film count per category, from the tables the view groups. */
    private static Map<Integer, Map<Integer, Integer>> countsFromTables() {
        var out = new TreeMap<Integer, Map<Integer, Integer>>();
        TestDatabase.dsl().fetch("select fa.actor_id, fc.category_id, count(*) from film_actor fa"
                + " join film_category fc on fc.film_id = fa.film_id group by fa.actor_id, fc.category_id")
            .forEach(r -> out.computeIfAbsent(r.get(0, Integer.class), k -> new TreeMap<>())
                .put(r.get(1, Integer.class), r.get(2, Integer.class)));
        return out;
    }

    private static Map<Integer, Integer> byCategory(Object counts) {
        return ((List<Map<String, Object>>) counts).stream().collect(Collectors.toMap(
            c -> (Integer) c.get("categoryId"), c -> (Integer) c.get("filmCount"), (a, b) -> a, TreeMap::new));
    }

    @Test
    void eachActorGetsItsOwnCounts_theConditionHandedTheBatchsActors() {
        var data = execute("{ actors { actorId categoryFilmCounts { categoryId filmCount } } }");
        var expected = countsFromTables();
        var actors = (List<Map<String, Object>>) data.get("actors");
        assertThat(actors).isNotEmpty();
        for (var actor : actors) {
            var id = (Integer) actor.get("actorId");
            assertThat(byCategory(actor.get("categoryFilmCounts"))).as("actor %s", id)
                .isEqualTo(expected.getOrDefault(id, Map.of()));
        }
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst())
            .extracting(key -> (Object) ((Record1<?>) key).value1())
            .containsExactlyInAnyOrderElementsOf(actors.stream().map(a -> a.get("actorId")).toList());
    }

    @Test
    void underANestingType_eachActorGetsItsOwnCounts() {
        var data = execute("{ actors { actorId categoryCounts { counts { categoryId filmCount } } } }");
        var expected = countsFromTables();
        for (var actor : (List<Map<String, Object>>) data.get("actors")) {
            var id = (Integer) actor.get("actorId");
            var nested = (Map<String, Object>) actor.get("categoryCounts");
            assertThat(byCategory(nested.get("counts"))).as("actor %s", id)
                .isEqualTo(expected.getOrDefault(id, Map.of()));
        }
    }
}

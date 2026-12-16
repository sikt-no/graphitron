package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code Actor.filmCountsByCategory}, a batched child connection over the grouping view
 * {@code actor_category_film_count_keyed}, reached in one hop through the view's foreign key to
 * {@code actor}. Being a target lift, its page and count statements each restrict the view's
 * {@code actor_id} to the batch's actor ids beside the parent-input join; the restriction is
 * redundant beside that join, so every actor still gets exactly its own counts, checked against
 * the counts computed from {@code film_actor} and {@code film_category} directly. That the
 * restriction reaches beneath the view's aggregate is pinned in the generator's execution tier,
 * by the rows the database visits.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class KeyedViewConnectionTest {

    /**
     * The test's own connection, in one REPEATABLE READ transaction rolled back when the test ends:
     * other classes may commit {@code film_actor} rows while it runs, so the request and the counts
     * it is held to ({@link #countsFromTables}) read one snapshot.
     */
    private org.jooq.CloseableDSLContext dsl;
    static GraphQL graphql;
    static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startDatabase() throws Exception {
        graphql = Graphitron.newGraphQL().build();
    }

    @BeforeEach
    void reset() {
        dsl = SakilaDatabase.dsl();
        dsl.configuration().set(new org.jooq.impl.DefaultExecuteListenerProvider(
            new org.jooq.ExecuteListener() {
                @Override
                public void executeStart(org.jooq.ExecuteContext ctx) {
                    STATEMENTS.add(ctx.sql());
                }
            }));
        dsl.connection(c -> {
            c.setAutoCommit(false);
            c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        });
        STATEMENTS.clear();
    }

    @AfterEach
    void rollBack() {
        try {
            dsl.connection(java.sql.Connection::rollback);
        } finally {
            dsl.close();
        }
    }

    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** Each actor's film count per category, from the tables the view groups, not from the view. */
    private Map<Integer, Map<Integer, Integer>> countsFromTables() {
        var out = new TreeMap<Integer, Map<Integer, Integer>>();
        dsl.fetch("select fa.actor_id, fc.category_id, count(*) from film_actor fa"
                + " join film_category fc on fc.film_id = fa.film_id group by fa.actor_id, fc.category_id")
            .forEach(r -> out.computeIfAbsent(r.get(0, Integer.class), k -> new TreeMap<>())
                .put(r.get(1, Integer.class), r.get(2, Integer.class)));
        return out;
    }

    @Test
    void eachActorPagesItsOwnCounts_andCountsThemAll() {
        Map<String, Object> data = execute(
            "{ allActors { actorId filmCountsByCategory(first: 2) "
                + "{ totalCount pageInfo { hasNextPage } nodes { categoryId filmCount } } } }");
        assertThat(STATEMENTS).as("the root, the page and the count").hasSize(3);
        var expected = countsFromTables();
        var actors = (List<Map<String, Object>>) data.get("allActors");
        assertThat(actors).hasSizeGreaterThan(1);
        for (var actor : actors) {
            var id = (Integer) actor.get("actorId");
            var own = new TreeMap<>(expected.getOrDefault(id, Map.of()));
            var connection = (Map<String, Object>) actor.get("filmCountsByCategory");
            assertThat(connection.get("totalCount")).as("actor %s", id).isEqualTo(own.size());
            assertThat(((Map<String, Object>) connection.get("pageInfo")).get("hasNextPage"))
                .as("actor %s", id).isEqualTo(own.size() > 2);
            var page = new TreeMap<Integer, Integer>();
            ((List<Map<String, Object>>) connection.get("nodes"))
                .forEach(n -> page.put((Integer) n.get("categoryId"), (Integer) n.get("filmCount")));
            var firstTwo = new TreeMap<Integer, Integer>();
            own.entrySet().stream().limit(2).forEach(e -> firstTwo.put(e.getKey(), e.getValue()));
            assertThat(page).as("actor %s", id).isEqualTo(firstTwo);
        }
    }
}

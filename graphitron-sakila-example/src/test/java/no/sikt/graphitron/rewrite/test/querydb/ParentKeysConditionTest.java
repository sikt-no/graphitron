package no.sikt.graphitron.rewrite.test.querydb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.Row1;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @condition} taking the batch's parent keys through {@code $parentKeys}, run against the
 * database: each field reaches {@code actor_category_film_count}, a view counting each actor's films
 * per category, through a {@code condition:} hop, and its condition restricts the view by the batch's
 * keys. Every parent gets exactly its own counts, checked against the counts computed from
 * {@code film_actor} and {@code film_category} directly, in the round trips a batched child takes, and
 * the method is handed the batch's keys in the shape it declares.
 *
 * <p>The last test is the goal's evidence: the statement a batch runs is explained, and the scan of
 * {@code film_actor} beneath the view's aggregate visits the batch's actors' rows only, which a view
 * joined to the batch alone does not do.
 *
 * <p>The class reads a database it does not own, which other classes write {@code film_actor} rows
 * into at the same moment. So each test runs on a connection of its own held in one REPEATABLE READ
 * transaction ({@link #dsl}), rolled back when the test ends: the request and the counts it is
 * checked against read one snapshot.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class ParentKeysConditionTest {

    /** The test's own connection, in one REPEATABLE READ transaction that is rolled back when the test ends. */
    private org.jooq.CloseableDSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger QUERY_COUNT = new AtomicInteger();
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
                    QUERY_COUNT.incrementAndGet();
                    if (ctx.query() != null) {
                        STATEMENTS.add(ctx.dsl().renderInlined(ctx.query()));
                    }
                }
            }));
        dsl.connection(c -> {
            c.setAutoCommit(false);
            c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        });
        QUERY_COUNT.set(0);
        STATEMENTS.clear();
        ParentKeyConditionFixtures.RECEIVED.clear();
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

    /** A field's list of counts, as category to count. */
    private static Map<Integer, Integer> byCategory(Object counts) {
        return ((List<Map<String, Object>>) counts).stream().collect(Collectors.toMap(
            c -> (Integer) c.get("categoryId"), c -> (Integer) c.get("filmCount"), (a, b) -> a, TreeMap::new));
    }

    @Test
    void splitField_eachActorGetsItsOwnCounts_inOneBatchedStatement() {
        Map<String, Object> data = execute(
            "{ allActors { actorId categoryFilmCounts { categoryId filmCount } } }");
        assertThat(QUERY_COUNT.get()).as("the root and one batched statement").isEqualTo(2);
        var expected = countsFromTables();
        var actors = (List<Map<String, Object>>) data.get("allActors");
        assertThat(actors).isNotEmpty();
        for (var actor : actors) {
            var id = (Integer) actor.get("actorId");
            assertThat(byCategory(actor.get("categoryFilmCounts"))).as("actor %s", id)
                .isEqualTo(expected.getOrDefault(id, Map.of()));
        }
        // The method was called once, with every actor of the batch, as records of the key.
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst())
            .allSatisfy(key -> assertThat(key).isInstanceOf(Record1.class))
            .extracting(key -> ((Record1<Integer>) key).value1())
            .containsExactlyInAnyOrderElementsOf(actors.stream().map(a -> (Integer) a.get("actorId")).toList());
    }

    @Test
    void connection_pageAndTotalCount_areBothRestrictedToEachActor() {
        Map<String, Object> data = execute(
            "{ allActors { actorId categoryFilmCountsConnection(first: 1) "
                + "{ totalCount nodes { categoryId filmCount } } } }");
        assertThat(QUERY_COUNT.get()).as("the root, the page and the count").isEqualTo(3);
        var expected = countsFromTables();
        for (var actor : (List<Map<String, Object>>) data.get("allActors")) {
            var id = (Integer) actor.get("actorId");
            var own = expected.getOrDefault(id, Map.of());
            var connection = (Map<String, Object>) actor.get("categoryFilmCountsConnection");
            assertThat(connection.get("totalCount")).as("actor %s", id).isEqualTo(own.size());
            var nodes = (List<Map<String, Object>>) connection.get("nodes");
            if (own.isEmpty()) {
                assertThat(nodes).isEmpty();
            } else {
                var first = own.entrySet().iterator().next();
                assertThat(byCategory(nodes)).as("actor %s", id).containsExactly(first);
            }
        }
        // The page and the count each call the method, with the keys as rows.
        assertThat(ParentKeyConditionFixtures.RECEIVED).isNotEmpty()
            .allSatisfy(keys -> assertThat(keys).allSatisfy(key -> assertThat(key).isInstanceOf(Row1.class)));
    }

    @Test
    void underNestingType_eachActorGetsItsOwnCounts_takingTheActorRecords() {
        Map<String, Object> data = execute(
            "{ allActors { actorId categoryCounts { counts { categoryId filmCount } } } }");
        assertThat(QUERY_COUNT.get()).as("the root and one batched statement").isEqualTo(2);
        var expected = countsFromTables();
        for (var actor : (List<Map<String, Object>>) data.get("allActors")) {
            var id = (Integer) actor.get("actorId");
            var nested = (Map<String, Object>) actor.get("categoryCounts");
            assertThat(byCategory(nested.get("counts"))).as("actor %s", id)
                .isEqualTo(expected.getOrDefault(id, Map.of()));
        }
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst()).allSatisfy(key ->
            assertThat(key).isInstanceOf(no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.ActorRecord.class));
    }

    @Test
    void twoHops_eachFilmGetsItsCastsCounts_fromTheFilmKeys() {
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"1\", \"2\"]) { filmId castCategoryFilmCounts { actorId categoryId filmCount } } }");
        assertThat(QUERY_COUNT.get()).as("the root and one batched statement").isEqualTo(2);
        var expected = countsFromTables();
        var cast = new TreeMap<Integer, List<Integer>>();
        dsl.fetch("select film_id, actor_id from film_actor where film_id in (1, 2)")
            .forEach(r -> cast.computeIfAbsent(r.get(0, Integer.class), k -> new ArrayList<>())
                .add(r.get(1, Integer.class)));
        for (var film : (List<Map<String, Object>>) data.get("filmById")) {
            var id = (Integer) film.get("filmId");
            var rows = (List<Map<String, Object>>) film.get("castCategoryFilmCounts");
            var expectedRows = cast.get(id).stream().flatMap(actor -> expected.getOrDefault(actor, Map.of())
                .entrySet().stream().map(e -> List.of(actor, e.getKey(), e.getValue()))).toList();
            assertThat(rows).as("film %s", id)
                .extracting(r -> List.of((Integer) r.get("actorId"), (Integer) r.get("categoryId"),
                    (Integer) r.get("filmCount")))
                .containsExactlyInAnyOrderElementsOf(expectedRows);
        }
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst())
            .extracting(key -> ((Record1<Integer>) key).value1()).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void compositeKey_eachCastEntryGetsItsActorsCounts() {
        Map<String, Object> data = execute(
            "{ filmActorsByKey(key: [{filmId: 1, actorId: 2}, {filmId: 2, actorId: 3}]) "
                + "{ filmId actorId categoryFilmCounts { categoryId filmCount } } }");
        var expected = countsFromTables();
        for (var entry : (List<Map<String, Object>>) data.get("filmActorsByKey")) {
            var actor = (Integer) entry.get("actorId");
            assertThat(byCategory(entry.get("categoryFilmCounts"))).as("cast entry %s", entry)
                .isEqualTo(expected.getOrDefault(actor, Map.of()));
        }
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst())
            .extracting(key -> List.of(((Record2<Integer, Integer>) key).value1(),
                ((Record2<Integer, Integer>) key).value2()))
            .containsExactlyInAnyOrder(List.of(2, 1), List.of(3, 2));
    }

    /**
     * The statement a batch of two actors runs, explained as Postgres runs it: the scan of
     * {@code film_actor} the view's aggregate reads visits only those two actors' rows, the
     * qualifier the condition puts on the view's own column having been pushed into the view.
     * The batch is the cast of a film the test writes, PENELOPE and NICK, which no other class can
     * cast anyone else in: the counts are read under each of its actors. ED's seeded rows lie outside
     * the batch whatever else the table holds.
     */
    @Test
    void batchOfTwoActors_scansOnlyThoseActorsRowsBeneathTheView() throws Exception {
        int film = dsl.fetchValue("insert into film (title, language_id) values (?, 1) returning film_id",
            "PARENT-KEYS-" + java.util.UUID.randomUUID()) instanceof Number n ? n.intValue() : -1;
        dsl.execute("insert into film_actor (actor_id, film_id) values (1, ?), (2, ?)", film, film);
        var cast = dsl.fetch("select actor_id from film_actor where film_id = ?", film).getValues(0, Integer.class);
        assertThat(cast).as("the test's film's cast, the batch").containsExactlyInAnyOrder(1, 2);
        QUERY_COUNT.set(0);
        STATEMENTS.clear();
        execute("{ filmById(film_id: [\"" + film + "\"]) { actorsConnection(first: 10) "
            + "{ nodes { actorId categoryFilmCounts { categoryId } } } } }");
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        assertThat(ParentKeyConditionFixtures.RECEIVED.getFirst())
            .extracting(key -> ((Record1<Integer>) key).value1()).containsExactlyInAnyOrderElementsOf(cast);
        var statement = STATEMENTS.stream()
            .filter(sql -> sql.contains("actor_category_film_count")).findFirst().orElseThrow();
        var plan = new ObjectMapper().readTree(
            dsl.fetchValue("explain (analyze, format json) " + statement).toString());
        var visited = new ArrayList<Long>();
        scans(plan, "film_actor", visited);
        long batchRows = ((Number) dsl.fetchValue("select count(*) from film_actor where actor_id in ("
            + cast.stream().map(String::valueOf).collect(Collectors.joining(", ")) + ")")).longValue();
        long allRows = ((Number) dsl.fetchValue("select count(*) from film_actor")).longValue();
        assertThat(batchRows).as("the fixture tells the two plans apart").isLessThan(allRows);
        assertThat(visited).as("film_actor scans in %s", plan).isNotEmpty();
        assertThat(visited.stream().mapToLong(Long::longValue).sum())
            .as("rows of film_actor visited beneath the view, in %s", plan).isEqualTo(batchRows);
    }

    /** The actual rows every scan of {@code relation} in {@code node} produced, across its loops. */
    private static void scans(JsonNode node, String relation, List<Long> out) {
        if (node.isArray()) {
            node.forEach(child -> scans(child, relation, out));
            return;
        }
        if (!node.isObject()) {
            return;
        }
        if (relation.equals(node.path("Relation Name").asText(null))) {
            out.add(node.path("Actual Rows").asLong() * Math.max(1, node.path("Actual Loops").asLong()));
        }
        node.forEach(child -> scans(child, relation, out));
    }
}

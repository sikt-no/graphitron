package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionInput;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.NodeIdEncoder;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier proof for {@code @routine}: a real {@code RETURNS TABLE} function in the DB
 * backs GraphQL fields end-to-end. {@code Query.tilganger} proves the generated
 * {@code Routines.<method>(<bound args>)} call and the FROM-attach run and return rows, with IN
 * parameters bound from GraphQL arguments, and that selection narrowing projects only the columns
 * the query selected.
 *
 * <p>The remaining chain shapes are proven per field; each test's comment states what its
 * assertions pin down. A routine result carries no FK, so hops out of one join on the
 * name-matched target PK.
 * <ul>
 *   <li>{@code Actor.films}: correlated single-node child (inline multiset, mixed column/argument binding)</li>
 *   <li>{@code Query.recentFilmsForActor}: root routine-then-hops</li>
 *   <li>{@code Query.recentComedyFilmsForActor}: the same with a condition on its hop</li>
 *   <li>{@code Actor.recentFilms}: child routine-then-hops (lateral head, name-matched hop out)</li>
 *   <li>{@code Film.castFilms}: hops-then-routine (actor_id is a column of the junction the path stands on)</li>
 *   <li>{@code Film.castRecentFilms}: the sandwich (hops in, CROSS JOIN LATERAL, name-matched hop back out)</li>
 *   <li>{@code FilmDetailsCarrier.castRecentFilms}: the sandwich under a record a service handed over</li>
 *   <li>{@code Actor.filmsPicked} / {@code Actor.filmsRatedAny}: an array parameter filled inside the parent's query</li>
 *   <li>{@code Actor.filmRefs}: a row of the result holding one table-bound field</li>
 *   <li>{@code Actor.filmsSplit} / {@code Actor.recentFilmsSplit}: batched keyed re-query ({@code @splitQuery})</li>
 *   <li>{@code Actor.filmsConnection} / {@code Actor.filmsConnectionSplit} / {@code Actor.recentFilmsConnection}:
 *       child connections, each actor paging its own films in one batch statement, written with
 *       or without {@code @splitQuery}</li>
 * </ul>
 *
 * <p>The class reads the shared database, which it does not own: other classes may commit
 * {@code film_actor} rows and films of their own while it runs, a seeded actor cast in a seeded
 * film included. Every case over a cast therefore runs in one read-only REPEATABLE READ
 * snapshot ({@link #inSnapshot}) and holds each page exactly to what {@code film} and
 * {@code film_actor} hold in that snapshot ({@link #castOf}), and checks the seeded casts by name
 * besides, so a page that drops, repeats or misplaces a row still fails.
 */
@ExecutionTier
class RoutineFieldExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;
    static final AtomicInteger STATEMENTS = new AtomicInteger();

    /** Adds one to {@link #STATEMENTS} for every statement a context it is set on executes. */
    private static final org.jooq.ExecuteListenerProvider COUNTING = new org.jooq.impl.DefaultExecuteListenerProvider(
        new org.jooq.ExecuteListener() {
            @Override
            public void executeStart(org.jooq.ExecuteContext ctx) {
                STATEMENTS.incrementAndGet();
            }
        });

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        // Counts the statements a request runs, for the child connections' one batch statement.
        dsl.configuration().set(COUNTING);
        graphql = Graphitron.newGraphQL().build();
    }

    /** The films {@code init.sql} casts each seeded actor in, in {@code film_id} order. */
    private static final Map<String, List<Integer>> SEEDED_CASTS = Map.of(
        "PENELOPE", List.of(1, 2, 3), "NICK", List.of(1, 4), "ED", List.of(2, 5), "JOAN", List.of());

    /** The seeded films' lengths: 1 is 86, 2 is 48, 3 is 50, 4 is 117, 5 is 169. */
    private static final Map<Integer, Integer> SEEDED_LENGTHS = Map.of(1, 86, 2, 48, 3, 50, 4, 117, 5, 169);

    private static final List<String> ACTORS = List.of("PENELOPE", "NICK", "ED", "JOAN");

    /**
     * Runs {@code reads} in one snapshot of the shared database ({@link SakilaDatabase#inSnapshot}),
     * counting its statements into {@link #STATEMENTS} as the class's own context does. Every request
     * run on the context it is handed, and every {@link #castOf} read, sees the rows the first
     * statement saw, so a sibling's commit cannot fall between a page and the rows it is held to.
     */
    private static void inSnapshot(Consumer<DSLContext> reads) {
        SakilaDatabase.inSnapshot(snapshot -> {
            snapshot.configuration().set(COUNTING);
            reads.accept(snapshot);
        });
    }

    /**
     * What {@code films_for_actor} answers for the actor of that first name, read straight off
     * {@code film} and {@code film_actor} in the snapshot: the films the actor is cast in of at least
     * {@code minLength}, in {@code film_id} order.
     */
    private static List<Integer> castOf(DSLContext snapshot, String firstName, int minLength) {
        return snapshot.fetch("select f.film_id from film f"
                + " join film_actor fa on fa.film_id = f.film_id"
                + " join actor a on a.actor_id = fa.actor_id"
                + " where a.first_name = ? and f.length >= ? order by f.film_id", firstName, minLength)
            .getValues(0, Integer.class);
    }

    /** The column {@code column} of {@code film} for each of {@code filmIds}, in their order. */
    private static List<Object> filmColumn(DSLContext snapshot, List<?> filmIds, String column) {
        Map<?, ?> byId = snapshot.fetch("select film_id, " + column + " from film").intoMap(0, 1);
        return filmIds.stream().<Object>map(byId::get).toList();
    }

    /** The seeded cast of the actor among {@code films}, in the order {@code films} holds them. */
    private static List<Object> seeded(String firstName, List<?> films) {
        return films.stream().filter(f -> SEEDED_CASTS.get(firstName).contains(f)).map(Object.class::cast).toList();
    }

    /** The seeded cast of the actor of at least {@code minLength}, in {@code film_id} order. */
    private static List<Object> seededCast(String firstName, int minLength) {
        return SEEDED_CASTS.get(firstName).stream()
            .filter(id -> SEEDED_LENGTHS.get(id) >= minLength).map(Object.class::cast).toList();
    }

    /**
     * Holds an actor's list to the snapshot's cast of that length, exactly, and to the seeded cast by
     * name: every seeded film of that length, once each, in order.
     */
    private static void assertCast(DSLContext snapshot, String firstName, int minLength, List<?> actual) {
        assertThat(List.<Object>copyOf(actual)).as(firstName + "'s films of length >= " + minLength)
            .containsExactlyElementsOf(castOf(snapshot, firstName, minLength));
        assertThat(seeded(firstName, actual)).as(firstName + "'s seeded films of length >= " + minLength)
            .containsExactlyElementsOf(seededCast(firstName, minLength));
    }

    @Test
    void tableValuedRoutineReturnsRowsWithArgumentsBound() {
        var data = execute("""
            { tilganger(env: "prod", serviceId: "svc", feideId: "feide-123") {
                organisasjonskode
                rollekode
            } }
            """);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("tilganger");
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(r -> r.get("organisasjonskode")).containsExactly(184, 185);
        assertThat(rows).extracting(r -> r.get("rollekode")).containsExactly("admin", "user");
    }

    @Test
    void selectionNarrowingProjectsOnlySelectedColumn() {
        // The function body executes in full, but the wrapping SELECT projects only the routine-result
        // column the query selected. The unselected `rollekode` must not appear in the response map.
        var data = execute("""
            { tilganger(env: "prod", serviceId: "svc", feideId: "feide-123") {
                organisasjonskode
            } }
            """);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("tilganger");
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r).containsKey("organisasjonskode");
            assertThat(r).doesNotContainKey("rollekode");
        });
        assertThat(rows).extracting(r -> r.get("organisasjonskode")).containsExactly(184, 185);
    }

    @Test
    void correlatedChildRoutineReturnsPerParentRows() {
        // The child-positioned @routine (single-node chain, implicit head). pActorId is fed
        // from each parent Actor row's actor_id column, pMinLength from the GraphQL
        // argument, both named in argMapping. Seeded casts: PENELOPE(1) -> films 1,2,3; NICK(2) -> 1,4;
        // ED(3) -> 2,5; JOAN(4) is cast in nothing by the seed, so her correlated child is empty
        // rather than absent unless another class has cast her. With minLength: 0 every cast film
        // comes back, correlated per parent.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    films(minLength: 0) { filmId title }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            assertThat(actors).as("one row per actor in the snapshot")
                .hasSize(((Number) snapshot.fetchValue("select count(*) from actor")).intValue());
            for (var actor : ACTORS) {
                assertCast(snapshot, actor, 0, filmIdsOf(actors, actor));
                assertThat(actors).filteredOn(a -> actor.equals(a.get("firstName")))
                    .as(actor + "'s child is a list, empty or not, never absent")
                    .allSatisfy(a -> assertThat(a.get("films")).isNotNull());
            }
        });
    }

    @Test
    void correlatedChildRoutineBindsArgumentAlongsideColumn() {
        // The mixed call: pMinLength narrows inside the function body (film lengths: 1->86,
        // 2->48, 3->50, 4->117, 5->169), proving the argument-sourced Field binding reaches the
        // routine alongside the column-sourced correlation: PENELOPE's and ED's seeded film 2 (48)
        // is filtered out.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    films(minLength: 50) { filmId }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                assertCast(snapshot, actor, 50, filmIdsOf(actors, actor));
            }
            assertThat(seeded("PENELOPE", filmIdsOf(actors, "PENELOPE"))).containsExactly(1, 3);
            assertThat(seeded("ED", filmIdsOf(actors, "ED"))).containsExactly(5);
        });
    }

    @Test
    void correlatedChildRoutineBindsArgumentThroughDotPath() {
        // The same mixed call with pMinLength authored as a dot-path into a wrapper input. At a
        // correlated child position the descent roots on the field's own SelectedField, not the
        // ancestor fetcher's env, so this is the fork Actor.films' coverage cannot reach. Same
        // expected rows as correlatedChildRoutineBindsArgumentAlongsideColumn: reading the outer
        // input map instead of the nested value would bind null and drop the length filter.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    filmsNested(filter: { minLength: 50 }) { filmId }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                assertCast(snapshot, actor, 50, filmIdsOfField(actors, actor, "filmsNested"));
            }
        });
    }

    @Test
    void rootRoutineThenHopsChainJoinsOutOfRoutineResult() {
        // The root routine-then-hops chain. The routine narrows to PENELOPE(1)'s films of
        // length >= 50 (seeded films 1 and 3); the name-matched hop out of the routine result lands
        // on the film table, and `description` exists ONLY there (the routine result exposes just
        // film_id and title): a mis-keyed or missing hop cannot produce these values.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { recentFilmsForActor(actorId: 1, minLength: 50) {
                    filmId
                    title
                    description
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("recentFilmsForActor");
            // Exact order, not any-order: the chain terminates on the film catalog table, so the
            // ordinary primary-key fallback supplies ORDER BY film.film_id with no schema edit.
            var ids = films.stream().map(f -> f.get("filmId")).toList();
            assertCast(snapshot, "PENELOPE", 50, ids);
            assertThat(films).extracting(f -> f.get("description"))
                .containsExactlyElementsOf(filmColumn(snapshot, ids, "description"));
            assertThat(films).filteredOn(f -> List.of(1, 3).contains(f.get("filmId")))
                .extracting(f -> f.get("description"))
                .containsExactly("A Epic Drama", "A Quirky Comedy");
        });
    }

    @Test
    void aFilteredHopOutOfTheRoutineResultNarrowsTheRows() {
        // The same chain with a condition on its hop: of PENELOPE(1)'s seeded films 1 and 3, only
        // film 3 is described as a comedy, so the hop's filter keeps it alone. A filter dropped from
        // the hop would read both.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { recentComedyFilmsForActor(actorId: 1, minLength: 50) {
                    filmId
                    description
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("recentComedyFilmsForActor");
            var cast = castOf(snapshot, "PENELOPE", 50);
            var comedies = filmColumn(snapshot, cast, "description").stream()
                .map(d -> d != null && ((String) d).contains("Comedy")).toList();
            var expected = java.util.stream.IntStream.range(0, cast.size())
                .filter(comedies::get).mapToObj(cast::get).toList();
            assertThat(films).extracting(f -> f.get("filmId")).containsExactlyElementsOf(expected);
            assertThat(films).extracting(f -> (String) f.get("description"))
                .allSatisfy(d -> assertThat(d).contains("Comedy"));
            assertThat(seeded("PENELOPE", films.stream().map(f -> f.get("filmId")).toList()))
                .containsExactly(3);
        });
    }

    @Test
    void routineTerminusListOrdersByItsAuthoredDefaultOrder() {
        // The routine terminus has no primary key, so the authored @defaultOrder over the
        // function's own result columns is the whole ordering contract. Row order is behaviour,
        // and behaviour only closes at this tier: a dropped ORDER BY leaves the rows in whatever
        // order the function body produced them.
        var data = execute("""
            { tilganger(env: "prod", serviceId: "svc", feideId: "feide-123") {
                organisasjonskode
                rollekode
            } }
            """);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("tilganger");
        assertThat(rows).extracting(r -> r.get("organisasjonskode")).containsExactly(184, 185);
    }

    @Test
    void developerConditionFiltersTheRoutineResult() {
        // @condition on a routine-backed field: the predicate lands in the WHERE of the same
        // statement whose FROM is the function call. The unfiltered sibling returns both roles.
        var data = execute("""
            { tilgangerAdmin(env: "prod", serviceId: "svc", feideId: "feide-123") {
                organisasjonskode
                rollekode
            } }
            """);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("tilgangerAdmin");
        assertThat(rows).extracting(r -> r.get("rollekode")).containsExactly("admin");
    }

    /**
     * The acceptance case for leaf-grain spending: one input object holds what the call spends and
     * what filters what the call returns, and the surviving leaf narrows the rows.
     *
     * <p>Asserted as the same call with and without the filter, because the failure this closes is
     * a row-level one. A client supplying a filter and receiving rows it named is not visible in
     * emitted text: a predicate that classifies and renders and still fails to reach the statement
     * satisfies every pipeline-tier assertion about it. Only the row count says whether it
     * excluded anything.
     */
    @Test
    void aSurvivingInputLeafNarrowsTheRoutineResult() {
        String unfiltered = """
            { actorFilmsFiltered(filter: {actorRef: "%s", minLength: 1}) { filmId title } }
            """.formatted(NodeIdEncoder.encode("ActorNode", 1));
        String filtered = """
            { actorFilmsFiltered(filter: {actorRef: "%s", minLength: 1, title: "ADAPTATION HOLES"}) {
                filmId title
              } }
            """.formatted(NodeIdEncoder.encode("ActorNode", 1));

        inSnapshot(snapshot -> {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> all =
                (List<Map<String, Object>>) executeOn(snapshot, unfiltered).get("actorFilmsFiltered");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> narrowed =
                (List<Map<String, Object>>) executeOn(snapshot, filtered).get("actorFilmsFiltered");

            var cast = castOf(snapshot, "PENELOPE", 1);
            var titles = filmColumn(snapshot, cast, "title");
            assertThat(all).extracting(f -> f.get("filmId"))
                .as("the spent leaves alone bound the call: every film of actor 1")
                .containsExactlyElementsOf(cast);
            assertThat(all).extracting(f -> f.get("title")).containsExactlyElementsOf(titles);
            assertThat(seeded("PENELOPE", all.stream().map(f -> f.get("filmId")).toList()))
                .containsExactly(1, 2, 3);
            assertThat(narrowed).extracting(f -> f.get("title"))
                .as("and the surviving leaf reaches the WHERE clause, excluding the others")
                .containsExactlyElementsOf(titles.stream().filter("ADAPTATION HOLES"::equals).toList())
                .contains("ADAPTATION HOLES");
            assertThat(narrowed.size()).as("the filter excluded the seeded films 1 and 2 at least")
                .isLessThanOrEqualTo(all.size() - 2);
        });
    }

    @Test
    void routineTerminusConnectionPagesAndCountsOverTheFunctionCall() {
        // Keyset pagination with the function in the FROM. The cursor columns are the authored
        // @defaultOrder over the function's own result columns; totalCount counts the function
        // call, so it sees both rows while the page carries one.
        var first = execute("""
            { tilgangerConnection(env: "prod", serviceId: "svc", feideId: "feide-123", first: 1) {
                totalCount
                pageInfo { hasNextPage endCursor }
                nodes { organisasjonskode rollekode }
              } }
            """);
        @SuppressWarnings("unchecked")
        Map<String, Object> conn = (Map<String, Object>) first.get("tilgangerConnection");
        assertThat(conn).containsEntry("totalCount", 2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> page1 = (List<Map<String, Object>>) conn.get("nodes");
        assertThat(page1).extracting(r -> r.get("organisasjonskode")).containsExactly(184);
        @SuppressWarnings("unchecked")
        Map<String, Object> pageInfo = (Map<String, Object>) conn.get("pageInfo");
        assertThat(pageInfo).containsEntry("hasNextPage", true);

        // The second page proves the seek predicate composed against the function's own columns
        // rather than being dropped: a dropped seek returns the first row again.
        var second = execute("""
            { tilgangerConnection(env: "prod", serviceId: "svc", feideId: "feide-123",
                                  first: 1, after: "%s") {
                nodes { organisasjonskode rollekode }
              } }
            """.formatted(pageInfo.get("endCursor")));
        @SuppressWarnings("unchecked")
        Map<String, Object> conn2 = (Map<String, Object>) second.get("tilgangerConnection");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> page2 = (List<Map<String, Object>>) conn2.get("nodes");
        assertThat(page2).extracting(r -> r.get("organisasjonskode")).containsExactly(185);
    }

    @Test
    void catalogTerminusConnectionCountsTheJoinedChainNotTheTerminusAlone() {
        // The count source for a chain with hops is the joined table expression. Counting the
        // terminus alone would count every film in the catalog, so this number is the assertion:
        // PENELOPE(1)'s films of length >= 50 in the snapshot, two of them seeded, against a film
        // table that holds at least the seeded five.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { recentFilmsForActorConnection(actorId: 1, minLength: 50, first: 1) {
                    totalCount
                    nodes { filmId description }
                  } }
                """);
            @SuppressWarnings("unchecked")
            Map<String, Object> conn = (Map<String, Object>) data.get("recentFilmsForActorConnection");
            var cast = castOf(snapshot, "PENELOPE", 50);
            assertThat(conn).containsEntry("totalCount", cast.size());
            assertThat((Integer) conn.get("totalCount"))
                .as("the joined chain, not the film table")
                .isLessThan(snapshot.fetchCount(snapshot.selectFrom("film")));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> nodes = (List<Map<String, Object>>) conn.get("nodes");
            assertThat(nodes).extracting(r -> r.get("filmId")).containsExactly(1);
            assertThat(nodes).extracting(r -> r.get("description")).containsExactly("A Epic Drama");
        });
    }

    @Test
    void orderByArgumentSortsTheRoutineResultBothWays() {
        // The argument order resolves against the terminus (the function result) and reverses
        // on direction, which is what proves the emitted helper drives the statement's ORDER BY
        // rather than the authored @defaultOrder falling through.
        var ascending = execute("""
            { tilgangerSortert(env: "prod", serviceId: "svc", feideId: "feide-123",
                               sort: {field: ROLLEKODE, direction: ASC}) {
                rollekode
            } }
            """);
        var descending = execute("""
            { tilgangerSortert(env: "prod", serviceId: "svc", feideId: "feide-123",
                               sort: {field: ROLLEKODE, direction: DESC}) {
                rollekode
            } }
            """);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> asc = (List<Map<String, Object>>) ascending.get("tilgangerSortert");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> desc = (List<Map<String, Object>>) descending.get("tilgangerSortert");
        assertThat(asc).extracting(r -> r.get("rollekode")).containsExactly("admin", "user");
        assertThat(desc).extracting(r -> r.get("rollekode")).containsExactly("user", "admin");
    }

    @Test
    void childRoutineThenHopsChainJoinsOutOfRoutineResultPerParent() {
        // Routine-then-hops at a child position: the lateral routine call heads each
        // actor's chain (correlated on that row's actor_id) and the name-matched hop lands on
        // the film table. `description` exists only there, so a mis-keyed hop cannot pass;
        // per-parent narrowing proves the correlation reaches the lateral call.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    recentFilms(minLength: 50) { filmId description }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                var ids = fieldOf(actors, actor, "recentFilms", "filmId");
                assertCast(snapshot, actor, 50, ids);
                assertThat(fieldOf(actors, actor, "recentFilms", "description")).as(actor)
                    .containsExactlyElementsOf(filmColumn(snapshot, ids, "description"));
            }
        });
    }

    @Test
    void anInferredHopOutOfTheRoutineResultReadsAsTheWrittenOne() {
        // The routine ends the path and Film is a @table type, so the step from the routine's
        // result to film is inferred, keyed by name as the written {table: "film"} is: the same
        // rows as recentFilmsForActor and recentFilms, description included, which only film has.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { recentFilmsForActorInferred(actorId: 1, minLength: 50) { filmId description }
                  written: recentFilmsForActor(actorId: 1, minLength: 50) { filmId description }
                  allActors { firstName
                    recentFilmsInferred(minLength: 50) { filmId description }
                    recentFilms(minLength: 50) { filmId description } } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films =
                (List<Map<String, Object>>) data.get("recentFilmsForActorInferred");
            assertThat(films).isEqualTo(data.get("written"));
            var ids = films.stream().map(f -> f.get("filmId")).toList();
            assertCast(snapshot, "PENELOPE", 50, ids);
            assertThat(films).extracting(f -> f.get("description"))
                .containsExactlyElementsOf(filmColumn(snapshot, ids, "description"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                assertThat(fieldOf(actors, actor, "recentFilmsInferred", "filmId")).as(actor)
                    .isEqualTo(fieldOf(actors, actor, "recentFilms", "filmId"));
                assertThat(fieldOf(actors, actor, "recentFilmsInferred", "description")).as(actor)
                    .isEqualTo(fieldOf(actors, actor, "recentFilms", "description"));
                assertCast(snapshot, actor, 50, fieldOf(actors, actor, "recentFilmsInferred", "filmId"));
            }
        });
    }

    @Test
    void childHopsThenRoutineChainBindsColumnMappingAgainstPreviousNode() {
        // Hops-then-routine: the FK hop reaches the film_actor junction first, so
        // pActorId is fed from film_actor.actor_id (the previous node), NOT the implicit head.
        // For film 1 the seeded cast is PENELOPE(1) and NICK(2): films_for_actor(1, 50) -> {1, 3},
        // films_for_actor(2, 50) -> {1, 4}; the multiset concatenates per junction row and
        // @defaultOrder(film_id) sorts the merged set. A head-bound pActorId (film_id = 1 for
        // every junction row) would instead repeat PENELOPE's set once per cast member.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { films {
                    filmId
                    castFilms(minLength: 50) { filmId }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");
            for (int film = 1; film <= 5; film++) {
                assertThat(nestedOf(films, film, "castFilms", "filmId")).as("film " + film)
                    .containsExactlyElementsOf(castFilmsOf(snapshot, film, 50));
            }
            assertThat(nestedOf(films, 1, "castFilms", "filmId")).containsSubsequence(1, 1, 3, 4);
            assertThat(nestedOf(films, 5, "castFilms", "filmId")).containsSubsequence(5); // seeded cast: ED
        });
    }

    @Test
    void childSandwichChainJoinsBackOutToCatalogTerminus() {
        // The sandwich: film -> film_actor (FK hop), CROSS JOIN LATERAL
        // films_for_actor(fa.actor_id, 50), name-matched hop back onto film. The projected
        // `description` exists only on the film table, proving the tail hop out of the routine
        // result; the row multiset mirrors castFilms' merged cast sets.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { films {
                    filmId
                    castRecentFilms(minLength: 50) { filmId description }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("films");
            for (int film = 1; film <= 5; film++) {
                var expected = castFilmsOf(snapshot, film, 50);
                assertThat(nestedOf(films, film, "castRecentFilms", "filmId")).as("film " + film)
                    .containsExactlyElementsOf(expected);
                assertThat(nestedOf(films, film, "castRecentFilms", "description")).as("film " + film)
                    .containsExactlyElementsOf(filmColumn(snapshot, expected, "description"));
            }
            assertThat(nestedOf(films, 1, "castRecentFilms", "description")).containsSubsequence(
                "A Epic Drama", "A Epic Drama", "A Quirky Comedy", "A Classic Romance");
        });
    }

    @Test
    void aRoutineStepUnderAHandedRecordReadsOffTheRecordsRow() {
        // The service hands over the films as records holding their columns; each one's chain is read in a
        // query keyed on it, so the two films answer their own casts.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { filmDetailsBatch(ids: [2, 1]) {
                    filmId
                    castRecentFilms(minLength: 50) { filmId description }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> films = (List<Map<String, Object>>) data.get("filmDetailsBatch");
            assertThat(films).hasSize(2);
            for (int film : List.of(1, 2)) {
                var expected = castFilmsOf(snapshot, film, 50);
                assertThat(expected).isNotEmpty();
                assertThat(nestedOf(films, film, "castRecentFilms", "filmId")).as("film " + film)
                    .containsExactlyElementsOf(expected);
                assertThat(nestedOf(films, film, "castRecentFilms", "description")).as("film " + film)
                    .containsExactlyElementsOf(filmColumn(snapshot, expected, "description"));
            }
        });
    }

    @Test
    void aListFillsARoutinesArrayParameterInsideTheParentsQuery() {
        // Neither call reads the actor's row, so every actor answers the same films; an empty list of
        // ids is an empty array, which names no film.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    picked: filmsPicked(ids: [4, 1]) { filmId }
                    none: filmsPicked(ids: []) { filmId }
                    rated: filmsRatedAny(ratings: [PG, PG_13]) { filmId }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            var rated = snapshot.fetch("select film_id from film where rating::text in ('PG', 'PG-13') order by film_id")
                .getValues(0, Integer.class);
            assertThat(rated).isNotEmpty();
            for (var actor : ACTORS) {
                assertThat(filmIdsOfField(actors, actor, "picked")).as(actor).containsExactly(1, 4);
                assertThat(filmIdsOfField(actors, actor, "none")).as(actor).isEmpty();
                assertThat(filmIdsOfField(actors, actor, "rated")).as(actor).containsExactlyElementsOf(rated);
            }
        });
    }

    @Test
    void aRoutineRowHoldingOneTableFieldReachesItsFilm() {
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, "{ allActors { firstName filmRefs(minLength: 60) { film { filmId } } } }");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                @SuppressWarnings("unchecked")
                var ids = actors.stream().filter(a -> actor.equals(a.get("firstName")))
                    .flatMap(a -> ((List<Map<String, Map<String, Object>>>) a.get("filmRefs")).stream())
                    .map(ref -> ref.get("film").get("filmId")).toList();
                assertCast(snapshot, actor, 60, ids);
            }
        });
    }

    /**
     * What {@code castFilms(minLength)} answers for a film, read straight off the snapshot: for each
     * {@code film_actor} row of the film, that actor's films of at least {@code minLength}, merged in
     * {@code film_id} order.
     */
    private static List<Integer> castFilmsOf(DSLContext snapshot, int filmId, int minLength) {
        return snapshot.fetch("select f.film_id from film_actor fa"
                + " join film_actor cast_of on cast_of.actor_id = fa.actor_id"
                + " join film f on f.film_id = cast_of.film_id"
                + " where fa.film_id = ? and f.length >= ? order by f.film_id", filmId, minLength)
            .getValues(0, Integer.class);
    }

    @Test
    void splitRoutineChildBatchesByBoundColumns() {
        // Batched form: filmsSplit rides the DataLoader keyed re-query. The batch key IS
        // the routine's column-bound input (actor_id), lifted into the parentInput VALUES table;
        // the CROSS JOIN LATERAL call reads it off parentInput with no correlation JOIN. The
        // per-parent scatter (by __idx__) must reproduce exactly the inline form's rows.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    filmsSplit(minLength: 50) { filmId }
                    films(minLength: 50) { filmId }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                assertThat(fieldOf(actors, actor, "filmsSplit", "filmId")).as(actor)
                    .isEqualTo(fieldOf(actors, actor, "films", "filmId"));
                assertCast(snapshot, actor, 50, fieldOf(actors, actor, "filmsSplit", "filmId"));
            }
        });
    }

    @Test
    void splitRoutineThenHopsChainJoinsOutInsideBatchQuery() {
        // Batched routine-then-hops: the name-matched hop out of the routine result runs
        // inside the batch query, after the lateral. `description` exists only on film, so a
        // mis-keyed hop cannot pass; per-parent scatter proves the batch key correlation.
        inSnapshot(snapshot -> {
            var data = executeOn(snapshot, """
                { allActors {
                    firstName
                    recentFilmsSplit(minLength: 50) { filmId description }
                } }
                """);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actors = (List<Map<String, Object>>) data.get("allActors");
            for (var actor : ACTORS) {
                var ids = fieldOf(actors, actor, "recentFilmsSplit", "filmId");
                assertCast(snapshot, actor, 50, ids);
                assertThat(fieldOf(actors, actor, "recentFilmsSplit", "description")).as(actor)
                    .containsExactlyElementsOf(filmColumn(snapshot, ids, "description"));
            }
        });
    }

    @Test
    void childRoutineConnectionPagesEachActorInOneBatchStatement() {
        // Each actor pages its own films, an actor cast in nothing having an empty page counting 0:
        // the root read and one batch statement for every actor's page. A selection of totalCount
        // alone reads no page, so it runs the root read and the grouped count instead.
        inSnapshot(snapshot -> {
            var casts = new java.util.HashMap<String, List<Integer>>();
            for (var actor : ACTORS) {
                casts.put(actor, castOf(snapshot, actor, 50));
            }
            STATEMENTS.set(0);
            var actors = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmsConnection(minLength: 50, first: 1) { pageInfo { hasNextPage } nodes { filmId } }
                } }
                """));
            assertThat(STATEMENTS.get()).as("the root read and one batch page statement").isEqualTo(2);
            for (var actor : ACTORS) {
                var cast = casts.get(actor);
                assertThat(pageOf(actors, actor, "filmsConnection", "filmId")).as(actor)
                    .containsExactlyElementsOf(cast.stream().limit(1).toList());
                assertThat(hasNextPage(actors, actor, "filmsConnection")).as(actor).isEqualTo(cast.size() > 1);
            }
            // The seeded heads: PENELOPE's and NICK's film 1, ED's film 5 and more of PENELOPE's after it.
            assertThat(pageOf(actors, "PENELOPE", "filmsConnection", "filmId")).containsExactly(1);
            assertThat(pageOf(actors, "NICK", "filmsConnection", "filmId")).containsExactly(1);
            assertThat(hasNextPage(actors, "PENELOPE", "filmsConnection")).isTrue();

            STATEMENTS.set(0);
            var counted = actorsOf(executeOn(snapshot, """
                { allActors { firstName filmsConnection(minLength: 50, first: 1) { totalCount } } }
                """));
            assertThat(STATEMENTS.get()).as("the root read and one count statement, no page statement").isEqualTo(2);
            for (var actor : ACTORS) {
                assertThat(totalCount(counted, actor, "filmsConnection")).as(actor).isEqualTo(casts.get(actor).size());
            }
        });
    }

    @Test
    void childRoutineConnectionCursorPagesEveryActorForward() {
        // The cursor PENELOPE's first page ends on, her seeded film 1, seeks every actor's page past
        // it: each actor's films after film 1, PENELOPE's seeded film 3 among them.
        inSnapshot(snapshot -> {
            var first = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmsConnection(minLength: 50, first: 1) { pageInfo { endCursor } nodes { filmId } }
                } }
                """));
            assertThat(pageOf(first, "PENELOPE", "filmsConnection", "filmId")).containsExactly(1);
            @SuppressWarnings("unchecked")
            String cursor = (String) ((Map<String, Object>) connectionOf(first, "PENELOPE", "filmsConnection")
                .get("pageInfo")).get("endCursor");
            var next = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmsConnection(minLength: 50, first: 5, after: "%s") { pageInfo { hasNextPage } nodes { filmId } }
                } }
                """.formatted(cursor)));
            for (var actor : ACTORS) {
                var after = castOf(snapshot, actor, 50).stream().filter(id -> id > 1).toList();
                assertThat(pageOf(next, actor, "filmsConnection", "filmId")).as(actor)
                    .containsExactlyElementsOf(after.stream().limit(5).toList());
                assertThat(hasNextPage(next, actor, "filmsConnection")).as(actor).isEqualTo(after.size() > 5);
            }
            assertThat(seeded("PENELOPE", pageOf(next, "PENELOPE", "filmsConnection", "filmId"))).containsExactly(3);
            assertThat(seeded("NICK", pageOf(next, "NICK", "filmsConnection", "filmId"))).containsExactly(4);
            assertThat(seeded("ED", pageOf(next, "ED", "filmsConnection", "filmId"))).containsExactly(5);
        });
    }

    @Test
    void childRoutineConnectionOrderArgumentAndFilterNarrowThePage() {
        inSnapshot(snapshot -> {
            // The order argument orders the page before first: 1 cuts it, and totalCount ignores
            // the cut: each actor's top page is the head of the whole page, both counting all of it.
            var descending = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    top: filmsConnection(minLength: 0, first: 1, orderBy: {field: FILM_ID, direction: DESC}) {
                      totalCount nodes { filmId } }
                    all: filmsConnection(minLength: 0, first: 100, orderBy: {field: FILM_ID, direction: DESC}) {
                      totalCount nodes { filmId } }
                } }
                """));
            for (var actor : ACTORS) {
                var cast = castOf(snapshot, actor, 0).stream().sorted(Comparator.reverseOrder()).toList();
                var all = pageOf(descending, actor, "all", "filmId");
                assertThat(all).as(actor).containsExactlyElementsOf(cast);
                assertThat(totalCount(descending, actor, "all")).as(actor).isEqualTo(cast.size());
                assertThat(pageOf(descending, actor, "top", "filmId")).as(actor)
                    .isEqualTo(cast.isEmpty() ? List.of() : List.of(cast.get(0)));
                assertThat(totalCount(descending, actor, "top")).as(actor).isEqualTo(cast.size());
            }
            assertThat(seeded("PENELOPE", pageOf(descending, "PENELOPE", "all", "filmId"))).containsExactly(3, 2, 1);
            assertThat(seeded("NICK", pageOf(descending, "NICK", "all", "filmId"))).containsExactly(4, 1);
            assertThat(seeded("ED", pageOf(descending, "ED", "all", "filmId"))).containsExactly(5, 2);

            // The filter's column narrows the page and the count alike.
            var byTitle = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmsConnection(minLength: 50, filter: {title: "ADAPTATION HOLES"}) { totalCount nodes { filmId } }
                } }
                """));
            for (var actor : ACTORS) {
                var cast = castOf(snapshot, actor, 50);
                var titles = filmColumn(snapshot, cast, "title");
                var expected = java.util.stream.IntStream.range(0, cast.size())
                    .filter(i -> "ADAPTATION HOLES".equals(titles.get(i))).mapToObj(cast::get).toList();
                assertThat(pageOf(byTitle, actor, "filmsConnection", "filmId")).as(actor)
                    .containsExactlyElementsOf(expected);
                assertThat(totalCount(byTitle, actor, "filmsConnection")).as(actor).isEqualTo(expected.size());
            }
            assertThat(seeded("PENELOPE", pageOf(byTitle, "PENELOPE", "filmsConnection", "filmId"))).containsExactly(3);
            assertThat(seeded("NICK", pageOf(byTitle, "NICK", "filmsConnection", "filmId"))).isEmpty();

            // So does its @condition: AFFAIR PREJUDICE, film 4, is NICK's alone among the seed.
            var byCondition = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmsConnection(minLength: 50, filter: {titleStartsWith: "AF"}) { totalCount nodes { filmId } }
                } }
                """));
            for (var actor : ACTORS) {
                var cast = castOf(snapshot, actor, 50);
                var titles = filmColumn(snapshot, cast, "title");
                var expected = java.util.stream.IntStream.range(0, cast.size())
                    .filter(i -> ((String) titles.get(i)).startsWith("AF")).mapToObj(cast::get).toList();
                assertThat(pageOf(byCondition, actor, "filmsConnection", "filmId")).as(actor)
                    .containsExactlyElementsOf(expected);
                assertThat(totalCount(byCondition, actor, "filmsConnection")).as(actor).isEqualTo(expected.size());
            }
            assertThat(seeded("NICK", pageOf(byCondition, "NICK", "filmsConnection", "filmId"))).containsExactly(4);
            assertThat(seeded("PENELOPE", pageOf(byCondition, "PENELOPE", "filmsConnection", "filmId"))).isEmpty();
        });
    }

    @Test
    void theSplitAndUnsplitSpellingsAnswerTheSamePages() {
        inSnapshot(snapshot -> {
            var data = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    unsplit: filmsConnection(minLength: 0, first: 2, orderBy: {field: TITLE, direction: DESC}) {
                      totalCount nodes { filmId title } }
                    split: filmsConnectionSplit(minLength: 0, first: 2, sort: {field: TITLE, direction: DESC}) {
                      totalCount nodes { filmId title } }
                } }
                """));
            for (String actor : ACTORS) {
                assertThat(pageOf(data, actor, "split", "filmId")).as(actor)
                    .isEqualTo(pageOf(data, actor, "unsplit", "filmId"));
                assertThat(totalCount(data, actor, "split")).as(actor)
                    .isEqualTo(totalCount(data, actor, "unsplit"));
                var cast = castOf(snapshot, actor, 0);
                assertThat(totalCount(data, actor, "split")).as(actor).isEqualTo(cast.size());
                var titles = filmColumn(snapshot, cast, "title").stream().map(String.class::cast)
                    .sorted(Comparator.reverseOrder()).limit(2).toList();
                assertThat(pageOf(data, actor, "split", "title")).as(actor + ": the two last titles")
                    .containsExactlyElementsOf(titles);
            }
        });
    }

    @Test
    void childRoutineThenHopConnectionCountsTheJoinedChain() {
        // The hop lands on film, so the page is ordered by film's key and description, a column
        // only film has, is returned; totalCount counts the joined chain, not the film table.
        inSnapshot(snapshot -> {
            var actors = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    recentFilmsConnection(minLength: 50, first: 1) { totalCount nodes { filmId description } }
                } }
                """));
            for (var actor : ACTORS) {
                var cast = castOf(snapshot, actor, 50);
                var head = cast.stream().limit(1).toList();
                assertThat(pageOf(actors, actor, "recentFilmsConnection", "filmId")).as(actor)
                    .containsExactlyElementsOf(head);
                assertThat(pageOf(actors, actor, "recentFilmsConnection", "description")).as(actor)
                    .containsExactlyElementsOf(filmColumn(snapshot, head, "description"));
                assertThat(totalCount(actors, actor, "recentFilmsConnection")).as(actor).isEqualTo(cast.size());
            }
            assertThat(pageOf(actors, "PENELOPE", "recentFilmsConnection", "description"))
                .containsExactly("A Epic Drama");
        });
    }

    @Test
    void aTableFieldUnderAChildRoutineResultReadsTheSameInBothSpellings() {
        // ActorFilmCard is bound to no table; its film field reaches film from the function's row by
        // film_id. A child @routine is a step of the path, split or not, so the inline list and the
        // @splitQuery twin answer the same cards, and the title is film's own column.
        inSnapshot(snapshot -> {
            var actors = actorsOf(executeOn(snapshot, """
                { allActors { firstName
                    filmCards(minLength: 50) { filmId film { title } }
                    filmCardsSplit(minLength: 50) { filmId film { title } }
                } }
                """));
            for (String actor : ACTORS) {
                assertThat(fieldOf(actors, actor, "filmCardsSplit", "film")).as(actor)
                    .isEqualTo(fieldOf(actors, actor, "filmCards", "film"));
                var ids = fieldOf(actors, actor, "filmCardsSplit", "filmId");
                assertThat(fieldOf(actors, actor, "filmCards", "filmId")).as(actor).isEqualTo(ids);
                assertCast(snapshot, actor, 50, ids);
                assertThat(fieldOf(actors, actor, "filmCardsSplit", "film")).as(actor)
                    .containsExactlyElementsOf(filmColumn(snapshot, ids, "title").stream()
                        .map(t -> Map.of("title", t)).toList());
            }
            assertThat(fieldOf(actors, "PENELOPE", "filmCardsSplit", "film"))
                .contains(Map.of("title", "ACADEMY DINOSAUR"), Map.of("title", "ADAPTATION HOLES"));
        });
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> actorsOf(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("allActors");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> connectionOf(List<Map<String, Object>> actors, String firstName,
            String field) {
        return actors.stream()
            .filter(a -> firstName.equals(a.get("firstName")))
            .map(a -> (Map<String, Object>) a.get(field))
            .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> pageOf(List<Map<String, Object>> actors, String firstName, String field,
            String column) {
        return ((List<Map<String, Object>>) connectionOf(actors, firstName, field).get("nodes")).stream()
            .map(n -> n.get(column))
            .toList();
    }

    private static Object totalCount(List<Map<String, Object>> actors, String firstName, String field) {
        return connectionOf(actors, firstName, field).get("totalCount");
    }

    @SuppressWarnings("unchecked")
    private static boolean hasNextPage(List<Map<String, Object>> actors, String firstName, String field) {
        return (Boolean) ((Map<String, Object>) connectionOf(actors, firstName, field).get("pageInfo"))
            .get("hasNextPage");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> fieldOf(List<Map<String, Object>> actors, String firstName,
            String listField, String column) {
        return actors.stream()
            .filter(a -> firstName.equals(a.get("firstName")))
            .flatMap(a -> ((List<Map<String, Object>>) a.get(listField)).stream())
            .map(f -> f.get(column))
            .toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> nestedOf(List<Map<String, Object>> films, int filmId,
            String listField, String column) {
        return films.stream()
            .filter(f -> Integer.valueOf(filmId).equals(f.get("filmId")))
            .flatMap(f -> ((List<Map<String, Object>>) f.get(listField)).stream())
            .map(r -> r.get(column))
            .toList();
    }

    private static List<Integer> filmIdsOf(List<Map<String, Object>> actors, String firstName) {
        return filmIdsOfField(actors, firstName, "films");
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> filmIdsOfField(List<Map<String, Object>> actors, String firstName,
            String fieldName) {
        return actors.stream()
            .filter(a -> firstName.equals(a.get("firstName")))
            .flatMap(a -> ((List<Map<String, Object>>) a.get(fieldName)).stream())
            .map(f -> (Integer) f.get("filmId"))
            .toList();
    }

    private Map<String, Object> execute(String query) {
        return executeOn(dsl, query);
    }

    /** {@link #execute} on a context other than the class's own. */
    private Map<String, Object> executeOn(DSLContext context, String query) {
        ExecutionInput input = Graphitron.newExecutionInput(context, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }
}

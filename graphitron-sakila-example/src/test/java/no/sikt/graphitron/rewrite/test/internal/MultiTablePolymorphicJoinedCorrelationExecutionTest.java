package no.sikt.graphitron.rewrite.test.internal;

import no.sikt.graphitron.rewrite.test.EachTestRolledBack;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage (multi-hop FK chains and condition correlation) for
 * {@code @referenceFor} on a <em>multi-table</em> polymorphic child field: the
 * {@link no.sikt.graphitron.rewrite.model.ParticipantCorrelation.JoinedCorrelation} arm the classifier
 * lowers a richer-than-single-hop route to, emitted by {@code MultiTablePolymorphicEmitter} in all
 * three cardinality forms.
 *
 * <p>Fixtures ({@code schema.graphqls}), all on the {@code Film} parent:
 *
 * <ul>
 *   <li><b>Multi-hop.</b> {@code Film.firstMemberViaJunction} (single),
 *       {@code Film.membersViaJunction} (list) and {@code Film.membersViaJunctionConnection}
 *       (connection) return {@code FilmCastMember}. Its {@code ActorMember} participant (backed by
 *       {@code actor}) states the two-hop route {@code film -> film_actor -> actor} with
 *       {@code @referenceFor}; the emitter bridges the {@code film_actor} junction back toward the
 *       parent and value-binds hop-0 ({@code film_actor.film_id}) to the parent {@code film_id}. The
 *       {@code FilmInventory} participant ({@code inventory}) keeps the field multi-table via
 *       auto-discovery ({@code inventory.film_id -> film}).</li>
 *   <li><b>Condition.</b> {@code Film.firstByCondition} (single) and
 *       {@code Film.castByCondition} (list) return {@code FilmCondRef}. Its {@code ActorCondMember}
 *       participant states a {@code {condition:}} route ({@code filmActorsViaCondition}, an
 *       {@code EXISTS} over {@code film_actor}); the emitter joins the parent {@code film} table
 *       aliased and applies the two-arg condition between the parent alias and the actor alias,
 *       binding the parent {@code film_id}. {@code InvCondMember} auto-discovers its FK.</li>
 * </ul>
 *
 * <p>The films are the class's own, written in {@code @BeforeAll} on a context whose writes no other
 * connection sees ({@link SakilaDatabase#rolledBackDsl}): other classes may commit cast and inventory
 * rows of their own into the seeded films while this one runs, but none can reach a film it cannot
 * see. {@link #castFilm} has PENELOPE(1) and NICK(2) in its cast and one inventory row, so it
 * exercises both participants and multi-row fan-out; {@link #soloFilm} has NICK alone and no
 * inventory, a deterministic single-branch (single-cardinality) case where only the actor
 * participant matches.
 */
@ExecutionTier
@ExtendWith(EachTestRolledBack.class)
class MultiTablePolymorphicJoinedCorrelationExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    /** A film cast with PENELOPE and NICK, holding one inventory row, {@link #castFilmInventory}. */
    static String castFilm;
    static int castFilmInventory;
    /** A film cast with NICK alone, holding no inventory. */
    static String soloFilm;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.rolledBackDsl();
        castFilm = String.valueOf(film("cast"));
        soloFilm = String.valueOf(film("solo"));
        dsl.execute("insert into film_actor (actor_id, film_id) values (1, ?), (2, ?), (2, ?)",
            Integer.valueOf(castFilm), Integer.valueOf(castFilm), Integer.valueOf(soloFilm));
        // init.sql seeds inventory under explicit ids and leaves the sequence behind them, so the
        // row takes a key the class chose: its own film's id, offset far past the ids the sequence hands out.
        castFilmInventory = 900_000 + Integer.parseInt(castFilm);
        dsl.execute("insert into inventory (inventory_id, film_id, store_id) values (?, ?, 1)",
            castFilmInventory, Integer.valueOf(castFilm));

        graphql = Graphitron.newGraphQL().build();
    }

    private static int film(String name) {
        return ((Number) dsl.fetchValue("insert into film (title, language_id) values (?, 1) returning film_id",
            "MULTI-TABLE-JOINED-" + name + "-" + java.util.UUID.randomUUID())).intValue();
    }


    @SuppressWarnings("unchecked")
    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> filmById(String id, String selection) {
        Map<String, Object> data = execute(
            "{ filmById(film_id: [\"" + id + "\"]) { filmId " + selection + " } }");
        var list = (List<Map<String, Object>>) data.get("filmById");
        assertThat(list).as("filmById(%s) returns exactly one row", id).hasSize(1);
        return list.get(0);
    }

    private static final String CAST_SELECTION =
        "{ __typename ... on ActorMember { rowId name } ... on FilmInventory { rowId } }";
    private static final String COND_SELECTION =
        "{ __typename ... on ActorCondMember { rowId name } ... on InvCondMember { rowId } }";

    // ===== Same-named @splitQuery field on two participants (loader name carries the declaring type) =====

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> memberFilms(String selection) {
        var film = filmById(castFilm, "membersViaJunction { __typename " + selection + " }");
        return (List<Map<String, Object>>) film.get("membersViaJunction");
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> filmIds(Map<String, Object> member, String field) {
        return ((List<Map<String, Object>>) member.get(field)).stream()
            .map(f -> (Integer) f.get("filmId")).toList();
    }

    @Test
    void splitFieldOnBothParticipants_eachResolvesFromItsOwnTable_inEitherFragmentOrder() {
        // ActorMember.films goes through film_actor, FilmInventory.films through inventory.film_id.
        // A loader name built from the response path alone would hand the second participant the
        // first's loader (null/empty children); the declaring type in the name gives each its own batch.
        for (var fragments : List.of(
                "... on ActorMember { films { filmId } } ... on FilmInventory { films { filmId } }",
                "... on FilmInventory { films { filmId } } ... on ActorMember { films { filmId } }")) {
            var members = memberFilms(fragments);
            var actors = members.stream().filter(m -> "ActorMember".equals(m.get("__typename"))).toList();
            var inventories = members.stream().filter(m -> "FilmInventory".equals(m.get("__typename"))).toList();
            assertThat(actors).hasSize(2);
            assertThat(inventories).hasSize(1);
            assertThat(filmIds(inventories.get(0), "films")).as(fragments).containsExactly(Integer.valueOf(castFilm));
            for (var actor : actors) {
                assertThat(filmIds(actor, "films")).as(fragments).contains(Integer.valueOf(castFilm));
            }
        }
    }

    @Test
    void splitFieldOnBothParticipants_matchesAliasedControl() {
        var shared = memberFilms("... on ActorMember { films { filmId } } ... on FilmInventory { films { filmId } }");
        var aliased = memberFilms("... on ActorMember { a: films { filmId } } ... on FilmInventory { i: films { filmId } }");
        for (int n = 0; n < shared.size(); n++) {
            var sharedMember = shared.get(n);
            var aliasedMember = aliased.get(n);
            boolean actor = "ActorMember".equals(sharedMember.get("__typename"));
            assertThat(filmIds(sharedMember, "films"))
                .isEqualTo(filmIds(aliasedMember, actor ? "a" : "i"));
        }
    }

    // ===== Multi-hop FK chain (film -> film_actor -> actor) =====

    @SuppressWarnings("unchecked")
    @Test
    void multiHopList_bridgesJunction_bothParticipantsContribute() {
        // The cast film: the ActorMember branch bridges film_actor to reach PENELOPE(1) and NICK(2);
        // the FilmInventory branch auto-discovers its one inventory row. A flipped junction orientation
        // or a dropped hop-0 correlation would return the wrong actors, or all actors.
        var film = filmById(castFilm, "membersViaJunction " + CAST_SELECTION);
        var members = (List<Map<String, Object>>) film.get("membersViaJunction");

        var actorNames = members.stream()
            .filter(r -> "ActorMember".equals(r.get("__typename")))
            .map(r -> (String) r.get("name")).toList();
        var inventoryIds = members.stream()
            .filter(r -> "FilmInventory".equals(r.get("__typename")))
            .map(r -> (Integer) r.get("rowId")).toList();

        assertThat(actorNames)
            .as("the film's cast via the film_actor junction (multi-hop ActorMember branch)")
            .containsExactlyInAnyOrder("PENELOPE", "NICK");
        assertThat(inventoryIds)
            .as("the film's inventory via the auto-discovered FK (FilmInventory branch)")
            .containsExactly(castFilmInventory);
    }

    @SuppressWarnings("unchecked")
    @Test
    void multiHopSingle_deterministicWhenOnlyActorBranchMatches() {
        // The solo film has one cast member (NICK, actor 2) and no inventory, so the single-cardinality
        // field resolves deterministically to the multi-hop ActorMember branch.
        var film = filmById(soloFilm, "firstMemberViaJunction " + CAST_SELECTION);
        var member = (Map<String, Object>) film.get("firstMemberViaJunction");
        assertThat(member)
            .containsEntry("__typename", "ActorMember")
            .containsEntry("rowId", 2)
            .containsEntry("name", "NICK");
    }

    @SuppressWarnings("unchecked")
    @Test
    void multiHopConnection_paginatesMultiTableDispatch() {
        // The windowed-CTE connection arm over the same multi-hop route: the cast film yields three
        // edges (PENELOPE, NICK, its inventory row) within the first page.
        var film = filmById(castFilm,
            "membersViaJunctionConnection(first: 5) { edges { node " + CAST_SELECTION + " } totalCount }");
        var conn = (Map<String, Object>) film.get("membersViaJunctionConnection");
        var edges = (List<Map<String, Object>>) conn.get("edges");
        assertThat(conn.get("totalCount")).isEqualTo(3);

        var typenames = edges.stream()
            .map(e -> (String) ((Map<String, Object>) e.get("node")).get("__typename")).toList();
        assertThat(typenames)
            .as("both participants dispatch through the connection page")
            .contains("ActorMember", "FilmInventory");
        var actorNames = edges.stream()
            .map(e -> (Map<String, Object>) e.get("node"))
            .filter(n -> "ActorMember".equals(n.get("__typename")))
            .map(n -> (String) n.get("name")).toList();
        assertThat(actorNames).containsExactlyInAnyOrder("PENELOPE", "NICK");
    }

    // ===== Condition correlation (parent film aliased, EXISTS predicate) =====

    @SuppressWarnings("unchecked")
    @Test
    void conditionList_joinsParentOnPredicate_bothParticipantsContribute() {
        // The cast film: ActorCondMember correlates by filmActorsViaCondition (EXISTS over film_actor),
        // reaching PENELOPE and NICK; InvCondMember auto-discovers its inventory row.
        var film = filmById(castFilm, "castByCondition " + COND_SELECTION);
        var members = (List<Map<String, Object>>) film.get("castByCondition");

        var actorNames = members.stream()
            .filter(r -> "ActorCondMember".equals(r.get("__typename")))
            .map(r -> (String) r.get("name")).toList();
        var inventoryIds = members.stream()
            .filter(r -> "InvCondMember".equals(r.get("__typename")))
            .map(r -> (Integer) r.get("rowId")).toList();

        assertThat(actorNames)
            .as("the film's cast via the condition predicate (ActorCondMember branch)")
            .containsExactlyInAnyOrder("PENELOPE", "NICK");
        assertThat(inventoryIds).containsExactly(castFilmInventory);
    }

    @SuppressWarnings("unchecked")
    @Test
    void conditionSingle_deterministicWhenOnlyActorBranchMatches() {
        // The solo film: only the condition-correlated actor branch matches (NICK), no inventory.
        var film = filmById(soloFilm, "firstByCondition " + COND_SELECTION);
        var member = (Map<String, Object>) film.get("firstByCondition");
        assertThat(member)
            .containsEntry("__typename", "ActorCondMember")
            .containsEntry("rowId", 2)
            .containsEntry("name", "NICK");
    }
}

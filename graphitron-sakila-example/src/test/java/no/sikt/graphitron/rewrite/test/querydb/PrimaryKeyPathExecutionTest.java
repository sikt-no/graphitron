package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A path element naming {@code film_pkey} joins two tables on their film_id, {@code film_actor} and
 * {@code inventory} among them, neither of which is film. Seed: film 1 is played by actors 1 and 2 and
 * has copy 1 in store 1, film 4 is played by actor 2 and has none.
 */
@ExecutionTier
class PrimaryKeyPathExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> cast(String title, String selection) {
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user")
            .query("{ filmActorsByFilmTitle(title: \"" + title + "\") { " + selection + " } }").build());
        assertThat(result.getErrors()).isEmpty();
        return ((Map<String, List<Map<String, Object>>>) (Map<?, ?>) result.getData()).get("filmActorsByFilmTitle");
    }

    @Test
    void aFilterReadsThroughTheKey() {
        assertThat(cast("ACADEMY DINOSAUR", "filmId actorId")).containsExactly(
            Map.of("filmId", 1, "actorId", 1), Map.of("filmId", 1, "actorId", 2));
    }

    @Test
    void neitherTableIsTheKeysOwn() {
        var copy = List.of(Map.of("inventoryId", 1));
        assertThat(cast("ACADEMY DINOSAUR", "copies { inventoryId } copiesSplit { inventoryId }"))
            .containsExactly(Map.of("copies", copy, "copiesSplit", copy), Map.of("copies", copy, "copiesSplit", copy));
        assertThat(cast("AFFAIR PREJUDICE", "copies { inventoryId } copiesSplit { inventoryId }"))
            .containsExactly(Map.of("copies", List.of(), "copiesSplit", List.of()));
    }

    @Test
    void thePathGoesOnFromTheNamedTable() {
        assertThat(cast("ACE GOLDFINGER", "filmLanguage { languageId } filmByPrimaryKey { title }"))
            .hasSize(2).allSatisfy(row -> assertThat(row).isEqualTo(Map.of(
                "filmLanguage", Map.of("languageId", 1),
                "filmByPrimaryKey", Map.of("title", "ACE GOLDFINGER"))));
    }

    @Test
    void aRoutinesResultLeavesByTheKey() {
        assertThat(cast("ADAPTATION HOLES", "actor { filmCopies(minLength: 60) { inventoryId } }"))
            .containsExactly(Map.of("actor", Map.of("filmCopies", List.of(Map.of("inventoryId", 1)))));
    }
}

package no.sikt.graphitron.rewrite.generated;

import graphql.ExecutionResult;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact scenario {@code child-service-lift.graphqls} generated and run against the shared database:
 * the films a @service under a language hands back, and the film an @externalField under an
 * inventory hands back, each read on along its path from the film handed over, film_actor to actor on
 * the film's own key and film_language_id_fkey to its language.
 *
 * <p>These child pages are still the walk-era batched child's ({@code ChildField.BatchedTableField}),
 * which reads its path and key off the classifier rather than the store's lift: it joins the handed
 * keys to film_actor directly and answers a film whose row is gone with no actors, where the store
 * states the lift starting at film and reading the handed rows back by their key.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class ChildServiceLiftExecutionTest {

    private static Map<String, Object> execute(String query) {
        ExecutionResult result = no.sikt.graphitron.generated.facts.child_service_lift.Graphitron.newGraphQL().build()
            .execute(no.sikt.graphitron.generated.facts.child_service_lift.Graphitron
                .newExecutionInput(TestDatabase.dsl()).query(query).build());
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** The one row of {@code rows} whose {@code idField} is {@code id}. */
    private static Map<String, Object> row(Object rows, String idField, int id) {
        return ((List<Map<String, Object>>) rows).stream()
            .filter(r -> r.get(idField).equals(id)).findFirst().orElseThrow();
    }

    private static List<Object> ids(Object rows, String idField) {
        return ((List<Map<String, Object>>) rows).stream().map(r -> r.get(idField)).toList();
    }

    @Test
    void theRecordsAServiceUnderAnObjectHandsBack_areReadOnAlongTheirPaths() {
        var data = execute("{ languages { languageId filmCards { filmId actors { actorId } language { languageId } } } }");
        var english = row(data.get("languages"), "languageId", 1);
        var cards = (List<Map<String, Object>>) english.get("filmCards");
        assertThat(cards).extracting(card -> card.get("filmId"))
            .containsExactlyInAnyOrderElementsOf(TestDatabase.dsl().select(FILM.FILM_ID).from(FILM)
                .where(FILM.LANGUAGE_ID.eq(1)).fetch(FILM.FILM_ID));
        var film1 = cards.stream().filter(c -> c.get("filmId").equals(1))
            .findFirst().orElseThrow();
        var film2 = cards.stream().filter(c -> c.get("filmId").equals(2))
            .findFirst().orElseThrow();
        assertThat(ids(film1.get("actors"), "actorId")).containsExactlyInAnyOrder(1, 2);
        assertThat(ids(film2.get("actors"), "actorId")).containsExactlyInAnyOrder(1, 3);
        assertThat((Map<String, Object>) film1.get("language")).containsEntry("languageId", 1);
    }

    @Test
    void theRecordAnExternalFieldHandsBack_isReadOnAlongItsPath() {
        var data = execute("{ inventories { inventoryId filmCard { actors { actorId } } } }");
        var rows = data.get("inventories");
        assertThat(ids(((Map<String, Object>) row(rows, "inventoryId", 1).get("filmCard")).get("actors"), "actorId"))
            .containsExactlyInAnyOrder(1, 2);
        assertThat(ids(((Map<String, Object>) row(rows, "inventoryId", 2).get("filmCard")).get("actors"), "actorId"))
            .containsExactlyInAnyOrder(1, 3);
        assertThat(ids(((Map<String, Object>) row(rows, "inventoryId", 3).get("filmCard")).get("actors"), "actorId"))
            .containsExactly(1);
    }
}

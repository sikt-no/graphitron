package no.sikt.graphitron.rewrite.generated;

import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static java.util.stream.Collectors.toMap;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fact scenario {@code service-count.graphqls} generated and run against the shared database: a
 * service under a film answering a list in the films' order hands each film the element at its own
 * position, one language where the element is a record and several where it is a list.
 */
@ExecutionTier
@SuppressWarnings("unchecked") // GraphQL responses are Map<String, Object>
class ServiceInOrderExecutionTest {

    private static List<Map<String, Object>> films(String selection) {
        var result = no.sikt.graphitron.generated.facts.service_count.Graphitron.newGraphQL().build()
            .execute(no.sikt.graphitron.generated.facts.service_count.Graphitron
                .newExecutionInput(TestDatabase.dsl()).query("{ storedFilms { filmId " + selection + " } }").build());
        assertThat(result.getErrors()).isEmpty();
        return (List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("storedFilms");
    }

    @Test
    void aListOfRecordsInTheFilmsOrder_handsEachFilmItsOwn() {
        var stored = TestDatabase.dsl().selectFrom(FILM).fetchMap(FILM.FILM_ID, FILM.ORIGINAL_LANGUAGE_ID);
        assertThat(stored.values()).as("films made in different languages, and one naming none")
            .contains(1, 2, 3, null);
        var answered = films("languageInOrder { languageId }");
        assertThat(answered).hasSameSizeAs(stored.keySet()).allSatisfy(film -> {
            var original = stored.get(film.get("filmId"));
            assertThat(film.get("languageInOrder"))
                .isEqualTo(original == null ? null : Map.of("languageId", original));
        });
    }

    @Test
    void aListOfListsInTheFilmsOrder_handsEachFilmItsOwnList() {
        var stored = TestDatabase.dsl().selectFrom(FILM).fetch().stream()
            .collect(toMap(film -> (Object) film.getFilmId(), film -> film));
        assertThat(films("languagesInOrder { languageId }")).hasSameSizeAs(stored.keySet()).allSatisfy(film -> {
            var row = stored.get(film.get("filmId"));
            var expected = row.getOriginalLanguageId() == null
                ? List.of(Map.of("languageId", row.getLanguageId()))
                : List.of(Map.of("languageId", row.getLanguageId()), Map.of("languageId", row.getOriginalLanguageId()));
            assertThat(film.get("languagesInOrder")).isEqualTo(expected);
        });
    }
}

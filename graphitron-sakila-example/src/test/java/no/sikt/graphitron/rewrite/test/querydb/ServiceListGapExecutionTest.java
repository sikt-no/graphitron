package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.EachTestRolledBack;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.ExecutionResult;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for a service's returned list with gaps: a {@code null} element, or a
 * record whose key has no live row. Wherever the list is read, as the field's own return type, as a
 * carrier payload's {@code @table} list field (with or without an {@code errors} channel), as a
 * carrier's id list, or through a class-backed payload's list accessor, such a record answers
 * {@code null} in its place, in the service's order, and nothing is left out. A non-null element
 * refuses that {@code null}, as graphql-java refuses any: the error names the slot and the list
 * answers {@code null}; a service that wants the gaps gone leaves them out itself.
 *
 * <p>Each case inserts two films, {@code A} and {@code B}, and a third it deletes again at once,
 * so the deleted film's id is a key the table has no row for. The services hand the films back in
 * the order {@code [B, missing, A]}, so an assertion on order also pins that the drop keeps the
 * service's order for the rows that remain.
 */
@ExecutionTier
@ExtendWith(EachTestRolledBack.class)
@SuppressWarnings("unchecked")
class ServiceListGapExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    String titleA;
    String titleB;
    Integer idA;
    Integer idB;
    Integer idMissing;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.rolledBackDsl();

        graphql = Graphitron.newGraphQL().build();
    }

    @BeforeEach
    void seedFilms() {
        titleA = "gap-A-" + UUID.randomUUID();
        titleB = "gap-B-" + UUID.randomUUID();
        idA = insertFilm(titleA);
        idB = insertFilm(titleB);
        idMissing = insertFilm("gap-deleted-" + UUID.randomUUID());
        deleteFilmById(idMissing);
    }

    private ExecutionResult run(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }

    private Map<String, Object> execute(String query) {
        var result = run(query);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private Integer insertFilm(String title) {
        return dsl.insertInto(DSL.table("film"))
            .set(DSL.field("title"), title)
            .set(DSL.field("language_id"), (short) 1)
            .returningResult(DSL.field("film_id", Integer.class))
            .fetchOne().value1();
    }

    private void deleteFilmById(int filmId) {
        dsl.deleteFrom(DSL.table("film"))
            .where(DSL.field("film_id", Integer.class).eq(filmId))
            .execute();
    }

    private String gappedIds() {
        return "[%d, %d, %d]".formatted(idB, idMissing, idA);
    }

    /**
     * Asserts the one error is graphql-java refusing the {@code null} at {@code path}, a non-null
     * element answered in place, and returns the data.
     */
    private Map<String, Object> refusedInPlace(String query, Object... path) {
        var result = run(query);
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getErrorType().toString()).isEqualTo("NullValueInNonNullableField");
            assertThat(error.getPath()).containsExactly(path);
        });
        return result.getData();
    }

    private List<Object> titles(Map<String, Object> data, String field) {
        var payload = (Map<String, Object>) data.get(field);
        var films = (List<Map<String, Object>>) payload.get("films");
        assertThat(films).as("the list field renders rather than nulling").isNotNull();
        return films.stream().map(f -> f == null ? null : f.get("title")).toList();
    }

    @Test
    void carrier_nullElement_isNullInItsPlace_whichTheNonNullElementRefuses() {
        // The service returns null for an id it does not know; [Film!] refuses the null slot.
        var data = refusedInPlace("mutation { serviceFilmsByIdsWithNulls(ids: %s) { films { title } } }"
            .formatted(gappedIds()), "serviceFilmsByIdsWithNulls", "films", 1);
        var payload = (Map<String, Object>) data.get("serviceFilmsByIdsWithNulls");
        assertThat(payload.get("films")).isNull();
    }

    @Test
    void carrier_keyWithNoRow_isNullInItsPlace_whichTheNonNullElementRefuses() {
        var data = refusedInPlace("mutation { serviceFilmsByIdsKeyOnly(ids: %s) { films { title } } }"
            .formatted(gappedIds()), "serviceFilmsByIdsKeyOnly", "films", 1);
        var payload = (Map<String, Object>) data.get("serviceFilmsByIdsKeyOnly");
        assertThat(payload.get("films")).isNull();
    }

    @Test
    void nullableElementCarrier_nullElement_isNullInItsPlace() {
        var data = execute("mutation { serviceNullableFilmsByIdsWithNulls(ids: %s) { films { title } } }"
            .formatted(gappedIds()));
        assertThat(titles(data, "serviceNullableFilmsByIdsWithNulls")).containsExactly(titleB, null, titleA);
    }

    @Test
    void nullableElementCarrier_keyWithNoRow_isNullInItsPlace() {
        var data = execute("mutation { serviceNullableFilmsByIdsKeyOnly(ids: %s) { films { title } } }"
            .formatted(gappedIds()));
        assertThat(titles(data, "serviceNullableFilmsByIdsKeyOnly")).containsExactly(titleB, null, titleA);
    }

    @Test
    void errorsCarrier_nullElement_isNullInItsPlace_withNoErrorsClaimed() {
        var data = refusedInPlace("""
            mutation { serviceFilmsByIdsWithNullsWithErrors(ids: %s) {
                films { title }
                errors { __typename }
            } }""".formatted(gappedIds()), "serviceFilmsByIdsWithNullsWithErrors", "films", 1);
        var payload = (Map<String, Object>) data.get("serviceFilmsByIdsWithNullsWithErrors");
        assertThat(payload.get("films")).isNull();
        assertThat(payload.get("errors")).isNull();
    }

    @Test
    void errorsCarrier_nullList_rendersNullFilmsAndNullErrors() {
        // The service returns null for an empty id list; the Success(null) source escapes in the
        // data field instead of throwing.
        var data = execute("""
            mutation { serviceFilmsByIdsWithNullsWithErrors(ids: []) {
                films { title }
                errors { __typename }
            } }""");
        var payload = (Map<String, Object>) data.get("serviceFilmsByIdsWithNullsWithErrors");
        assertThat(payload).as("the payload renders").isNotNull();
        assertThat(payload.get("films")).isNull();
        assertThat(payload.get("errors")).isNull();
    }

    @Test
    void rootService_nullElement_isNullInItsPlace() {
        var data = execute("{ filmsByServiceWithNulls(ids: [%d, null, %d]) { title } }"
            .formatted(idB, idA));
        var films = (List<Map<String, Object>>) data.get("filmsByServiceWithNulls");
        assertThat(films).extracting(f -> f == null ? null : f.get("title")).containsExactly(titleB, null, titleA);
    }

    @Test
    void rootService_onlyNullElements_answerNullInEachPlace() {
        var data = execute("{ filmsByServiceWithNulls(ids: [null, null]) { title } }");
        assertThat((List<Object>) data.get("filmsByServiceWithNulls")).containsExactly(null, null);
    }

    @Test
    void idCarrier_nullElement_isNullInItsPlace_whichTheNonNullElementRefuses() {
        // The service hands null for the id it does not find; the id field encodes the others and
        // answers that null in its place, which [ID!] refuses.
        var data = refusedInPlace("mutation { serviceFilmIdsByIdsWithNulls(ids: %s) { filmIds } }"
            .formatted(gappedIds()), "serviceFilmIdsByIdsWithNulls", "filmIds", 1);
        var payload = (Map<String, Object>) data.get("serviceFilmIdsByIdsWithNulls");
        assertThat(payload.get("filmIds")).isNull();
    }

    @Test
    void accessorMany_keyWithNoRow_isNullInItsPlace_whichTheNonNullElementRefuses() {
        // A class-backed payload's typed List<FilmRecord> accessor hands over film 999999, which
        // has no row; the loadMany dispatch answers null for it in its place, which [Film!]!
        // refuses, the null reaching the non-null root field and so the whole data.
        refusedInPlace("{ recentlyCreatedFilmsBatchedWithMissingRow { films { filmId } } }",
            "recentlyCreatedFilmsBatchedWithMissingRow", 0, "films", 1);
    }
}

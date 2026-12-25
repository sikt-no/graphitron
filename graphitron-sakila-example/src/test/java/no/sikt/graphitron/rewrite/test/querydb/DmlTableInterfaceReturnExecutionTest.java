package no.sikt.graphitron.rewrite.test.querydb;

import no.sikt.graphitron.rewrite.test.EachTestRolledBack;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage: a DML {@code @mutation(typeName: INSERT|UPDATE)} returning a
 * single-table discriminated interface ({@code Content} over the shared {@code content} table,
 * {@code CONTENT_TYPE} discriminator, {@code FilmContent} / {@code ShortContent} pinned by
 * {@code @discriminator}). The write is a plain single-{@code @table} write; the load-bearing proof
 * is on the <em>return</em> half: the follow-up SELECT re-projects by the {@code RETURNING} primary
 * key through the discriminator re-projection, so the returned row routes to the correct implementer
 * by its live discriminator, populates the discriminator-gated cross-table {@code FilmContent.rating}
 * join, isolates the same-table {@code ShortContent.description}, and yields {@code null} for a row
 * whose committed discriminator is outside the known participant set (the documented write/read
 * asymmetry: the INSERT commits, but graphitron cannot name the subtype).
 */
@ExecutionTier
@ExtendWith(EachTestRolledBack.class)
@SuppressWarnings("unchecked")
class DmlTableInterfaceReturnExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        // The mutations write the shared content table, which allContent and its facets read whole.
        dsl = SakilaDatabase.rolledBackDsl();

        graphql = Graphitron.newGraphQL().build();
    }


    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).as("graphql errors: " + result.getErrors()).isEmpty();
        return result.getData();
    }

    /** A film carrying a non-null MPAA rating (seeded in init.sql), so FilmContent.rating has a
     *  value to join back through content.film_id → film.film_id. */
    private org.jooq.Record ratedFilm() {
        return dsl.select(
                DSL.field("film_id", Integer.class),
                DSL.field("CAST(rating AS varchar)", String.class).as("rating"))
            .from(DSL.table("film"))
            .where(DSL.field("rating").isNotNull())
            .orderBy(DSL.field("film_id"))
            .limit(1)
            .fetchOne();
    }

    private long contentRowsOfType(String contentType) {
        // content_type is a Postgres enum (content_kind), so a bare varchar comparison finds no
        // operator; casting to varchar in this test-owned probe keeps the assertion on the literal.
        // The generated code takes the other route and types the bind instead, which is the very
        // mechanism the enum-discriminated fixture exists to exercise.
        return dsl.selectCount().from(DSL.table("content"))
            .where(DSL.field("CAST(content_type AS varchar)", String.class).eq(contentType))
            .fetchOne(0, long.class);
    }

    @Test
    void insertFilmContent_routesToFilmContentAndPopulatesCrossTableRating() {
        var film = ratedFilm();
        int filmId = film.get("film_id", Integer.class);
        String rating = film.get("rating", String.class);
        Map<String, Object> data = execute("""
            mutation {
              createContent(in: { title: "R406 Film Row", contentType: "FILM", filmId: %d, length: 118 }) {
                __typename
                contentId
                title
                ... on FilmContent { length rating }
                ... on ShortContent { description }
              }
            }
            """.formatted(filmId));
        Map<String, Object> payload = (Map<String, Object>) data.get("createContent");
        // Routed by the live discriminator, the observable proof a runtime-class dispatch could not
        // produce (the DML row is a plain jOOQ Record; only CONTENT_TYPE distinguishes it).
        assertThat(payload.get("__typename")).isEqualTo("FilmContent");
        assertThat(payload.get("title")).isEqualTo("R406 Film Row");
        assertThat(payload.get("length")).isEqualTo(118);
        // rating sourced from the film row through the discriminator-gated subselect.
        assertThat(payload.get("rating")).isEqualTo(rating);
        // ShortContent.description sits on the same content row but must be null on a FILM row.
        assertThat(payload.get("description")).isNull();
    }

    @Test
    void insertShortContent_routesToShortContentAndPopulatesSameTableDescription() {
        Map<String, Object> data = execute("""
            mutation {
              createContent(in: { title: "R406 Short Row", contentType: "SHORT", description: "a short blurb" }) {
                __typename
                contentId
                title
                ... on FilmContent { length rating }
                ... on ShortContent { description }
              }
            }
            """);
        Map<String, Object> payload = (Map<String, Object>) data.get("createContent");
        assertThat(payload.get("__typename")).isEqualTo("ShortContent");
        assertThat(payload.get("description")).isEqualTo("a short blurb");
        // No FilmContent participant fields on a SHORT row: the FILM-gated cross-table subselect
        // projected NULL.
        assertThat(payload.get("rating")).isNull();
        assertThat(payload.get("length")).isNull();
    }

    @Test
    void insertUnknownDiscriminator_commitsRow_andTheReadBackThatFindsNoRowAnswersNull() {
        long before = contentRowsOfType("PODCAST");
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query("""
            mutation {
              createContent(in: { title: "R406 Podcast Row", contentType: "PODCAST" }) {
                __typename
                contentId
              }
            }
            """).build());
        // Write/read asymmetry: the INSERT's transaction (a savepoint in the test's) has closed before
        // the follow-up discriminator re-projection runs, so the row exists...
        assertThat(contentRowsOfType("PODCAST")).isEqualTo(before + 1);
        // ...yet the re-projection's discriminator filter drops a row whose CONTENT_TYPE is outside
        // the known participant set, so the read-back finds no row for the one written: a miss, as
        // a row deleted since or hidden by row-level security would be, answering null with no error.
        assertThat(result.getErrors()).isEmpty();
        assertThat(((Map<String, Object>) result.getData()).get("createContent")).isNull();
    }

    @Test
    void createContents_aRowTheReadBackDoesNotFindIsNullInItsPlace() {
        long before = contentRowsOfType("PODCAST");
        var result = graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query("""
            mutation {
              createContents(in: [
                { title: "R406 Bulk Short Before Podcast", contentType: "SHORT", description: "s1" },
                { title: "R406 Bulk Podcast", contentType: "PODCAST" },
                { title: "R406 Bulk Short After Podcast", contentType: "SHORT", description: "s2" }
              ]) {
                title
              }
            }
            """).build());
        assertThat(contentRowsOfType("PODCAST")).as("every row is written").isEqualTo(before + 1);
        // The podcast row the read-back does not find is null in its place, the answer in the input's
        // order; the element type is nullable, so that is no error.
        assertThat(result.getErrors()).isEmpty();
        assertThat((java.util.List<Map<String, Object>>) ((Map<String, Object>) result.getData()).get("createContents"))
            .extracting(r -> r == null ? null : r.get("title"))
            .containsExactly("R406 Bulk Short Before Podcast", null, "R406 Bulk Short After Podcast");
    }

    @Test
    void createContents_bulkPayloadFollowsReturningOrderThroughDiscriminatorReprojection() {
        // The bulk discriminated arm rides the same reentry companion as the projected arm:
        // the follow-up SELECT joins the VALUES (idx, pk) table through the discriminator
        // re-projection and orders by idx, so the payload aligns one-to-one, in order, with
        // the RETURNING (input) order — including the per-row __typename routing.
        Map<String, Object> data = execute("""
            mutation {
              createContents(in: [
                { title: "R406 Bulk Short", contentType: "SHORT", description: "s1" },
                { title: "R406 Bulk Film", contentType: "FILM", length: 90 },
                { title: "R406 Bulk Short 2", contentType: "SHORT", description: "s2" }
              ]) {
                __typename
                title
                ... on FilmContent { length }
                ... on ShortContent { description }
              }
            }
            """);
        var rows = (java.util.List<Map<String, Object>>) data.get("createContents");
        assertThat(rows).extracting(r -> r.get("title"))
            .as("payload order follows the write order through the discriminated re-projection")
            .containsExactly("R406 Bulk Short", "R406 Bulk Film", "R406 Bulk Short 2");
        assertThat(rows).extracting(r -> r.get("__typename"))
            .containsExactly("ShortContent", "FilmContent", "ShortContent");
        assertThat(rows.get(0).get("description")).isEqualTo("s1");
        assertThat(rows.get(1).get("length")).isEqualTo(90);
    }

    @Test
    void updateContent_reprojectsAndRoutesByLiveDiscriminator() {
        // Seed a FILM content row directly, then UPDATE it and assert the return routes to FilmContent
        // off the live discriminator, re-projected by the RETURNING primary key.
        var film = ratedFilm();
        int filmId = film.get("film_id", Integer.class);
        String rating = film.get("rating", String.class);
        int contentId = dsl.insertInto(DSL.table("content"))
            // content_type is the content_kind enum; this test-owned raw INSERT casts the literal
            // itself, where the generator types the bind instead.
            .set(DSL.field("content_type", String.class),
                DSL.field("CAST('FILM' AS content_kind)", String.class))
            .set(DSL.field("title"), "R406 Update Before")
            .set(DSL.field("film_id"), filmId)
            .returningResult(DSL.field("content_id", Integer.class))
            .fetchOne().value1();

        Map<String, Object> data = execute("""
            mutation {
              updateContent(in: { contentId: %d, title: "R406 Update After" }) {
                __typename
                contentId
                title
                ... on FilmContent { rating }
              }
            }
            """.formatted(contentId));
        Map<String, Object> payload = (Map<String, Object>) data.get("updateContent");
        assertThat(payload.get("__typename")).isEqualTo("FilmContent");
        assertThat(payload.get("contentId")).isEqualTo(contentId);
        assertThat(payload.get("title")).isEqualTo("R406 Update After");
        assertThat(payload.get("rating")).isEqualTo(rating);
    }
}

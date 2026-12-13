package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Execution-tier coverage for {@code @outbox} against PostgreSQL: the messages a write leaves in the
 * outbox table, in the write's own transaction. Every assertion finds its rows by a marker the test
 * wrote (a unique title or the written id), so no test reads another's messages.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class OutboxExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    /**
     * The films these cases wrote are removed when they are done. A committed film changes what other
     * tests read: the ones that order films by a column several share leave ties to the plan, and
     * more rows move where a tie falls.
     */
    @AfterAll
    static void removeTheFilmsWritten() {
        dsl.execute("delete from film where title like 'outbox-%'");
    }

    @BeforeAll
    static void start() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private graphql.ExecutionResult run(String query) {
        return graphql.execute(Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build());
    }

    private Map<String, Object> execute(String query) {
        var result = run(query);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    private static String marker() {
        return "outbox-" + UUID.randomUUID();
    }

    private int filmId(String title) {
        return dsl.fetchValue("select film_id from film where title = ?", title) instanceof Number n
            ? n.intValue() : -1;
    }

    /** The messages of one type whose payload carries {@code marker} under {@code key}. */
    private List<Map<String, Object>> messages(String type, String key, String marker) {
        return dsl.fetch("select type, id is not null as has_id, occurred_at is not null as has_time,"
                + " payload::text as payload,"
                + " payload ->> 'operation' as operation, payload ->> 'at' as at,"
                + " payload ->> 'alias' as alias, payload ->> 'filmId' as film_id,"
                + " payload ->> 'title' as title, payload ->> 'id' as id"
                + " from outbox where type = ? and payload ->> ? = ?", type, key, marker)
            .intoMaps();
    }

    /**
     * The messages of one type whose payload's {@code key} array holds {@code element}, with that
     * array's length.
     */
    private List<Map<String, Object>> holding(String type, String key, Object element) {
        var json = element instanceof String text ? "[\"" + text + "\"]" : "[" + element + "]";
        return dsl.fetch("select type, jsonb_array_length(payload -> ?::text) as n"
                + " from outbox where type = ? and payload -> ?::text @> ?::jsonb",
                key, type, key, json)
            .intoMaps();
    }

    private int createFilm(String title) {
        execute("mutation { createFilmOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }");
        return filmId(title);
    }

    private List<Map<String, Object>> arrayMessages(String type, String containedId) {
        return dsl.fetch("select type, payload ->> 'operation' as operation,"
                + " jsonb_array_length(payload -> 'ids') as n"
                + " from outbox where type = ? and payload -> 'ids' @> to_jsonb(?::text)", type, containedId)
            .intoMaps();
    }

    @Test
    void insert_writesOneMessagePerDirectiveFromTheWrittenRow() {
        var title = marker();
        var data = execute("mutation Create { createFilmOutbox(in: {title: \"" + title + "\", languageId: 1}) { id title } }");
        var film = (Map<String, Object>) data.get("createFilmOutbox");

        var created = messages("FilmCreated", "title", title);
        assertThat(created).hasSize(1);
        var message = created.getFirst();
        assertThat(message.get("film_id")).as("the node id of the row the write produced").isEqualTo(film.get("id"));
        assertThat(message.get("operation")).as("the common payload entry").isEqualTo("Create");
        assertThat(message.get("has_id")).as("the database gave the event its id").isEqualTo(true);
        assertThat(message.get("has_time")).as("and the time it occurred").isEqualTo(true);

        var audit = messages("FilmAudit", "requested", title);
        assertThat(audit).as("a second directive is a second message").hasSize(1);
        assertThat(audit.getFirst().get("at")).isEqualTo("Mutation.createFilmOutbox");
        assertThat(audit.getFirst().get("alias")).as("no alias, no entry").isNull();
    }

    @Test
    void insert_scopeAliasIsTheAliasTheClientWrote() {
        var title = marker();
        execute("mutation { made: createFilmOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }");

        var audit = messages("FilmAudit", "requested", title);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst().get("alias")).isEqualTo("made");
        assertThat(audit.getFirst().get("operation")).as("an anonymous operation names nothing").isNull();
    }

    @Test
    void insert_aFailedWriteLeavesNoMessage() {
        var title = marker();
        var result = run("mutation { createFilmOutbox(in: {title: \"" + title + "\", languageId: 999999}) { id } }");

        assertThat(result.getErrors()).isNotEmpty();
        assertThat(messages("FilmCreated", "title", title)).isEmpty();
        assertThat(messages("FilmAudit", "requested", title)).isEmpty();
    }

    @Test
    void bulkInsert_writesOneMessageCarryingEveryWrittenId() {
        var a = marker();
        var b = marker();
        var data = execute("mutation { createFilmsOutbox(in: ["
            + "{title: \"" + a + "\", languageId: 1}, {title: \"" + b + "\", languageId: 1}]) { id } }");
        var ids = ((List<Map<String, Object>>) data.get("createFilmsOutbox")).stream()
            .map(r -> (String) r.get("id")).toList();

        var first = arrayMessages("FilmsCreated", ids.get(0));
        assertThat(first).hasSize(1);
        assertThat(first.getFirst().get("n")).isEqualTo(2);
        assertThat(arrayMessages("FilmsCreated", ids.get(1))).as("the same message").hasSize(1);
    }

    @Test
    void insert_aKeyColumnNamedPastTheResultId_isReadOffTheWrittenRow() {
        var title = marker();
        execute("mutation { createFilmOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }");

        Object filmId = dsl.fetchOne("select film_id from film where title = ?", title).get(0);
        Object filmKey = dsl.fetchOne("select (payload ->> 'filmKey')::int from outbox"
            + " where type = 'FilmCreated' and payload ->> 'title' = ?", title).get(0);
        assertThat(filmKey).as("the film_id of the row the write produced, not its encoded id").isEqualTo(filmId);
    }

    @Test
    void bulkInsert_aKeyColumnNamedPastTheResultId_isAnArrayOfTheColumn() {
        var a = marker();
        var b = marker();
        var data = execute("mutation { createFilmsOutbox(in: ["
            + "{title: \"" + a + "\", languageId: 1}, {title: \"" + b + "\", languageId: 1}]) { id } }");
        var ids = ((List<Map<String, Object>>) data.get("createFilmsOutbox")).stream()
            .map(r -> (String) r.get("id")).toList();

        String filmIds = dsl.fetchOne("select jsonb_agg(film_id order by film_id)::text from film"
            + " where title in (?, ?)", a, b).get(0, String.class);
        String filmKeys = dsl.fetchOne("select (select jsonb_agg(k order by k::text::int)"
            + " from jsonb_array_elements(payload -> 'filmKeys') k)::text"
            + " from outbox where type = 'FilmsCreated' and payload -> 'ids' @> to_jsonb(?::text)", ids.get(0))
            .get(0, String.class);
        assertThat(filmKeys).as("one film_id per written row").isEqualTo(filmIds);
    }

    @Test
    void delete_writesTheDeletedNodeId() {
        var title = marker();
        execute("mutation { createFilmOutbox(in: {title: \"" + title + "\", languageId: 1}) { id } }");
        int id = filmId(title);

        var data = execute("mutation { deleteFilmOutbox(in: {filmId: " + id + "}) }");
        var deleted = (String) data.get("deleteFilmOutbox");

        var messages = messages("FilmDeleted", "id", deleted);
        assertThat(messages).hasSize(1);
        assertThat(messages.getFirst().get("operation")).isNull();
    }

    @Test
    void delete_aKeyThatMatchedNothingWritesNoMessage() {
        var data = execute("mutation { deleteFilmOutbox(in: {filmId: 2147483000}) }");
        var echoed = (String) data.get("deleteFilmOutbox");

        assertThat(messages("FilmDeleted", "id", echoed)).isEmpty();
    }

    @Test
    void bulkDelete_writesOneMessageCarryingEveryDeletedId() {
        var a = marker();
        var b = marker();
        execute("mutation { createFilmsOutbox(in: ["
            + "{title: \"" + a + "\", languageId: 1}, {title: \"" + b + "\", languageId: 1}]) { id } }");
        int idA = filmId(a);
        int idB = filmId(b);

        var data = execute("mutation { deleteFilmsOutbox(in: [{filmId: " + idA + "}, {filmId: " + idB + "}]) }");
        var deleted = (List<String>) data.get("deleteFilmsOutbox");

        var message = arrayMessages("FilmsDeleted", deleted.get(0));
        assertThat(message).hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
        assertThat(arrayMessages("FilmsDeleted", deleted.get(1))).hasSize(1);
    }

    @Test
    void keyedUpdate_writesTheUpdatedRow() {
        int id = createFilm(marker());
        var title = marker();

        var data = execute("mutation { updateFilmOutbox(in: {filmId: " + id + ", title: \"" + title + "\"}) { id } }");
        var film = (Map<String, Object>) data.get("updateFilmOutbox");

        var updated = messages("FilmUpdated", "title", title);
        assertThat(updated).as("the message reads the row the update left").hasSize(1);
        assertThat(updated.getFirst().get("film_id")).isEqualTo(film.get("id"));
    }

    @Test
    void valuesJoinUpdate_writesOneMessageCarryingEveryUpdatedId() {
        int idA = createFilm(marker());
        int idB = createFilm(marker());
        var a = marker();
        var b = marker();

        var data = execute("mutation { updateFilmsOutbox(in: [{filmId: " + idA + ", title: \"" + a + "\"},"
            + " {filmId: " + idB + ", title: \"" + b + "\"}]) { id } }");
        var ids = ((List<Map<String, Object>>) data.get("updateFilmsOutbox")).stream()
            .map(r -> (String) r.get("id")).toList();

        var message = holding("FilmsUpdated", "titles", a);
        assertThat(message).as("one message for the call").hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
        assertThat(holding("FilmsUpdated", "ids", ids.get(1))).as("the same message").hasSize(1);
    }

    @Test
    void broadcastDelete_writesOneMessageCarryingEveryEncodedId() {
        int year = 2141;
        dsl.execute("delete from film where release_year = ?", year);
        for (int i = 0; i < 2; i++) {
            dsl.execute("insert into film (title, language_id, release_year) values (?, 1, ?)", marker(), year);
        }

        var data = execute("mutation { deleteFilmsByReleaseYearOutbox(in: [{releaseYear: " + year + "}]) }");
        var deleted = (List<String>) data.get("deleteFilmsByReleaseYearOutbox");

        assertThat(deleted).hasSize(2);
        var message = holding("FilmsDeletedByYear", "ids", deleted.get(0));
        assertThat(message).hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
    }

    @Test
    void bulkPayloadInsert_writesOneMessagePerCall() {
        var a = marker();
        var b = marker();

        execute("mutation { createFilmsPayloadOutbox(in: ["
            + "{title: \"" + a + "\", languageId: 1}, {title: \"" + b + "\", languageId: 1}]) { films { id } } }");

        var message = holding("FilmsPayloadCreated", "titles", a);
        assertThat(message).as("one message around the per-row loop, not one per row").hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
    }

    @Test
    void bulkPayloadInsert_aFailedRowLeavesNoMessage() {
        var a = marker();

        var result = run("mutation { createFilmsPayloadOutbox(in: ["
            + "{title: \"" + a + "\", languageId: 1}, {title: \"" + marker() + "\", languageId: 999999}]) { films { id } } }");

        assertThat(result.getErrors()).isNotEmpty();
        assertThat(holding("FilmsPayloadCreated", "titles", a)).isEmpty();
    }

    @Test
    void bulkPayloadUpdate_writesOneMessagePerCall() {
        int idA = createFilm(marker());
        int idB = createFilm(marker());
        var a = marker();

        execute("mutation { updateFilmsPayloadOutbox(in: [{filmId: " + idA + ", title: \"" + a + "\"},"
            + " {filmId: " + idB + ", title: \"" + marker() + "\"}]) { films { id } } }");

        var message = holding("FilmsPayloadUpdated", "titles", a);
        assertThat(message).hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
    }

    @Test
    void bulkPayloadDelete_writesOneMessagePerCall() {
        int idA = createFilm(marker());
        int idB = createFilm(marker());

        execute("mutation { deleteFilmsIdCarrierOutbox(in: [{filmId: " + idA + "}, {filmId: " + idB + "}]) { deletedIds } }");

        var message = holding("FilmsCarrierDeleted", "filmIds", idA);
        assertThat(message).hasSize(1);
        assertThat(message.getFirst().get("n")).isEqualTo(2);
        assertThat(holding("FilmsCarrierDeleted", "filmIds", idB)).as("the same message").hasSize(1);
    }
}

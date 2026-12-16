package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.generated.util.ConnectionHelper;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Param;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.CONVERTER_ID_CHANGE;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;
import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM_ACTOR;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The connection cursor's wire format: a JSON array with one element per order column and no
 * whitespace, each element the column's database value written as Oracle's {@code JSON_ARRAY}
 * renders its SQL type (a number bare, a date as a date-time, a string quoted), encoded as URL-safe
 * Base64 without padding. Those are the bytes Graphitron 9 issued on Oracle, and the cursors it
 * issued elsewhere read back too, so a cursor a client stored under Graphitron 9 keeps its place
 * after the upgrade on a connection whose order already identifies a row. {@code CursorEncodingTest}
 * pins the element form per column type; this class pins it on the emitted connections.
 *
 * <p>A Graphitron 9 cursor is built here the way Graphitron 9 built it, in SQL: {@code jsonArray}
 * over the order columns for one seeded row, in the database's own JSON rendering (bare numbers, a
 * {@code timestamptz} with its offset), then encoded. Films another class inserts get higher ids
 * than the five seeded ones, so a page after a seeded film by {@code film_id} is the seeded films
 * that follow it; a title-ordered page picks the seeded rows out by id.
 *
 * <p>The decoder also reads the cursors the Graphitron 10 release candidates issued, so a client
 * that stored one keeps its place after the upgrade; one is built here the way those releases
 * built it, and pages like the JSON cursor for the same row.
 */
@ExecutionTier
@SuppressWarnings("unchecked")
class CursorFormatExecutionTest {

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.dsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private graphql.ExecutionResult executeRaw(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        return graphql.execute(input);
    }

    private Map<String, Object> execute(String query) {
        var result = executeRaw(query);
        assertThat(result.getErrors()).as("graphql errors: " + result.getErrors()).isEmpty();
        return result.getData();
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor) {
        return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    }

    /** The cursor Graphitron 9 issued for the row {@code condition} selects: its order columns' {@code jsonArray}, in SQL. */
    private static String graphitron9Cursor(org.jooq.Table<?> table, org.jooq.Condition condition, Field<?>... orderColumns) {
        String json = dsl.select(DSL.jsonArray(orderColumns)).from(table).where(condition).fetchSingle().value1().data();
        return encode(json);
    }

    private static List<Object> column(Map<String, Object> data, String field, String key) {
        var nodes = (List<Map<String, Object>>) ((Map<String, Object>) data.get(field)).get("nodes");
        return nodes.stream().map(n -> n.get(key)).toList();
    }

    private static Object bound(Field<?> field) {
        return ((Param<?>) field).getValue();
    }

    // ===== A Graphitron 9 cursor keeps its place =====

    @Test
    void graphitron9Cursor_overOneNumericColumn_pagesToTheRowsAfterIt() {
        String cursor = graphitron9Cursor(FILM, FILM.FILM_ID.eq(2), FILM.FILM_ID);
        assertThat(cursor).as("the encoding of [2]").isEqualTo("WzJd");
        var data = execute("{ filmsConnection(first: 2, after: \"" + cursor + "\") "
            + "{ nodes { title } pageInfo { endCursor } } }");
        assertThat(column(data, "filmsConnection", "title")).containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE");
        var pageInfo = (Map<String, Object>) ((Map<String, Object>) data.get("filmsConnection")).get("pageInfo");
        assertThat(pageInfo).as("the encoding of [4]").containsEntry("endCursor", "WzRd");
    }

    @Test
    void graphitron9Cursor_overATextAndANumericColumn_pagesToTheRowsAfterIt() {
        // TITLE is completed with FILM_ID, the primary key, so graphitron pages on exactly the
        // columns Graphitron 9 paged on.
        String cursor = graphitron9Cursor(FILM, FILM.FILM_ID.eq(2), FILM.TITLE, FILM.FILM_ID);
        assertThat(decode(cursor)).isEqualTo("[\"ACE GOLDFINGER\", 2]");
        var data = execute("{ filmsOrderedConnection(order: {field: TITLE}, first: 100, "
            + "after: \"" + cursor + "\") { nodes { filmId title } } }");
        var nodes = (List<Map<String, Object>>) ((Map<String, Object>) data.get("filmsOrderedConnection")).get("nodes");
        assertThat(nodes.stream().filter(n -> (Integer) n.get("filmId") <= 5).map(n -> n.get("title")).toList())
            .containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");
    }

    @Test
    void graphitron9Cursor_asBefore_pagesToTheRowsBeforeIt() {
        String cursor = graphitron9Cursor(FILM, FILM.FILM_ID.eq(4), FILM.FILM_ID);
        var data = execute("{ filmsConnection(last: 2, before: \"" + cursor + "\") { nodes { title } } }");
        assertThat(column(data, "filmsConnection", "title")).containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES");
    }

    @Test
    void graphitron9Cursor_overANumericCompositeKey_pagesToTheRowsAfterIt() {
        // film_actor's primary key (actor_id, film_id), the feed shape: numeric columns that
        // together identify a row. PostgreSQL renders the array with a space after the comma.
        String cursor = graphitron9Cursor(FILM_ACTOR, FILM_ACTOR.ACTOR_ID.eq(1).and(FILM_ACTOR.FILM_ID.eq(2)),
            FILM_ACTOR.ACTOR_ID, FILM_ACTOR.FILM_ID);
        assertThat(decode(cursor)).isEqualTo("[1, 2]");
        // Other classes may commit cast rows of their own, so the page is held to the two rows after
        // (1, 2) in key order as one snapshot holds them, the request read in that snapshot.
        SakilaDatabase.inSnapshot(snapshot -> {
            var result = graphql.execute(Graphitron.newExecutionInput(snapshot, "{}", "test-user")
                .query("{ filmActorsFaceted(first: 2, after: \"" + cursor + "\") { nodes { actorId filmId } } }").build());
            assertThat(result.getErrors()).isEmpty();
            var nodes = (List<Map<String, Object>>) ((Map<String, Object>) ((Map<String, Object>) result.getData())
                .get("filmActorsFaceted")).get("nodes");
            var expected = snapshot.fetch("select actor_id, film_id from film_actor where (actor_id, film_id) > (1, 2)"
                    + " order by actor_id, film_id limit 2")
                .map(r -> List.<Object>of(r.get(0, Integer.class), r.get(1, Integer.class)));
            assertThat(nodes).extracting(n -> List.of(n.get("actorId"), n.get("filmId")))
                .containsExactlyElementsOf(expected)
                .as("the seeded pair after (1, 2) heads the page").first().isEqualTo(List.of(1, 3));
        });
    }

    @Test
    void graphitron9Cursor_onAnOrderGraphitronCompletes_isRejected() {
        // Rental rate and title do not identify a film, so graphitron pages on rental_rate DESC,
        // title ASC, film_id ASC, and the two-element cursor Graphitron 9 issued fails arity. A
        // change that starts accepting it should break this on purpose.
        String cursor = graphitron9Cursor(FILM, FILM.FILM_ID.eq(3), FILM.RENTAL_RATE, FILM.TITLE);
        var result = executeRaw("{ filmsByRateDescTitleAsc(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"" + cursor + "\")");
    }

    @Test
    void graphitron9Timestamp_inOraclesRendering_bindsTheLocalDateTime() {
        // Oracle renders a DATE in JSON as a bare ISO string with no offset and no fraction.
        Field<?>[] seek = ConnectionHelper.decodeCursor(encode("[\"2024-01-01T00:00:00\"]"), List.of(FILM.LAST_UPDATE));
        assertThat(bound(seek[0])).isEqualTo(LocalDateTime.of(2024, 1, 1, 0, 0));
        seek = ConnectionHelper.decodeCursor(encode("[\"2024-01-01T10:11:12.123456\"]"), List.of(FILM.LAST_UPDATE));
        assertThat(bound(seek[0])).isEqualTo(LocalDateTime.of(2024, 1, 1, 10, 11, 12, 123_456_000));
    }

    // ===== A converter-backed order column =====
    // converter_id_change's key is (person_id, changed_at), changed_at a timestamptz the fixture's
    // UtcLocalDateTimeConverter maps to LocalDateTime. The cursor carries the database value, which
    // the column's database type parses; the LocalDateTime text it would otherwise carry does not.

    @Test
    void converterColumn_forward_pagesFromTheMidnightRowToTheSmallHoursRow() {
        var page1 = execute("{ converterIdChangesConnection(first: 1) { nodes { newValue } pageInfo { endCursor } } }");
        assertThat(column(page1, "converterIdChangesConnection", "newValue")).containsExactly("midnight");
        String endCursor = (String) ((Map<String, Object>) ((Map<String, Object>)
            page1.get("converterIdChangesConnection")).get("pageInfo")).get("endCursor");
        assertThat(decode(endCursor)).as("the database value, an OffsetDateTime at UTC")
            .isEqualTo("[1,\"2007-08-22T00:00:00.000000Z\"]");
        var page2 = execute("{ converterIdChangesConnection(first: 1, after: \"" + endCursor + "\") { nodes { newValue } } }");
        assertThat(column(page2, "converterIdChangesConnection", "newValue")).containsExactly("small hours");
    }

    @Test
    void converterColumn_backward_pagesFromTheSmallHoursRowToTheMidnightRow() {
        var page = execute("{ converterIdChangesConnection(first: 2) { edges { cursor node { newValue } } } }");
        var edges = (List<Map<String, Object>>) ((Map<String, Object>) page.get("converterIdChangesConnection")).get("edges");
        assertThat(edges).extracting(e -> ((Map<String, Object>) e.get("node")).get("newValue"))
            .containsExactly("midnight", "small hours");
        String smallHours = (String) edges.get(1).get("cursor");
        var before = execute("{ converterIdChangesConnection(last: 1, before: \"" + smallHours + "\") { nodes { newValue } } }");
        assertThat(column(before, "converterIdChangesConnection", "newValue")).containsExactly("midnight");
    }

    @Test
    void converterColumn_graphitron9Cursor_pagesToTheSmallHoursRow() {
        String cursor = graphitron9Cursor(CONVERTER_ID_CHANGE, CONVERTER_ID_CHANGE.NEW_VALUE.eq("midnight"),
            CONVERTER_ID_CHANGE.PERSON_ID, CONVERTER_ID_CHANGE.CHANGED_AT);
        assertThat(decode(cursor)).as("PostgreSQL's rendering, with its offset").startsWith("[1, \"2007-08-22T");
        var data = execute("{ converterIdChangesConnection(first: 1, after: \"" + cursor + "\") { nodes { newValue } } }");
        assertThat(column(data, "converterIdChangesConnection", "newValue")).containsExactly("small hours");
    }

    // ===== An enum order column =====
    // mpaa_rating's literals 'PG-13' and 'NC-17' are not Java names, so the generated constants
    // are PG_13 and NC_17. The cursor carries the literal, which is both the database's text and
    // what the column's DataType parses; the constant's name would parse as no rating at all.

    @Test
    void enumColumn_cursorCarriesTheLiteral_andPagesBackwardFromIt() {
        var data = execute("{ filmsOrderedConnection(order: {field: RATING}, first: 100) "
            + "{ edges { cursor node { filmId } } } }");
        var edges = (List<Map<String, Object>>) ((Map<String, Object>) data.get("filmsOrderedConnection")).get("edges");
        String nc17 = edges.stream().filter(e -> ((Map<String, Object>) e.get("node")).get("filmId").equals(3))
            .map(e -> (String) e.get("cursor")).findFirst().orElseThrow();
        assertThat(decode(nc17)).isEqualTo("[\"NC-17\",3]");
        assertThat(seededBefore(nc17)).containsExactly(2, 4, 1, 5);
    }

    @Test
    void enumColumn_graphitron9Cursor_pagesBackwardFromIt() {
        String cursor = graphitron9Cursor(FILM, FILM.FILM_ID.eq(3), FILM.RATING, FILM.FILM_ID);
        assertThat(decode(cursor)).isEqualTo("[\"NC-17\", 3]");
        assertThat(seededBefore(cursor)).containsExactly(2, 4, 1, 5);
    }

    /** The seeded films before {@code cursor} in rating order (G, PG, PG-13, R, NC-17, then film_id). */
    private List<Object> seededBefore(String cursor) {
        var data = execute("{ filmsOrderedConnection(order: {field: RATING}, last: 100, before: \"" + cursor + "\") "
            + "{ nodes { filmId } } }");
        return column(data, "filmsOrderedConnection", "filmId").stream().filter(id -> (Integer) id <= 5).toList();
    }

    // ===== A release-candidate cursor keeps its place =====

    /** The cursor a Graphitron 10 release candidate wrote: each value's toString(), U+0001 for NULL, joined by U+0000, standard Base64. */
    private static String releaseCandidateCursor(Object... values) {
        String text = Stream.of(values).map(v -> v == null ? "\u0001" : v.toString())
            .collect(Collectors.joining("\u0000"));
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void releaseCandidateCursor_overOneNumericColumn_pagesLikeTheJsonCursor_andIsAnsweredInJson() {
        String cursor = releaseCandidateCursor(2);
        assertThat(cursor).isEqualTo("Mg==");
        String query = "{ filmsConnection(first: 2, after: \"%s\") { nodes { title } pageInfo { endCursor } } }";
        var data = execute(query.formatted(cursor));
        assertThat(column(data, "filmsConnection", "title"))
            .isEqualTo(column(execute(query.formatted("WzJd")), "filmsConnection", "title"))
            .containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE");
        var pageInfo = (Map<String, Object>) ((Map<String, Object>) data.get("filmsConnection")).get("pageInfo");
        assertThat(pageInfo).as("the writer is unchanged").containsEntry("endCursor", "WzRd");
    }

    @Test
    void releaseCandidateCursor_overATextAndANumericColumn_pagesToTheRowsAfterIt() {
        String cursor = releaseCandidateCursor("ACE GOLDFINGER", 2);
        var data = execute("{ filmsOrderedConnection(order: {field: TITLE}, first: 100, "
            + "after: \"" + cursor + "\") { nodes { filmId title } } }");
        var nodes = (List<Map<String, Object>>) ((Map<String, Object>) data.get("filmsOrderedConnection")).get("nodes");
        assertThat(nodes.stream().filter(n -> (Integer) n.get("filmId") <= 5).map(n -> n.get("title")).toList())
            .containsExactly("ADAPTATION HOLES", "AFFAIR PREJUDICE", "AGENT TRUMAN");
    }

    @Test
    void releaseCandidateCursor_asBefore_pagesToTheRowsBeforeIt() {
        String cursor = releaseCandidateCursor(4);
        assertThat(cursor).isEqualTo("NA==");
        var data = execute("{ filmsConnection(last: 2, before: \"" + cursor + "\") { nodes { title } } }");
        assertThat(column(data, "filmsConnection", "title")).containsExactly("ACE GOLDFINGER", "ADAPTATION HOLES");
    }

    @Test
    void releaseCandidateCursor_withNullAndDateTokens_pagesLikeTheJsonCursor() {
        // validity_period pages on (valid_to, period_id) two rows at a time: 3 6 | 1 4 | 8 2 | 5 7.
        assertThat(validityPeriodsAfter(releaseCandidateCursor(null, 2)))
            .isEqualTo(validityPeriodsAfter(encode("[null,2]")))
            .containsExactly(5, 7);
        assertThat(validityPeriodsAfter(releaseCandidateCursor(LocalDate.of(2026, 3, 1), 4)))
            .isEqualTo(validityPeriodsAfter(encode("[\"2026-03-01T00:00:00\",4]")))
            .containsExactly(8, 2);
    }

    private List<Object> validityPeriodsAfter(String cursor) {
        return column(execute("{ validityPeriodsByValidTo(after: \"" + cursor + "\") { nodes { periodId } } }"),
            "validityPeriodsByValidTo", "periodId");
    }

    @Test
    void releaseCandidateCursor_onAnEnumColumn_pagesBackwardLikeTheJsonCursor() {
        // Film 4 is rated G, a rating whose constant name is its literal, so the release candidates
        // could page from it.
        String cursor = releaseCandidateCursor(no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating.G, 4);
        assertThat(seededBefore(cursor)).isEqualTo(seededBefore(encode("[\"G\",4]"))).containsExactly(2);
    }

    @Test
    void releaseCandidateCursor_onAMultiTableConnection_pagesLikeTheJsonCursor() {
        String query = "{ displayNamedConnection(first: 3%s) { edges { node { __typename "
            + "... on DisplayPerson { personId } ... on DisplayAccount { accountId } } } pageInfo { endCursor } } }";
        var first = (Map<String, Object>) execute(query.formatted("")).get("displayNamedConnection");
        String endCursor = (String) ((Map<String, Object>) first.get("pageInfo")).get("endCursor");
        String cursor = releaseCandidateCursor(jsonElements(decode(endCursor)).toArray());
        assertThat(execute(query.formatted(", after: \"" + cursor + "\"")))
            .isEqualTo(execute(query.formatted(", after: \"" + endCursor + "\"")));
        var second = (Map<String, Object>) execute(query.formatted(", after: \"" + cursor + "\"")).get("displayNamedConnection");
        assertThat((List<?>) second.get("edges")).isNotEmpty();
    }

    /**
     * The elements of a JSON cursor over string and integer columns, each as its text: a string
     * unquoted (its only escapes here being a quote and a backslash), a number as written.
     */
    private static List<String> jsonElements(String json) {
        var elements = new ArrayList<String>();
        int i = 1;
        while (i < json.length() - 1) {
            var element = new StringBuilder();
            if (json.charAt(i) == '"') {
                for (i++; json.charAt(i) != '"'; i++) {
                    if (json.charAt(i) == '\\') i++;
                    element.append(json.charAt(i));
                }
                i++;
            } else {
                while (json.charAt(i) != ',' && json.charAt(i) != ']') element.append(json.charAt(i++));
            }
            elements.add(element.toString());
            i++;
        }
        return elements;
    }

    @Test
    void malformedReleaseCandidateCursor_surfacesTheClientError() {
        String cursor = releaseCandidateCursor("abc");
        assertThat(cursor).isEqualTo("YWJj");
        var result = executeRaw("{ filmsConnection(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
        assertThat(result.getErrors()).isNotEmpty();
        assertThat(result.getErrors().get(0).getMessage())
            .isEqualTo("cursor is not valid (was: \"YWJj\")")
            .doesNotContain("An error occurred. Reference:");
    }

    // ===== The emitted format =====

    @Test
    void endCursor_isAUrlSafeUnpaddedCompactJsonArray() {
        var data = execute("{ filmsOrderedConnection(order: {field: TITLE}, first: 1) "
            + "{ pageInfo { endCursor } } }");
        String endCursor = (String) ((Map<String, Object>) ((Map<String, Object>)
            data.get("filmsOrderedConnection")).get("pageInfo")).get("endCursor");
        assertThat(endCursor).doesNotContain("=", "+", "/");
        assertThat(decode(endCursor)).isEqualTo("[\"ACADEMY DINOSAUR\",1]");
    }

    @Test
    void dateAndNullElements_areWrittenInOraclesForm_andPageOn() {
        // validity_period pages on (valid_to, period_id) two rows at a time: 3 6 | 1 4 | 8 2 | 5 7,
        // valid_to a date that is NULL for periods 2, 5 and 7.
        var cursors = new ArrayList<String>();
        var ids = new ArrayList<Object>();
        String after = null;
        do {
            var data = execute("{ validityPeriodsByValidTo" + (after == null ? "" : "(after: \"" + after + "\")")
                + " { nodes { periodId } pageInfo { endCursor hasNextPage } } }");
            ids.addAll(column(data, "validityPeriodsByValidTo", "periodId"));
            var pageInfo = (Map<String, Object>) ((Map<String, Object>) data.get("validityPeriodsByValidTo")).get("pageInfo");
            after = (Boolean) pageInfo.get("hasNextPage") ? (String) pageInfo.get("endCursor") : null;
            if (after != null) cursors.add(after);
        } while (after != null);
        assertThat(ids).containsExactly(3, 6, 1, 4, 8, 2, 5, 7);
        assertThat(cursors).extracting(CursorFormatExecutionTest::decode).containsExactly(
            "[\"2026-01-01T00:00:00\",6]", "[\"2026-03-01T00:00:00\",4]", "[null,2]");
    }

    @Test
    void pathSortKey_overANumericColumn_isWrittenBare() {
        // filmsByOriginalLanguageId pages on the related language.language_id, carried under a
        // reserved alias around the sort-key expression; the alias keeps the column's numeric
        // type. Film 5 is the one film in language 1.
        var data = execute("{ filmsByOriginalLanguageId(first: 1) { nodes { filmId } pageInfo { endCursor } } }");
        assertThat(column(data, "filmsByOriginalLanguageId", "filmId")).containsExactly(5);
        String endCursor = (String) ((Map<String, Object>) ((Map<String, Object>)
            data.get("filmsByOriginalLanguageId")).get("pageInfo")).get("endCursor");
        assertThat(decode(endCursor)).isEqualTo("[1,5]");
    }

    @Test
    void allStringCursor_pagesLikeTheBareOne() {
        // The JSON reading takes a string element for a numeric column: ["4"] reads like [4].
        String query = "{ filmsConnection(first: 1, after: \"%s\") { nodes { title } } }";
        assertThat(decode("WyI0Il0")).isEqualTo("[\"4\"]");
        assertThat(column(execute(query.formatted("WyI0Il0")), "filmsConnection", "title"))
            .isEqualTo(column(execute(query.formatted("WzRd")), "filmsConnection", "title"))
            .containsExactly("AGENT TRUMAN");
    }

    @Test
    void decodeCursor_unescapesEveryJsonEscape() {
        String json = "[\"a\\\"b\\\\c\\u0000d\\ud83d\\ude00\\/\\n\"]";
        Field<?>[] seek = ConnectionHelper.decodeCursor(encode(json), List.of(FILM.TITLE));
        assertThat(bound(seek[0])).isEqualTo("a\"b\\c\u0000d😀/\n");
    }

    @Test
    void decodeCursor_readsANullElementAsATypedNull() {
        Field<?>[] seek = ConnectionHelper.decodeCursor(encode("[null, 1]"), List.of(FILM.TITLE, FILM.FILM_ID));
        assertThat(bound(seek[0])).isNull();
        assertThat(seek[0].getDataType().getType()).isEqualTo(String.class);
        assertThat(bound(seek[1])).isEqualTo(1);
    }

    // ===== Malformed input stays a client error =====

    @Test
    void malformedCursor_surfacesTheClientError() {
        for (String json : List.of(
                "{\"typeName\":\"Film\",\"fields\":[1]}",
                "[[1]]",
                "[1]x",
                "[\"abc",
                "[\"a\\u00",
                "[\"a\\q\"]",
                "[01]",
                "[1,]",
                "[tru]")) {
            String cursor = encode(json);
            var result = executeRaw("{ filmsConnection(first: 2, after: \"" + cursor + "\") { nodes { title } } }");
            assertThat(result.getErrors()).as(json).isNotEmpty();
            assertThat(result.getErrors().get(0).getMessage()).as(json)
                .isEqualTo("cursor is not valid (was: \"" + cursor + "\")")
                .doesNotContain("An error occurred. Reference:");
        }
    }
}

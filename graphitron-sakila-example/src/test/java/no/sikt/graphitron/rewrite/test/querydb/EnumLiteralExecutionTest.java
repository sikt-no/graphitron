package no.sikt.graphitron.rewrite.test.querydb;

import graphql.GraphQL;
import no.sikt.graphitron.generated.Graphitron;
import no.sikt.graphitron.rewrite.test.EachTestRolledBack;
import no.sikt.graphitron.rewrite.test.SakilaDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.ContentKind;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.rewrite.test.jooq.public_.Tables.CONTENT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code String} or {@code ID} field over a database enum column answers the value the database
 * stores, against a real PostgreSQL database: film 3 is rated {@code NC-17}, which the jOOQ-generated
 * constant spells {@code NC_17}, so every way a column's value reaches such a field without passing
 * through SQL is read on film 3. The GraphQL enum field {@code Film.rating: MpaaRating} keeps answering
 * the enum value's name {@code NC_17}.
 */
@ExecutionTier
@ExtendWith(EachTestRolledBack.class)
@SuppressWarnings("unchecked")
class EnumLiteralExecutionTest {

    private static final String STORED = "NC-17";
    private static final String CONSTANT = "NC_17";

    @AutoClose
    static DSLContext dsl;
    static GraphQL graphql;

    @BeforeAll
    static void startDatabase() {
        dsl = SakilaDatabase.rolledBackDsl();
        graphql = Graphitron.newGraphQL().build();
    }

    private Map<String, Object> execute(String query) {
        var input = Graphitron.newExecutionInput(dsl, "{}", "test-user").query(query).build();
        var result = graphql.execute(input);
        assertThat(result.getErrors()).isEmpty();
        return result.getData();
    }

    /** Film 3, carrying {@code selection}. */
    private Map<String, Object> film3(String selection) {
        var films = (List<Map<String, Object>>) execute("{ filmById(film_id: [\"3\"]) { " + selection + " } }")
            .get("filmById");
        assertThat(films).hasSize(1);
        return films.get(0);
    }

    /** Language 1, English, whose films include film 3 and film 1, carrying {@code selection}. */
    private Map<String, Object> language1(String selection) {
        return (Map<String, Object>) execute("{ languageBySingleKey(language_id: 1) { " + selection + " } }")
            .get("languageBySingleKey");
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        return (Map<String, Object>) parent.get(key);
    }

    @Test
    void aNestedFieldOverTheColumnAnswersTheStoredValue_asStringAndAsId() {
        var film = film3("rating sameRowNested { rating ratingId }");
        assertThat(child(film, "sameRowNested"))
            .containsEntry("rating", STORED)
            .containsEntry("ratingId", STORED);
        assertThat(film).as("the GraphQL enum field").containsEntry("rating", CONSTANT);
    }

    @Test
    void aFieldThroughAReferenceAnswersTheStoredValue() {
        // Inventory 3 holds film 3.
        var inventories = (List<Map<String, Object>>) execute("{ inventoryById(inventory_id: [3]) { filmRating } }")
            .get("inventoryById");
        assertThat(inventories).singleElement().satisfies(i -> assertThat(i).containsEntry("filmRating", STORED));
    }

    /** No seeded content row is film 3's, so this test writes one; its transaction rolls it back. */
    @Test
    void aDiscriminatedParticipantsReferenceAnswersTheStoredValue() {
        int contentId = dsl.insertInto(CONTENT)
            .set(CONTENT.CONTENT_TYPE, ContentKind.FILM)
            .set(CONTENT.TITLE, "ADAPTATION HOLES (enum literal)")
            .set(CONTENT.FILM_ID, 3)
            .returningResult(CONTENT.CONTENT_ID)
            .fetchOne().value1();
        var contents = (List<Map<String, Object>>) execute(
            "{ allContent { contentId ... on FilmContent { rating ratingText } } }").get("allContent");
        var written = contents.stream().filter(c -> Integer.valueOf(contentId).equals(c.get("contentId")))
            .findFirst().orElseThrow();
        assertThat(written).containsEntry("ratingText", STORED).containsEntry("rating", CONSTANT);
    }

    @Test
    void aRecordAServiceReturnsAnswersTheStoredValue_directlyAndHeldByAPlainObject() {
        var films = (List<Map<String, Object>>) execute("{ enumLiteralFilms(ids: [3]) { rating ratingId } }")
            .get("enumLiteralFilms");
        assertThat(films).singleElement().satisfies(f -> assertThat(f)
            .containsEntry("rating", STORED).containsEntry("ratingId", STORED));
        var shelves = (List<Map<String, Object>>) execute("{ enumLiteralShelves(ids: [3]) { film { rating } } }")
            .get("enumLiteralShelves");
        assertThat(shelves).singleElement().satisfies(s -> assertThat(child(s, "film")).containsEntry("rating", STORED));
    }

    @Test
    void aConstructedRecordsSlotAnswersTheStoredValue() {
        var films = (List<Map<String, Object>>) execute("{ constructFilms { title rated { rating } } }")
            .get("constructFilms");
        var film = films.stream().filter(f -> "ADAPTATION HOLES".equals(f.get("title"))).findFirst().orElseThrow();
        assertThat(child(film, "rated")).containsEntry("rating", STORED);
    }

    @Test
    void aPivotOverTheColumnAnswersTheStoredValue_throughIdAndStringSlots() {
        var language = language1("ratingIdsByTitle { ADAPTATION ACADEMY } ratingTextsByTitle { ADAPTATION ACADEMY }");
        assertThat(child(language, "ratingIdsByTitle")).containsEntry("ADAPTATION", STORED).containsEntry("ACADEMY", "PG");
        assertThat(child(language, "ratingTextsByTitle")).containsEntry("ADAPTATION", STORED).containsEntry("ACADEMY", "PG");
    }

    /**
     * One type returned by a pivot over a text column and nested over the enum column: whichever use
     * the generator meets first, the nested field answers the stored value and the slot its text.
     */
    @Test
    void aTypeSharedByAPivotOverTextAndANestedFieldOverTheEnum_answersTheStoredValue() {
        var film = film3("enumLiteralPivotFirst { rating } enumLiteralNestSecond { rating }");
        assertThat(child(film, "enumLiteralNestSecond")).containsEntry("rating", STORED);
        assertThat(child(film, "enumLiteralPivotFirst")).as("film 3's Bokmål title, text passed through")
            .containsEntry("rating", "TILPASNINGSHOL");
    }

    /** The other way round: a nested field over a text column, and a pivot over the enum column. */
    @Test
    void aTypeSharedByANestedFieldOverTextAndAPivotOverTheEnum_answersTheStoredValue() {
        assertThat(child(film3("enumLiteralNestFirst { text_rating }"), "enumLiteralNestFirst"))
            .as("film.text_rating, a varchar").containsEntry("text_rating", STORED);
        assertThat(child(language1("enumLiteralPivotSecond { text_rating }"), "enumLiteralPivotSecond"))
            .as("film.rating of ADAPTATION HOLES").containsEntry("text_rating", STORED);
    }
}

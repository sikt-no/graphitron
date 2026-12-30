package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.SakilaExampleSchema;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link HeldReadQuery} over the sakila example's schema: the member a field is read by off the object
 * its parent holds, the object itself where it passes through, and the fields it leaves to others.
 */
@PipelineTier
class HeldReadQueryTest {

    private static final String SERVICES = "no.sikt.graphitron.rewrite.test.services.";

    private static final String TABLES = "no.sikt.graphitron.rewrite.test.jooq.public_.Tables";

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static HeldReadQuery.Rows reads;

    @BeforeAll
    static void read() throws Exception {
        reads = SakilaExampleSchema.read(graph -> HeldReadQuery.read(graph.handle()));
    }

    @Test
    void aFieldIsReadByItsMemberOffTheClassItsParentHolds() {
        assertThat(reads.at("TranslationSummary", "note")).isNotEmpty().allSatisfy(o -> {
            assertThat(o.value()).isEqualTo(new Value.Member(SERVICES + "TranslationSummary", "note"));
            assertThat(o.outcome()).isFalse();
        });
        assertThat(reads.at("SetterShapeFilmReviewPayload", "reviewId")).isNotEmpty().allSatisfy(o -> {
            assertThat(o.value()).isEqualTo(
                new Value.Member(SERVICES + "SetterShapeFilmReviewPayload", "getReviewId"));
            assertThat(o.outcome()).as("the mutation catches into it").isTrue();
        });
    }

    @Test
    void anObjectWithNoMemberOfTheFieldsNamePassesThrough() {
        assertThat(reads.at("FilmsWithActorsNonNullPayload", "results")).isNotEmpty().allSatisfy(o -> {
            assertThat(o.value()).isEqualTo(new Value.Itself());
            assertThat(o.outcome()).isTrue();
            assertThat(o.nonNullList()).isTrue();
        });
        assertThat(reads.at("FilmsWithActorsBarePayload", "results")).isNotEmpty()
            .allSatisfy(o -> assertThat(o.value()).isEqualTo(new Value.Itself()))
            .extracting(Occurrence::outcome).as("the payload has no errors field").containsOnly(false);
    }

    @Test
    void aRecordIsReadByItsColumnAndItsOwnIdWhoeverHoldsIt() {
        // filmKeySummaries' objects hold the record, enumLiteralFilms hands it over and enumLiteralShelves' hold it.
        assertThat(reads.at("FilmKeyRow", "title")).isNotEmpty().allSatisfy(o -> assertThat(o.value())
            .isEqualTo(new Value.Column(TABLES, "FILM", "TITLE", new HeldReadQuery.Answer.Direct())));
        assertThat(reads.at("FilmRatingRow", "rating")).extracting(Occurrence::coordinate)
            .contains("Query.enumLiteralFilms.rating", "Query.enumLiteralShelves.film.rating");
        assertThat(reads.at("FilmRatingRow", "rating")).allSatisfy(o -> assertThat(o.value())
            .isEqualTo(new Value.Column(TABLES, "FILM", "RATING", new HeldReadQuery.Answer.DatabaseLiteral())));
        assertThat(reads.at("FilmKeyRow", "filmRef")).isNotEmpty().allSatisfy(o -> assertThat(o.value())
            .isInstanceOfSatisfying(Value.Id.class, id -> assertThat(id.node().typeName()).isEqualTo("Film")));
    }

    @Test
    void aRecordPassesThroughToAnObjectNestedInIt() throws Exception {
        assertThat(FACTS.read("scenarios/field-key-row", graph -> HeldReadQuery.read(graph.handle()))
            .at("FilmBox", "details")).isNotEmpty()
            .allSatisfy(o -> assertThat(o.value()).isEqualTo(new Value.Itself()));
    }

    @Test
    void aFieldNestedInRecordsOfTwoTablesReadsEachItsOwnColumn() throws Exception {
        var rows = FACTS.read("undecided/nested-in-records-of-two-tables", graph -> HeldReadQuery.read(graph.handle()));
        assertThat(rows.at("LanguageStamp", "languageId")).extracting(Occurrence::coordinate, Occurrence::value)
            .containsExactly(
                tuple("Query.filmStamped.stamp.deep.languageId",
                    new Value.Column(TABLES, "FILM", "LANGUAGE_ID", new HeldReadQuery.Answer.Direct())),
                tuple("Query.languagesStamped.stamp.deep.languageId",
                    new Value.Column(TABLES, "LANGUAGE", "LANGUAGE_ID", new HeldReadQuery.Answer.Direct())));
        assertThat(rows.readsAlike("LanguageStamp", "languageId")).isFalse();
        assertThat(rows.readsAlike("FilmStamp", "deep")).isTrue();
    }

    @Test
    void aTypeAlsoReadOffARowAndAFieldReadingRowsHaveNone() {
        // TranslatedTexts is read off a @pivot's row as well as off a record handed over.
        assertThat(reads.at("TranslatedTexts", "en")).isEmpty();
        // Read by the key of the record the object holds.
        assertThat(reads.at("FilmReviewWithFilmPayload", "film")).isEmpty();
    }

    @Test
    void aFieldWithArgumentsHasNoneAGetterBeingFreeToTakeThem() throws Exception {
        assertThat(FACTS.read("undecided/type-backing", graph -> HeldReadQuery.read(graph.handle()))
            .byType().get("Shelf"))
            .as("byKey reads a no-argument getter, lookup's takes the key").containsOnlyKeys("title");
    }

    @Test
    void aConstructFieldIsNotTheObjectItIsBuiltOff() throws Exception {
        assertThat(FACTS.read("scenarios/construct-object-parent", graph -> HeldReadQuery.read(graph.handle()))
            .byType().get("LanguageHolder")).containsOnlyKeys("label");
    }
}

package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.SakilaExampleSchema;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link HeldReadQuery} over the sakila example's schema: the member a field is read by off the object
 * its parent holds, the getter taking its arguments, the object itself where it passes through, the ids
 * and the errors of what a producer hands over, and the fields it leaves to others.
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
        reads = SakilaExampleSchema.read(graph -> HeldReadQuery.read(graph.handle(),
            ProjectionQuery.read(graph.handle()).values(), ConstructEmission.read(graph.handle())));
    }

    @Test
    void aFieldIsReadByItsMemberOffTheClassItsParentHolds() {
        assertThat(reads.at("TranslationSummary", "note")).isNotEmpty().allSatisfy(o -> {
            assertThat(o.value()).isEqualTo(member("TranslationSummary", "note"));
            assertThat(o.outcome()).isFalse();
        });
        assertThat(reads.at("SetterShapeFilmReviewPayload", "reviewId")).isNotEmpty().allSatisfy(o -> {
            assertThat(o.value()).isEqualTo(
                member("SetterShapeFilmReviewPayload", "getReviewId"));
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
            .isEqualTo(new Value.Column(TABLES, "FILM", "TITLE", "title", new HeldReadQuery.Answer.Direct())));
        assertThat(reads.at("FilmRatingRow", "rating")).extracting(Occurrence::coordinate)
            .contains("Query.enumLiteralFilms.rating", "Query.enumLiteralShelves.film.rating");
        assertThat(reads.at("FilmRatingRow", "rating")).allSatisfy(o -> assertThat(o.value())
            .isEqualTo(new Value.Column(TABLES, "FILM", "RATING", "rating", new HeldReadQuery.Answer.DatabaseLiteral())));
        var film = new Value.Id("encodeFilm", TABLES, "FILM", java.util.List.of("FILM_ID"));
        assertThat(reads.at("FilmKeyRow", "filmRef")).extracting(Occurrence::coordinate, Occurrence::value)
            .as("the one of each record handed over, and the held record's")
            .containsExactlyInAnyOrder(tuple("Query.filmKeyHanded.filmRef", new Value.HandedId(film, false)),
                tuple("Query.filmKeySummaries.film.filmRef", film));
        assertThat(HeldReadEmitter.light(reads.at("FilmKeyRow", "filmRef"))).isFalse();
    }

    @Test
    void theErrorsAreWhatTheServiceThrewOrTheHeldObjectsOwn() {
        assertThat(reads.at("FilmRefusedLookupPayload", "errors")).extracting(Occurrence::coordinate, Occurrence::value)
            .containsExactlyInAnyOrder(tuple("Query.filmLookupRefused.errors", new Value.Errors()),
                tuple("Query.filmLookupReport.lookup.errors", member("FilmRefusedLookupPayload", "errors")));
    }

    @Test
    void theIdOfTheNodeAHeldRecordsForeignKeyNamesIsPackedFromTheKey() {
        assertThat(reads.at("FilmSpokenRow", "languageRef")).extracting(Occurrence::value).containsExactly(
            new Value.Id("encodeLanguageNode", TABLES, "FILM", java.util.List.of("LANGUAGE_ID")));
    }

    @Test
    void aRecordPassesThroughToAnObjectNestedInIt() throws Exception {
        assertThat(FACTS.read("scenarios/field-key-row", graph -> HeldReadQuery.read(graph.handle()))
            .at("FilmBox", "details")).isNotEmpty()
            .allSatisfy(o -> assertThat(o.value()).isEqualTo(new Value.Itself()));
    }

    @Test
    void aFieldNestedInRecordsOfTwoTablesReadsEachItsOwnColumn() throws Exception {
        var rows = FACTS.read("scenarios/nested-in-records-of-two-tables", graph -> HeldReadQuery.read(graph.handle()));
        assertThat(rows.at("LanguageStamp", "languageId")).extracting(Occurrence::coordinate, Occurrence::value)
            .containsExactly(
                tuple("Query.filmStamped.stamp.deep.languageId",
                    new Value.Column(TABLES, "FILM", "LANGUAGE_ID", "language_id", new HeldReadQuery.Answer.Direct())),
                tuple("Query.languagesStamped.stamp.deep.languageId",
                    new Value.Column(TABLES, "LANGUAGE", "LANGUAGE_ID", "language_id", new HeldReadQuery.Answer.Direct())));
        assertThat(HeldReadEmitter.light(rows.at("LanguageStamp", "languageId"))).isFalse();
        assertThat(HeldReadEmitter.light(rows.at("FilmStamp", "deep"))).isTrue();
    }

    @Test
    void aFieldOfATypeAlsoNestedInASelectedRowIsReadOffBoth() {
        // TranslatedTexts is a @pivot's row, a row of a table and a record handed over.
        assertThat(reads.at("TranslatedTexts", "en")).extracting(Occurrence::row, Occurrence::value).contains(
            tuple(false, member("PivotTexts", "en")),
            tuple(true, new Value.Slot("en", new HeldReadQuery.Answer.Direct())));
        assertThat(HeldReadEmitter.light(reads.at("TranslatedTexts", "en"))).isTrue();
    }

    @Test
    void aRecordOfNoTableIsReadByTheFieldsName() throws Exception {
        var rows = FACTS.read("scenarios/record-read-by-name", graph -> HeldReadQuery.read(graph.handle()));
        assertThat(rows.at("UntypedFilm", "rating")).extracting(Occurrence::value)
            .containsExactly(new Value.Slot("text_rating", new HeldReadQuery.Answer.KnownName("TextRating")));
        assertThat(rows.at("UntypedFilmRef", "name")).extracting(Occurrence::value)
            .containsExactly(new Value.Slot("title", new HeldReadQuery.Answer.DatabaseLiteral()));
        assertThat(rows.at("UntypedFilmRef", "film")).singleElement().satisfies(o -> assertThat(o.value())
            .isInstanceOfSatisfying(Value.SlotId.class, id -> assertThat(id.id().helper()).isEqualTo("encodeFilm")));
    }

    @Test
    void aFieldReadingRowsHasNone() {
        // Read by the key of the record the object holds.
        assertThat(reads.at("FilmReviewWithFilmPayload", "film")).isEmpty();
    }

    @Test
    void aFieldWithArgumentsIsReadByTheGetterTakingThem() throws Exception {
        var shelf = FACTS.read("undecided/type-backing", graph -> HeldReadQuery.read(graph.handle())).byType().get("Shelf");
        assertThat(shelf).containsOnlyKeys("byKey", "lookup", "title");
        assertThat(shelf.get("byKey")).as("its argument is no getter's, and the member takes none")
            .allSatisfy(o -> assertThat(o.value()).isEqualTo(member("FilmShelf", "getByKey")));
        assertThat(shelf.get("lookup")).allSatisfy(o -> {
            assertThat(o.value()).isInstanceOfSatisfying(Value.Getter.class,
                getter -> assertThat(getter.method()).isEqualTo("getLookup"));
            assertThat(o.fills().orElseThrow().row().fills()).extracting(FillQuery.Fill::fill).containsExactly("ARGUMENT");
        });
    }

    @Test
    void aConstructFieldIsNotTheObjectItIsBuiltOff() throws Exception {
        assertThat(FACTS.read("scenarios/construct-object-parent", graph -> HeldReadQuery.read(graph.handle()))
            .byType().get("LanguageHolder")).containsOnlyKeys("label");
    }

    private static Value member(String className, String method) {
        return new Value.Member(SERVICES + className, method, Optional.empty());
    }
}

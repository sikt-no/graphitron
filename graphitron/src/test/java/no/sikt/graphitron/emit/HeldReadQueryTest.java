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

/**
 * {@link HeldReadQuery} over the sakila example's schema: the member a field is read by off the object
 * its parent holds, the object itself where it passes through, and the fields it leaves to others.
 */
@PipelineTier
class HeldReadQueryTest {

    private static final String SERVICES = "no.sikt.graphitron.rewrite.test.services.";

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

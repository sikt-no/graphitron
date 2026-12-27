package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a write's payload field answers where its path steps through a routine called with the field's
 * argument, emitted from the store's load of it over the {@code scenarios/write-payload-step-arguments}
 * fact document and run against PostgreSQL ({@link HandedLoadHarness}): the argument reaches the
 * routine's parameter as the store's extraction says, an MpaaRating as the generated enum's constant,
 * a list of them as an array of constants, and a list of ints as an int array.
 */
@ExecutionTier
class WritePayloadStepArgumentExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static HandedLoadHarness loads;

    @BeforeAll
    static void emit() throws Exception {
        HandedLoadHarness.Read read =
            FACTS.read("scenarios/write-payload-step-arguments", graph -> HandedLoadHarness.Read.of(graph.handle()));
        loads = HandedLoadHarness.compile("writepayloadsteparguments", List.of(read));
    }

    @AfterAll
    static void close() {
        if (loads != null) loads.close();
    }

    private static FilmRecord film(int id) {
        var r = new FilmRecord();
        r.set(Tables.FILM.FILM_ID, id);
        return r;
    }

    /**
     * The film ids the load {@code name} answers for film 1 written, the field's arguments
     * {@code arguments}: the one parent's answer, the row written its one record, as the field's
     * frame hands its key to its loader.
     */
    private static List<Object> filmIds(String name, Map<String, Object> arguments) {
        return loads.rows(name, TestDatabase.dsl(), arguments, List.of(film(1))).stream()
            .map(r -> r.get(Tables.FILM.FILM_ID.getName())).toList();
    }

    private static List<Integer> rated(MpaaRating... ratings) {
        return TestDatabase.dsl().select(Tables.FILM.FILM_ID).from(Tables.FILM)
            .where(Tables.FILM.RATING.in(ratings)).orderBy(Tables.FILM.FILM_ID).fetch(Tables.FILM.FILM_ID);
    }

    @Test
    void theStoresLoadsAreTheOnesTheEmitterRenders() {
        assertThat(loads.loads()).containsOnlyKeys("retitleFilm_film", "retitleFilm_ratedFilms", "retitleFilm_anyRatedFilms",
            "retitleFilm_filmsByIds");
    }

    @Test
    void anEnumArgumentReachesTheRoutineAsTheConstantOfItsName() {
        assertThat(rated(MpaaRating.NC_17)).isNotEmpty();
        assertThat(filmIds("retitleFilm_ratedFilms", Map.of("rating", "NC_17")))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.NC_17));
        assertThat(filmIds("retitleFilm_ratedFilms", Map.of("rating", "G")))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.G));
    }

    @Test
    void aListOfEnumValuesReachesTheRoutineAsAnArrayOfConstants() {
        assertThat(filmIds("retitleFilm_anyRatedFilms", Map.of("ratings", List.of("G", "NC_17"))))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.G, MpaaRating.NC_17));
    }

    @Test
    void aListOfIntsReachesTheRoutineAsAnArray() {
        assertThat(filmIds("retitleFilm_filmsByIds", Map.of("ids", List.of(2, 4))))
            .containsExactlyInAnyOrder(2, 4);
    }
}

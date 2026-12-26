package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a write's payload field answers where its path steps through a routine called with the field's
 * argument, emitted from the store's lift of it over the {@code scenarios/write-payload-step-arguments}
 * fact document and run against PostgreSQL: the argument reaches the routine's parameter as the
 * store's extraction says, an MpaaRating as the generated enum's constant, a list of them as an array
 * of constants, and a list of ints as an int array.
 */
@ExecutionTier
class WritePayloadStepArgumentExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "writepayloadsteparguments";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> lifts;

    @BeforeAll
    static void emit() throws Exception {
        var rows = FACTS.read("scenarios/write-payload-step-arguments", graph -> LiftQuery.children(graph.handle()));
        var selection = ClassName.get(PACKAGE, "SelectionOccurrences");
        var host = TypeSpec.classBuilder("Lifts").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var row : rows) {
            units.putIfAbsent(PACKAGE + "." + row.targetType(),
                LiftEmitterPipelineTest.projectionStub(row.targetType()));
            host.addMethod(LiftEmitter.lift(row, row.coordinate().replace("Mutation.", "").replace(".", "_"),
                ClassName.get(PACKAGE, row.targetType()), selection));
        }
        units.put(PACKAGE + ".Lifts", host.build());
        units.put(PACKAGE + ".SelectionOccurrences", LiftEmitterPipelineTest.selectionStub());
        harness = EmittedCodeHarness.compile(units);
        lifts = Arrays.stream(harness.load(PACKAGE + ".Lifts").getDeclaredMethods())
            .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
            .collect(Collectors.toMap(Method::getName, Function.identity()));
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static FilmRecord film(int id) {
        var r = new FilmRecord();
        r.set(Tables.FILM.FILM_ID, id);
        return r;
    }

    /**
     * The film ids the lift {@code name} answers for film 1 written, the field's arguments
     * {@code arguments}: the one parent's answer, the row written its one record, as the field's
     * fetcher hands it to its loader.
     */
    @SuppressWarnings("unchecked")
    private static List<Object> filmIds(String name, Map<String, Object> arguments) throws Exception {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .arguments(arguments).build();
        var answers = (List<List<Record>>) lifts.get(name).invoke(null, env, TestDatabase.dsl(),
            List.of(List.of(film(1))));
        return answers.get(0).stream().map(r -> r.get(Tables.FILM.FILM_ID.getName())).toList();
    }

    private static List<Integer> rated(MpaaRating... ratings) {
        return TestDatabase.dsl().select(Tables.FILM.FILM_ID).from(Tables.FILM)
            .where(Tables.FILM.RATING.in(ratings)).orderBy(Tables.FILM.FILM_ID).fetch(Tables.FILM.FILM_ID);
    }

    @Test
    void theStoresLiftsAreTheOnesTheEmitterRenders() {
        assertThat(lifts).containsOnlyKeys("retitleFilm_film", "retitleFilm_ratedFilms", "retitleFilm_anyRatedFilms",
            "retitleFilm_filmsByIds");
    }

    @Test
    void anEnumArgumentReachesTheRoutineAsTheConstantOfItsName() throws Exception {
        assertThat(rated(MpaaRating.NC_17)).isNotEmpty();
        assertThat(filmIds("retitleFilm_ratedFilms", Map.of("rating", "NC_17")))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.NC_17));
        assertThat(filmIds("retitleFilm_ratedFilms", Map.of("rating", "G")))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.G));
    }

    @Test
    void aListOfEnumValuesReachesTheRoutineAsAnArrayOfConstants() throws Exception {
        assertThat(filmIds("retitleFilm_anyRatedFilms", Map.of("ratings", List.of("G", "NC_17"))))
            .containsExactlyInAnyOrderElementsOf(rated(MpaaRating.G, MpaaRating.NC_17));
    }

    @Test
    void aListOfIntsReachesTheRoutineAsAnArray() throws Exception {
        assertThat(filmIds("retitleFilm_filmsByIds", Map.of("ids", List.of(2, 4))))
            .containsExactlyInAnyOrder(2, 4);
    }
}

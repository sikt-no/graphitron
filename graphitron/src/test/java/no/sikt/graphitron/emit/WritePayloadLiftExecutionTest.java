package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.InventoryRecord;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Record;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a write's payload field answers when its lift is emitted from the store's lift of it and run
 * against PostgreSQL, over the {@code scenarios/write-payload-lift} fact document. The field reads
 * after the write along its path from the rows written, as any lift after a load reads: a path
 * reaching one row unfiltered answers every row written in its own slot, in the order the rows were
 * written, a null where the read finds no row; a path reaching several answers the rows found, in the
 * order the rows were written and then by the terminal table's key.
 */
@ExecutionTier
class WritePayloadLiftExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "writepayloadlift";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> lifts;

    @BeforeAll
    static void emit() throws Exception {
        var rows = new ArrayList<>(FACTS.read("scenarios/write-payload-lift", graph -> LiftQuery.children(graph.handle())));
        // A path stepping through a routine, in a document of its own.
        rows.addAll(FACTS.read("scenarios/write-payload-lift-routine", graph -> LiftQuery.children(graph.handle())));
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

    private static final DataFetchingEnvironment ENV =
        DataFetchingEnvironmentImpl.newDataFetchingEnvironment().build();

    private static FilmRecord film(int id) {
        var r = new FilmRecord();
        r.set(Tables.FILM.FILM_ID, id);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static List<Record> lift(String name, List<? extends Record> written) throws Exception {
        return (List<Record>) lifts.get(name).invoke(null, ENV, TestDatabase.dsl(), written);
    }

    private static Record single(String name, Record written) throws Exception {
        return (Record) lifts.get(name).invoke(null, ENV, TestDatabase.dsl(), written);
    }

    @Test
    void theStoresLiftsAreTheOnesTheEmitterRenders() {
        assertThat(lifts).containsOnlyKeys("refileInventory_inventory", "refileInventory_film",
            "retitleFilms_films", "retitleFilms_originalLanguages", "retitleFilms_actors",
            "addFilmWithActors_film", "addFilmWithActors_actors", "renameCategory_category",
            "renameCategory_children", "retitleFilm_film", "retitleFilm_cast", "retitleFilm_castRecentFilms");
    }

    @Test
    void aFieldOfAnotherTableReadsTheRowTheWrittenRowPointsAt() throws Exception {
        var inventory = TestDatabase.dsl().selectFrom(Tables.INVENTORY).orderBy(Tables.INVENTORY.INVENTORY_ID)
            .limit(1).fetchOne();
        var written = new InventoryRecord();
        written.set(Tables.INVENTORY.INVENTORY_ID, inventory.getInventoryId());
        var lifted = single("refileInventory_film", written);
        assertThat(lifted.get(Tables.FILM.FILM_ID.getName())).isEqualTo(inventory.getFilmId());
    }

    @Test
    void aPathReachingOneRowAnswersEachRowWrittenInItsSlotInTheWritesOrder() throws Exception {
        // Film 1's original language is 3, film 4 has none, film 999999 is gone, film 2's is 2.
        assertThat(lift("retitleFilms_originalLanguages", List.of(film(1), film(4), film(999999), film(2))))
            .extracting(r -> r == null ? null : r.get(Tables.LANGUAGE.LANGUAGE_ID.getName()))
            .containsExactly(3, null, null, 2);
        assertThat(lift("retitleFilms_originalLanguages", List.of(film(2), film(1))))
            .extracting(r -> r.get(Tables.LANGUAGE.LANGUAGE_ID.getName()))
            .containsExactly(2, 3);
    }

    @Test
    void aPathReachingSeveralAnswersTheRowsFoundInTheWritesOrderThenByKey() throws Exception {
        var expected = new ArrayList<Integer>();
        for (int filmId : new int[] {2, 1}) {
            expected.addAll(TestDatabase.dsl().select(Tables.FILM_ACTOR.ACTOR_ID).from(Tables.FILM_ACTOR)
                .where(Tables.FILM_ACTOR.FILM_ID.eq(filmId)).orderBy(Tables.FILM_ACTOR.ACTOR_ID)
                .fetch(Tables.FILM_ACTOR.ACTOR_ID));
        }
        assertThat(expected).as("film 2's actors and film 1's, which the key alone would order otherwise")
            .hasSizeGreaterThan(2).isNotEqualTo(expected.stream().sorted().toList());
        assertThat(lift("retitleFilms_actors", List.of(film(2), film(999999), film(1))))
            .extracting(r -> r.get(Tables.ACTOR.ACTOR_ID.getName()))
            .containsExactlyElementsOf(expected);
    }

    @Test
    void aPathLeavingOnTheWrittenKeyBindsItWhereTheStepArrives() throws Exception {
        // The children of the category written are the rows whose parent_category_id is its key; a
        // lift reading the written row's own parent_category_id would answer its siblings instead.
        var parent = TestDatabase.dsl().select(Tables.CATEGORY.PARENT_CATEGORY_ID).from(Tables.CATEGORY)
            .where(Tables.CATEGORY.PARENT_CATEGORY_ID.isNotNull()).limit(1).fetchOne(Tables.CATEGORY.PARENT_CATEGORY_ID);
        var expected = TestDatabase.dsl().select(Tables.CATEGORY.CATEGORY_ID).from(Tables.CATEGORY)
            .where(Tables.CATEGORY.PARENT_CATEGORY_ID.eq(parent)).orderBy(Tables.CATEGORY.CATEGORY_ID)
            .fetch(Tables.CATEGORY.CATEGORY_ID);
        var written = TestDatabase.dsl().selectFrom(Tables.CATEGORY).where(Tables.CATEGORY.CATEGORY_ID.eq(parent))
            .fetchOne();
        assertThat(expected).isNotEmpty();
        assertThat(lift("renameCategory_children", List.of(written)))
            .extracting(r -> r.get(Tables.CATEGORY.CATEGORY_ID.getName()))
            .containsExactlyElementsOf(expected);
    }

    @Test
    void aPathSteppingThroughARoutineCallsItPerRowOfTheTableBeforeIt() throws Exception {
        // By hand from the seed: film 2's actors are 1 and 3, film 1's are 1 and 2. Actor 1 plays in
        // films 1 (86 minutes), 2 (48) and 3 (50), actor 2 in 1 and 4 (117), actor 3 in 2 and 5 (169).
        // films_for_actor(actor, 50) leaves film 2 out, so film 2 written reaches 1 and 3 through actor
        // 1 and 5 through actor 3, and film 1 written reaches 1 and 3 through actor 1 and 1 and 4
        // through actor 2: each record's rows by film_id, film 1 twice where two actors share it, and
        // the gone film nothing.
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .arguments(Map.of("minLength", 50)).build();
        @SuppressWarnings("unchecked")
        var lifted = (List<Record>) lifts.get("retitleFilm_castRecentFilms")
            .invoke(null, env, TestDatabase.dsl(), List.of(film(2), film(999999), film(1)));
        assertThat(lifted).extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(1, 3, 5, 1, 1, 3, 4);
    }
}

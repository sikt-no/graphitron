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
 * after the write, as a child of the rows written, each row its own parent's one record as the field's
 * fetcher hands them to its loader ({@link HandedChildEmitter}): it starts at the rows written, by their
 * key, and follows its path from them, as any lift after a load reads: a path reaching one row unfiltered answers every row written in its own
 * slot, in the order the rows were written, a null where the path reaches no row; a path reaching
 * several answers the rows found, in the order the rows were written and then by the terminal table's
 * key. A row written that is gone answers as a path reaching nothing does, with no path or along one.
 * A routine read's payload field, over {@code scenarios/root-routine-payload}, reads the same way.
 *
 * <p>A gone row is reached by handing the lift a key no row holds, as a row written and then deleted,
 * or hidden by row-level security, before the payload is read would hand it.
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
        // A routine read's payload field, re-reading the keys its routine's rows name.
        rows.addAll(FACTS.read("scenarios/root-routine-payload", graph -> LiftQuery.children(graph.handle())));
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

    /**
     * A list field's lift over {@code written}, each row written its own parent's one record, as the
     * field's fetcher hands them to its loader, the parents' answers in their order.
     */
    private static List<Record> lift(String name, List<? extends Record> written) throws Exception {
        return lift(name, ENV, written);
    }

    @SuppressWarnings("unchecked")
    private static List<Record> lift(String name, DataFetchingEnvironment env, List<? extends Record> written)
            throws Exception {
        var answers = (List<List<Record>>) lifts.get(name).invoke(null, env, TestDatabase.dsl(),
            written.stream().map(List::of).toList());
        var flat = new ArrayList<Record>();
        answers.forEach(flat::addAll);
        return flat;
    }

    /** A single field's lift over the one row written, its parent's. */
    @SuppressWarnings("unchecked")
    private static Record single(String name, Record written) throws Exception {
        return ((List<Record>) lifts.get(name).invoke(null, ENV, TestDatabase.dsl(), List.of(written))).get(0);
    }

    @Test
    void theStoresLiftsAreTheOnesTheEmitterRenders() {
        assertThat(lifts).containsOnlyKeys("refileInventory_inventory", "refileInventory_film",
            "retitleFilms_films", "retitleFilms_originalLanguages", "retitleFilms_actors",
            "addFilmWithActors_film", "addFilmWithActors_actors", "renameCategory_category",
            "renameCategory_children", "retitleFilm_film", "retitleFilm_cast", "retitleFilm_castRecentFilms",
            "Query_wrapped_films");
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
        // Film 1's original language is 3, film 4 has none, film 2's is 2.
        assertThat(lift("retitleFilms_originalLanguages", List.of(film(1), film(4), film(2))))
            .extracting(r -> r == null ? null : r.get(Tables.LANGUAGE.LANGUAGE_ID.getName()))
            .containsExactly(3, null, 2);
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
        assertThat(lift("retitleFilms_actors", List.of(film(2), film(1))))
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
        // through actor 2: each record's rows by film_id, film 1 twice where two actors share it.
        assertThat(castRecentFilms(50, film(2), film(1))).extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(1, 3, 5, 1, 1, 3, 4);
    }

    private static List<Record> castRecentFilms(int minLength, Record... written) throws Exception {
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .arguments(Map.of("minLength", minLength)).build();
        return lift("retitleFilm_castRecentFilms", env, List.of(written));
    }

    /** Film 999999 holds no row: the key a row written hands, gone before the payload is read. */
    private static final int GONE = 999999;

    /** What a slot holding no row reads as in {@link #values}, told apart from a row whose column is null. */
    private static final String NO_ROW = "no row";

    /** Each lifted row's value of {@code column}, a slot holding no row as {@link #NO_ROW}. */
    private static List<Object> values(List<Record> rows, org.jooq.Field<?> column) {
        return rows.stream().map(r -> r == null ? NO_ROW : r.get(column.getName())).toList();
    }

    @Test
    void aRowWrittenThatIsGoneIsAMissWithAnEmptyPath() throws Exception {
        // In its slot among the rows written, and alone in a field of one row.
        assertThat(values(lift("retitleFilms_films", List.of(film(1), film(GONE), film(2))), Tables.FILM.FILM_ID))
            .containsExactly(1, NO_ROW, 2);
        assertThat(single("addFilmWithActors_film", film(GONE))).isNull();
    }

    @Test
    void aRowWrittenThatIsGoneIsAMissAlongAPath() throws Exception {
        // A path reaching one row: a null in the gone row's slot, and a field of one row null. Inventory
        // 999999 holds no row either.
        assertThat(values(lift("retitleFilms_originalLanguages", List.of(film(1), film(GONE), film(2))),
            Tables.LANGUAGE.LANGUAGE_ID)).containsExactly(3, NO_ROW, 2);
        var goneInventory = new InventoryRecord();
        goneInventory.set(Tables.INVENTORY.INVENTORY_ID, GONE);
        assertThat(single("refileInventory_film", goneInventory)).isNull();
        // A path reaching several: the gone row adds nothing between the others' rows.
        var expected = new ArrayList<Integer>();
        for (int filmId : new int[] {2, 1}) {
            expected.addAll(TestDatabase.dsl().select(Tables.FILM_ACTOR.ACTOR_ID).from(Tables.FILM_ACTOR)
                .where(Tables.FILM_ACTOR.FILM_ID.eq(filmId)).orderBy(Tables.FILM_ACTOR.ACTOR_ID)
                .fetch(Tables.FILM_ACTOR.ACTOR_ID));
        }
        assertThat(values(lift("retitleFilms_actors", List.of(film(2), film(GONE), film(1))), Tables.ACTOR.ACTOR_ID))
            .containsExactlyElementsOf(expected);
    }

    @Test
    void aRowWrittenThatIsGoneIsAMissThroughARoutineStep() throws Exception {
        // The routine is called for the rows there and answers nothing for the gone one, alone or
        // between the others: the same rows as aPathSteppingThroughARoutineCallsItPerRowOfTheTableBeforeIt.
        assertThat(castRecentFilms(50, film(GONE))).isEmpty();
        assertThat(castRecentFilms(50, film(2), film(GONE), film(1)))
            .extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(1, 3, 5, 1, 1, 3, 4);
    }

    @Test
    void aRowFoundWhosePathReachesNothingIsTheAnswerNotAThrow() throws Exception {
        // Film 4 has no original language: a null in its slot. Category 3 has no children, and no film
        // of actor 1's or 2's runs 100000 minutes: no rows, beside the rows another record reaches.
        assertThat(lift("retitleFilms_originalLanguages", List.of(film(4))))
            .containsExactly((Record) null);
        var childless = TestDatabase.dsl().selectFrom(Tables.CATEGORY).where(Tables.CATEGORY.CATEGORY_ID.eq(3))
            .fetchOne();
        assertThat(lift("renameCategory_children", List.of(childless))).isEmpty();
        assertThat(castRecentFilms(100000, film(1))).isEmpty();
    }

    @Test
    void aRoutineReadsPayloadFieldReadsTheKeysItsRoutineNamedAndMissesOneGone() throws Exception {
        // The routine's rows name films by key; one naming no film is a miss at the re-read.
        assertThat(lift("Query_wrapped_films", List.of(film(2), film(1))))
            .extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(2, 1);
        assertThat(values(lift("Query_wrapped_films", List.of(film(2), film(GONE), film(1))), Tables.FILM.FILM_ID))
            .containsExactly(2, NO_ROW, 1);
    }
}

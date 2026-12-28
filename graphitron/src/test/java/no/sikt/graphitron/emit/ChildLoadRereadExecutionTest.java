package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.test.FactGraphs;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmActorRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.LanguageRecord;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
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
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ChildLoadEmitter#reread} run against PostgreSQL over the loads {@link ChildLoadQuery#lifts}
 * states for the {@code scenarios/service-lift} fact document's services: the rows stand in the order
 * the call handed its records back, whatever order the database reads in, one per record, and a record
 * that is null or whose row is gone is a null in its own slot. A composite key re-reads the same way,
 * and one record re-reads as its row or a null. Under an object, one record per parent re-reads as one
 * row per parent, and a list per parent scatters back to its parent in the call's order, a parent with
 * no list keeping none.
 */
@ExecutionTier
class ChildLoadRereadExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "liftrun";

    /** The services re-read here, and how each hands its records to the re-read. */
    private static final java.util.Map<String, ChildLoadEmitter.Handed> HANDED = java.util.Map.of(
        "Query.filmsByIds", ChildLoadEmitter.Handed.LIST,
        "Query.filmById", ChildLoadEmitter.Handed.ONE,
        "Query.filmActorsByIds", ChildLoadEmitter.Handed.LIST,
        "Film.languageByService", ChildLoadEmitter.Handed.ONE_PER_PARENT,
        "Film.castMembers", ChildLoadEmitter.Handed.LIST_PER_PARENT);

    private static EmittedCodeHarness harness;
    private static java.util.Map<String, Method> lifts;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<ChildLoadQuery.Load> loads, Set<String> roots) {}
        var read = FACTS.read("scenarios/service-lift", graph -> new Read(
            ChildLoadQuery.lifts(graph.handle(), HANDED.keySet()),
            FrameQuery.read(graph.handle()).stream().filter(FrameQuery.Row::root)
                .map(FrameQuery.Row::coordinate).collect(Collectors.toSet())));
        assertThat(read.loads()).extracting(ChildLoadQuery.Load::coordinate)
            .as("each service of the document re-reads its records")
            .containsExactlyInAnyOrderElementsOf(HANDED.keySet());
        var names = HandedLoadHarness.names(PACKAGE);
        var host = TypeSpec.classBuilder("Lifts").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var load : read.loads()) {
            var type = load.page().returnType();
            var handed = ChildLoadEmitter.Handed.of(read.roots().contains(load.coordinate()), load.list());
            assertThat(handed).as(load.coordinate()).isEqualTo(HANDED.get(load.coordinate()));
            units.putIfAbsent(PACKAGE + "." + type, EmissionStubs.projectionStub(type));
            var reread = ChildLoadEmitter.reread(load, names,
                load.coordinate().replace("Query.", "").replace(".", ""), handed);
            host.addMethod(reread.body());
            reread.helpers().forEach(host::addMethod);
        }
        units.put(PACKAGE + ".Lifts", host.build());
        units.put(PACKAGE + ".SelectionOccurrences", EmissionStubs.selectionStub());
        harness = EmittedCodeHarness.compile(units);
        lifts = Arrays.stream(harness.load(PACKAGE + ".Lifts").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity()));
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static final DataFetchingEnvironment ENV =
        DataFetchingEnvironmentImpl.newDataFetchingEnvironment().build();

    private static DSLContext dsl() {
        return TestDatabase.dsl();
    }

    private static FilmRecord film(int id) {
        var r = new FilmRecord();
        r.set(Tables.FILM.FILM_ID, id);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static List<Record> liftList(String name, List<? extends Record> records) throws Exception {
        return (List<Record>) lifts.get(name).invoke(null, ENV, dsl(), records);
    }

    @Test
    void theRowsStandInTheCallsOrderWithANullWhereNoRowIs() throws Exception {
        var records = new java.util.ArrayList<FilmRecord>();
        records.add(film(3));
        records.add(null);
        records.add(film(1));
        records.add(film(999999));
        records.add(film(2));
        var lifted = liftList("filmsByIds", records);
        assertThat(lifted).hasSize(5);
        assertThat(lifted.get(0).get(Tables.FILM.FILM_ID.getName())).isEqualTo(3);
        assertThat(lifted.get(1)).isNull();
        assertThat(lifted.get(2).get(Tables.FILM.FILM_ID.getName())).isEqualTo(1);
        assertThat(lifted.get(3)).isNull();
        assertThat(lifted.get(4).get(Tables.FILM.FILM_ID.getName())).isEqualTo(2);
    }

    @Test
    void nothingHandedBackLiftsNothing() throws Exception {
        assertThat(liftList("filmsByIds", List.of())).isEmpty();
    }

    @Test
    void aCompositeKeyLiftsInTheCallsOrder() throws Exception {
        var seeded = dsl().selectFrom(Tables.FILM_ACTOR)
            .orderBy(Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).limit(2).fetch();
        assertThat(seeded).hasSize(2);
        List<FilmActorRecord> reversed = List.of(seeded.get(1), seeded.get(0));
        var lifted = liftList("filmActorsByIds", reversed);
        assertThat(lifted).extracting(r -> r.get(Tables.FILM_ACTOR.FILM_ID.getName()))
            .containsExactly(seeded.get(1).getFilmId(), seeded.get(0).getFilmId());
        assertThat(lifted).extracting(r -> r.get(Tables.FILM_ACTOR.ACTOR_ID.getName()))
            .containsExactly(seeded.get(1).getActorId(), seeded.get(0).getActorId());
    }

    @Test
    void oneRecordPerParentLiftsOneRowPerParent() throws Exception {
        var records = new java.util.ArrayList<LanguageRecord>();
        records.add(language(2));
        records.add(null);
        records.add(language(1));
        var lifted = liftList("FilmlanguageByService", records);
        assertThat(lifted).hasSize(3);
        assertThat(lifted.get(0).get(Tables.LANGUAGE.LANGUAGE_ID.getName())).isEqualTo(2);
        assertThat(lifted.get(1)).isNull();
        assertThat(lifted.get(2).get(Tables.LANGUAGE.LANGUAGE_ID.getName())).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListPerParentScattersBackToItsParentsInTheCallsOrder() throws Exception {
        var seeded = dsl().selectFrom(Tables.FILM_ACTOR)
            .orderBy(Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).limit(3).fetch();
        assertThat(seeded).hasSize(3);
        var missing = new FilmActorRecord();
        missing.set(Tables.FILM_ACTOR.ACTOR_ID, 999999);
        missing.set(Tables.FILM_ACTOR.FILM_ID, 999999);
        var perParent = new java.util.ArrayList<List<FilmActorRecord>>();
        perParent.add(List.of(seeded.get(1), seeded.get(0)));
        perParent.add(null);
        perParent.add(List.of());
        perParent.add(java.util.Arrays.asList(seeded.get(2), null, missing));
        var lifted = (List<List<Record>>) lifts.get("FilmcastMembers").invoke(null, ENV, dsl(), perParent);
        assertThat(lifted).hasSize(4);
        assertThat(lifted.get(0)).extracting(r -> r.get(Tables.FILM_ACTOR.ACTOR_ID.getName()))
            .containsExactly(seeded.get(1).getActorId(), seeded.get(0).getActorId());
        assertThat(lifted.get(1)).isNull();
        assertThat(lifted.get(2)).isEmpty();
        assertThat(lifted.get(3)).hasSize(3);
        assertThat(lifted.get(3).get(0).get(Tables.FILM_ACTOR.FILM_ID.getName()))
            .isEqualTo(seeded.get(2).getFilmId());
        assertThat(lifted.get(3).get(1)).isNull();
        assertThat(lifted.get(3).get(2)).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBatchHandingBackNothingRunsNoStatementAndKeepsItsParents() throws Exception {
        var perParent = new java.util.ArrayList<List<FilmActorRecord>>();
        perParent.add(null);
        perParent.add(List.of());
        var lifted = (List<List<Record>>) lifts.get("FilmcastMembers").invoke(null, ENV, dsl(), perParent);
        assertThat(lifted).hasSize(2);
        assertThat(lifted.get(0)).isNull();
        assertThat(lifted.get(1)).isEmpty();
    }

    private static LanguageRecord language(int id) {
        var r = new LanguageRecord();
        r.set(Tables.LANGUAGE.LANGUAGE_ID, id);
        return r;
    }

    @Test
    void oneRecordLiftsItsRowOrANull() throws Exception {
        var one = lifts.get("filmById");
        assertThat(((Record) one.invoke(null, ENV, dsl(), film(1))).get(Tables.FILM.FILM_ID.getName()))
            .isEqualTo(1);
        assertThat(one.invoke(null, ENV, dsl(), film(999999))).isNull();
        assertThat(one.invoke(null, ENV, dsl(), (Object) null)).isNull();
    }
}

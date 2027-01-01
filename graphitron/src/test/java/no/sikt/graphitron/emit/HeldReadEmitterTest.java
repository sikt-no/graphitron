package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.HeldReadQuery.Answer;
import no.sikt.graphitron.emit.HeldReadQuery.Occurrence;
import no.sikt.graphitron.emit.HeldReadQuery.Value;
import no.sikt.graphitron.emit.stub.ErrorRouter;
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;

import java.nio.file.Files;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The fetchers {@link HeldReadEmitter} renders, compiled and called with what a parent holds. */
@PipelineTier
public class HeldReadEmitterTest {

    private static final ClassName HELPERS = ClassName.get(Helpers.class);
    private static final HeldReadEmitter.Runtime RUNTIME = new HeldReadEmitter.Runtime(
        ClassName.get(Outcome.class), ClassName.get(ErrorRouter.class), HELPERS, HELPERS,
        (type, value, coordinate) -> CodeBlock.of("$T.knownOrNull($L, $S)", HELPERS, value, coordinate),
        new FillEmitter.Runtime(key -> CodeBlock.of("null"), coordinate -> CodeBlock.of("null"),
            (member, coordinate) -> CodeBlock.of("null")), HELPERS, "held");
    private static final String TABLES = "no.sikt.graphitron.rewrite.test.jooq.public_.Tables";
    private static final Value TRIMMED = new Value.Member("java.lang.String", "trim", Optional.empty());
    private static final HeldReadQuery.Key FILM_ID = new HeldReadQuery.Key("encodeFilm", "java.lang.Integer", false, false);
    private static final HeldReadQuery.Key FILM_IDS = new HeldReadQuery.Key("encodeFilm", "java.lang.Integer", true, false);

    private static final HeldReadQuery.Key FILM_ID_ARRAY = new HeldReadQuery.Key("encodeFilm", "java.lang.Integer", true, true);

    private static final Value.Id FILM_KEY = new Value.Id("encodeFilm", TABLES, "FILM", List.of("FILM_ID"));
    /** String.concat(source), its parameter named as the body's own local is but for the mark that keeps them apart. */
    private static final HeldReadQuery.Fills CONCAT = new HeldReadQuery.Fills(new FillQuery.Row("Query.held.called",
        "Held.called", List.of(new FillQuery.Fill(0, "source", "java.lang.String", "java.lang.String", "ARGUMENT", null,
            null, Optional.of(new FillQuery.Landing(List.of("more"), java.util.Set.of(), "SCALAR", false, "AS_SENT",
                "SINGLE")))), true), java.util.Map.of());

    /** Stands in for the generated classes a read of a record's column or id calls into. */
    public static final class Helpers {
        public static Object literal(Object value) {
            return "literal " + value;
        }

        public static Object knownOrNull(Object value, String coordinate) {
            return "known " + value + " at " + coordinate;
        }

        public static String encodeFilm(Integer key) {
            return "Film " + key;
        }
    }

    /** An object holding several keys. */
    public record Keys(List<Integer> all, Integer[] array, int[] primitives) {
        Keys(List<Integer> all) {
            this(all, all.toArray(Integer[]::new), null);
        }
    }

    /** What a lookup refused, or a report holding one: its own errors, whoever holds it. */
    public record Refused(List<String> errors) {}

    private static final List<Occurrence> HANDED_ID =
        List.of(held("Query.handed.handedId", "handedId", new Value.HandedId(FILM_KEY, false)));
    private static final List<Occurrence> HANDED_IDS = List.of(
        at("handedIds", new Value.HandedId(FILM_KEY, true), true, true),
        new Occurrence("Query.other.handedIds", "Held", "handedIds", new Value.HandedId(FILM_KEY, true),
            Optional.empty(), false, true, true));
    /** The id of the records Query.handed is handed, and of the record the object Query.holder returns holds. */
    private static final List<Occurrence> SHARED_ID = List.of(
        held("Query.handed.sharedId", "sharedId", new Value.HandedId(FILM_KEY, false)),
        held("Query.holder.held.sharedId", "sharedId", FILM_KEY));
    /** The errors in the place of what Query.lookup returns, and those the lookup a report holds has itself. */
    private static final List<Occurrence> SHARED_ERRORS = List.of(
        held("Query.lookup.sharedErrors", "sharedErrors", new Value.Errors()),
        held("Query.report.lookup.sharedErrors", "sharedErrors",
            new Value.Member(Refused.class.getName(), "errors", Optional.empty())));

    private static EmittedCodeHarness harness;
    private static Class<?> fetchers;

    @BeforeAll
    static void compile() throws Exception {
        var type = TypeSpec.classBuilder("HeldFetchers").addModifiers(Modifier.PUBLIC)
            .addMethods(HeldReadEmitter.render(List.of(at("bare", TRIMMED, false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("itself", new Value.Itself(), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("caught", TRIMMED, true, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("list", new Value.Itself(), true, true)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(
                List.of(at("both", TRIMMED, true, false), at("both", TRIMMED, false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("column", title(new Answer.Direct()), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(
                List.of(at("literal", title(new Answer.DatabaseLiteral()), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(
                List.of(at("known", title(new Answer.KnownName("Rating")), true, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("id", FILM_KEY, false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("named",
                new Value.Slot("title", new Answer.DatabaseLiteral()), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("namedId",
                new Value.SlotId("film_id", FILM_ID), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(
                held("Query.bare.torn", "torn", TRIMMED), held("Query.itself.torn", "torn", new Value.Itself())), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(held("Query.held.rowed", "rowed", TRIMMED),
                row("Film.held.rowed", "rowed", title(new Answer.Direct())), row("Other.held.rowed", "rowed",
                    new Value.Slot("title", new Answer.Direct()))), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(held("Query.held.nested", "nested", TRIMMED),
                row("Film.held.nested", "nested", new Value.Itself())), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(held("Query.held.encoded", "encoded",
                new Value.Member("java.lang.String", "length", Optional.of(FILM_ID)))), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("encodedEach",
                new Value.Member(Keys.class.getName(), "all", Optional.of(FILM_IDS)), false, true)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(new Occurrence("Query.held.called", "Held", "called",
                new Value.Getter("java.lang.String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", Optional.empty()),
                Optional.of(CONCAT), false, true, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("encodedArray",
                new Value.Member(Keys.class.getName(), "array", Optional.of(FILM_ID_ARRAY)), false, true)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(at("encodedPrimitives",
                new Value.Member(Keys.class.getName(), "primitives", Optional.of(FILM_ID_ARRAY)), false, true)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(HANDED_ID, RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(HANDED_IDS, RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(held("Query.held.errors", "errors", new Value.Errors())), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(SHARED_ID, RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(SHARED_ERRORS, RUNTIME).methods())
            .addMethod(OccurrenceDispatch.helper())
            .addMethod(HeldReadEmitter.handedHelper(ClassName.get(Outcome.class)))
            .build();
        var file = JavaFile.builder("held", type).build().writeToPath(Files.createTempDirectory("held"));
        harness = EmittedCodeHarness.compileFilesStrictly(List.of(file));
        fetchers = harness.load("held.HeldFetchers");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Occurrence at(String field, Value value, boolean outcome, boolean nonNullList) {
        return new Occurrence("Query.held." + field, "Held", field, value, Optional.empty(), false, outcome, nonNullList);
    }

    private static Occurrence held(String coordinate, String field, Value value) {
        return new Occurrence(coordinate, "Held", field, value, Optional.empty(), false, false, false);
    }

    /** The field under a row graphitron selects. */
    private static Occurrence row(String coordinate, String field, Value value) {
        return new Occurrence(coordinate, "Held", field, value, Optional.empty(), true, false, false);
    }

    private static Value title(Answer answer) {
        return new Value.Column(TABLES, "FILM", "TITLE", "title", answer);
    }

    private static Object fetch(String field, Object source) throws Exception {
        return fetchers.getMethod(field, Object.class).invoke(null, source);
    }

    @Test
    void aMemberIsCalledAndAnObjectPassingThroughIsHandedOn() throws Exception {
        assertThat(fetch("bare", " a ")).isEqualTo("a");
        var held = List.of("a", "b");
        assertThat(fetch("itself", held)).isSameAs(held);
    }

    @Test
    void aSuccessIsReadByWhatItHolds() throws Exception {
        assertThat(fetch("caught", new Outcome.Success<>(" a "))).isEqualTo("a");
        assertThat(fetch("list", new Outcome.Success<>(List.of("a")))).isEqualTo(List.of("a"));
    }

    @Test
    void anErrorArmAndASuccessOfNothingAnswerNothing() throws Exception {
        for (var nothing : List.of(new Outcome.ErrorList<>(List.of()), new Outcome.Success<>(null))) {
            assertThat(fetch("caught", nothing)).isNull();
            assertThat(fetch("list", nothing)).as("a non-null list").isEqualTo(List.of());
        }
    }

    @Test
    void aFieldUnderAnOutcomeAndUnderTheBareObjectReadsBoth() throws Exception {
        assertThat(fetch("both", new Outcome.Success<>(" a "))).isEqualTo("a");
        assertThat(fetch("both", " a ")).isEqualTo("a");
    }

    @Test
    void aRecordIsReadByItsColumnAnsweredAsTheStoreSaysAndByItsKey() throws Exception {
        var film = new FilmRecord();
        film.setFilmId(7);
        film.setTitle("Alien");
        assertThat(fetch("column", film)).isEqualTo("Alien");
        assertThat(fetch("literal", film)).isEqualTo("literal Alien");
        assertThat(fetch("known", new Outcome.Success<>(film))).isEqualTo("known Alien at Held.known");
        assertThat(fetch("id", film)).isEqualTo("Film 7");
    }

    @Test
    void aRecordOfNoTableIsReadByNameAndItsIdEncodesWhatTheNameHolds() throws Exception {
        var record = org.jooq.impl.DSL.using(org.jooq.SQLDialect.POSTGRES).newRecord(
            org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("film_id"), Integer.class),
            org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("title"), String.class)).values(7, "Alien");
        assertThat(fetch("named", record)).isEqualTo("literal Alien");
        assertThat(fetch("namedId", record)).isEqualTo("Film 7");
        record.value1(null);
        assertThat(fetch("namedId", record)).as("no key, no id").isNull();
    }

    @Test
    void aFieldReadTwoWaysFindsTheOccurrenceItWasReachedThrough() throws Exception {
        assertThat(fetchers.getMethod("torn", DataFetchingEnvironment.class)).isNotNull();
        assertThat(torn("Query.bare.torn", " a ")).isEqualTo("a");
        assertThat(torn("Query.itself.torn", " a ")).isEqualTo(" a ");
    }

    @Test
    void aFieldOfATypeAlsoNestedInASelectedRowTellsTheRowByWhatItIsGiven() throws Exception {
        var film = new FilmRecord();
        film.setTitle("Alien");
        assertThat(fetch("rowed", film)).as("a column, and a slot of its name, are one read by name").isEqualTo("Alien");
        assertThat(fetch("rowed", " a ")).isEqualTo("a");
        assertThat(fetch("nested", film)).isSameAs(film);
        assertThat(fetch("nested", " a ")).isEqualTo("a");
    }

    @Test
    void aMembersKeyIsEncodedAsItsNodesId() throws Exception {
        assertThat(fetch("encoded", "abc")).isEqualTo("Film 3");
        assertThat(fetch("encodedEach", new Keys(java.util.Arrays.asList(2, null, 1))))
            .isEqualTo(java.util.Arrays.asList("Film 2", null, "Film 1"));
    }

    @Test
    void aGetterIsCalledWithTheFieldsArguments() throws Exception {
        var called = fetchers.getMethod("called", DataFetchingEnvironment.class);
        for (var source : List.of("a", new Outcome.Success<>("a"))) {
            assertThat(called.invoke(null, DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .source(source).arguments(java.util.Map.of("more", "b")).build())).isEqualTo("ab");
        }
    }

    /** The method of {@code torn}'s occurrence {@code coordinate}, which the dispatch calls. */
    private static Object torn(String coordinate, Object source) throws Exception {
        return fetchers.getMethod(OccurrenceDispatch.methodName("torn", coordinate), DataFetchingEnvironment.class)
            .invoke(null, DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build());
    }

    @Test
    void anArraysKeysAreEncodedAsAListsAre() throws Exception {
        var keys = new Keys(java.util.Arrays.asList(2, null), new Integer[] {2, null}, new int[] {3, 1});
        assertThat(fetch("encodedArray", keys)).isEqualTo(java.util.Arrays.asList("Film 2", null));
        assertThat(fetch("encodedPrimitives", keys)).isEqualTo(List.of("Film 3", "Film 1"));
        assertThat(fetch("encodedArray", new Keys(null, null, null))).isNull();
    }

    @Test
    void theIdOfWhatAProducerHandsOverIsTheFirstRecordsOrEachOnes() {
        assertThat(answered("handedId", film(1))).isEqualTo("Film 1");
        assertThat(answered("handedId", List.of(film(2), film(1)))).isEqualTo("Film 2");
        assertThat(answered("handedId", null)).isNull();
        assertThat(answered("handedIds", new Outcome.Success<>(List.of(film(2), film(1))))).isEqualTo(List.of("Film 2", "Film 1"));
        assertThat(answered("handedIds", new Outcome.Success<>(java.util.Arrays.asList(film(2), null))))
            .as("a null record answers null in its place").isEqualTo(java.util.Arrays.asList("Film 2", null));
        assertThat(answered("handedIds", new Outcome.ErrorList<>(List.of(new RuntimeException("refused")))))
            .as("a non-null list of nothing").isEqualTo(List.of());
    }

    @Test
    void theErrorsInTheProducersPlaceAreItsOutcomes() throws Exception {
        var thrown = new RuntimeException("claimed");
        var errors = fetchers.getMethod("errors", DataFetchingEnvironment.class);
        assertThat(errors.invoke(null, env(new Outcome.ErrorList<>(List.of(thrown)), "errors", "held", "held")))
            .isEqualTo(List.of(thrown));
        assertThat(errors.invoke(null, env(new Outcome.Success<>(" a "), "errors", "held", "held"))).isNull();
    }

    @Test
    void aFieldReadOneWayOffEveryProducerChoosesNoOccurrence() {
        assertThat(HeldReadEmitter.render(HANDED_IDS, RUNTIME).dispatches()).isFalse();
        assertThat(HeldReadEmitter.render(HANDED_IDS, RUNTIME).readsHanded()).isTrue();
        assertThat(HeldReadEmitter.light(HANDED_IDS)).isFalse();
    }

    @Test
    void aFieldHandedOverInOnePlaceAndHeldInAnotherAnswersInBoth() throws Exception {
        for (var shared : List.of(SHARED_ID, SHARED_ERRORS)) {
            assertThat(HeldReadEmitter.light(shared)).as("one occurrence takes the environment").isFalse();
        }
        // The occurrence is told by the fields' names, whatever alias answers under them.
        assertThat(answered("sharedId", List.of(film(7)), "handed", "holder")).isEqualTo("Film 7");
        assertThat(call("sharedId", film(7), "holder", "handed", "held")).isEqualTo("Film 7");
        var thrown = new RuntimeException("refused");
        assertThat(call("sharedErrors", new Outcome.ErrorList<>(List.of(thrown)), "lookup", "lookup")).isEqualTo(List.of(thrown));
        assertThat(call("sharedErrors", new Refused(List.of("own")), "report", "lookup", "lookup")).isEqualTo(List.of("own"));
    }

    private static FilmRecord film(int id) {
        var film = new FilmRecord();
        film.setFilmId(id);
        return film;
    }

    private static Object call(String field, Object source, String root, String alias, String... between) throws Exception {
        return fetchers.getMethod(field, DataFetchingEnvironment.class).invoke(null, env(source, field, root, alias, between));
    }

    /** What {@code field}'s fetcher answered under {@code Query.handed}, its errors none. */
    private static Object answered(String field, Object source) {
        return answered(field, source, "handed", "handed");
    }

    private static Object answered(String field, Object source, String root, String alias) {
        try {
            var result = (graphql.execution.DataFetcherResult<?>) call(field, source, root, alias);
            assertThat(result.getErrors()).isEmpty();
            return result.getData();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** The environment of {@code field} under the query field {@code root}, answered as {@code alias}, and the fields {@code between}. */
    private static DataFetchingEnvironment env(Object source, String field, String root, String alias, String... between) {
        var query = graphql.schema.GraphQLObjectType.newObject().name("Query").build();
        var held = graphql.schema.GraphQLObjectType.newObject().name("Held").build();
        var step = graphql.execution.ExecutionStepInfo.newExecutionStepInfo().type(query)
            .path(graphql.execution.ResultPath.rootPath()).build();
        var names = new java.util.ArrayList<>(List.of(root));
        names.addAll(List.of(between));
        names.add(field);
        for (var name : names) {
            step = graphql.execution.ExecutionStepInfo.newExecutionStepInfo().type(held).parentInfo(step)
                .fieldContainer(name.equals(root) ? query : held)
                .path(step.getPath().segment(name.equals(root) ? alias : name))
                .fieldDefinition(graphql.schema.GraphQLFieldDefinition.newFieldDefinition().name(name).type(held).build())
                .build();
        }
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).executionStepInfo(step).build();
    }
}

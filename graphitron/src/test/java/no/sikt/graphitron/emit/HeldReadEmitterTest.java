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
import no.sikt.graphitron.emit.stub.Outcome;
import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;

import java.nio.file.Files;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The fetchers {@link HeldReadEmitter} renders, compiled and called with what a parent holds. */
@PipelineTier
public class HeldReadEmitterTest {

    private static final ClassName HELPERS = ClassName.get(Helpers.class);
    private static final HeldReadEmitter.Runtime RUNTIME = new HeldReadEmitter.Runtime(
        ClassName.get(Outcome.class), HELPERS, HELPERS,
        (type, value, coordinate) -> CodeBlock.of("$T.knownOrNull($L, $S)", HELPERS, value, coordinate));
    private static final String TABLES = "no.sikt.graphitron.rewrite.test.jooq.public_.Tables";
    private static final Value TRIMMED = new Value.Member("java.lang.String", "trim");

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
            .addMethods(HeldReadEmitter.render(List.of(at("id", new Value.Id(new NodeIdEncoderQuery.Node("Film",
                "Film", TABLES, "FILM", List.of(new ColumnRef("film_id", "FILM_ID", "java.lang.Integer",
                    "java.lang.Integer")))), false, false)), RUNTIME).methods())
            .addMethods(HeldReadEmitter.render(List.of(
                new Occurrence("Query.bare.torn", "Held", "torn", TRIMMED, false, false),
                new Occurrence("Query.itself.torn", "Held", "torn", new Value.Itself(), false, false)), RUNTIME).methods())
            .addMethod(OccurrenceDispatch.helper())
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
        return new Occurrence("Query.held." + field, "Held", field, value, outcome, nonNullList);
    }

    private static Value title(Answer answer) {
        return new Value.Column(TABLES, "FILM", "TITLE", answer);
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
    void aFieldReadTwoWaysFindsTheOccurrenceItWasReachedThrough() throws Exception {
        assertThat(fetchers.getMethod("torn", DataFetchingEnvironment.class)).isNotNull();
        assertThat(torn("Query.bare.torn", " a ")).isEqualTo("a");
        assertThat(torn("Query.itself.torn", " a ")).isEqualTo(" a ");
    }

    /** The method of {@code torn}'s occurrence {@code coordinate}, which the dispatch calls. */
    private static Object torn(String coordinate, Object source) throws Exception {
        return fetchers.getMethod(OccurrenceDispatch.methodName("torn", coordinate), DataFetchingEnvironment.class)
            .invoke(null, DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build());
    }
}

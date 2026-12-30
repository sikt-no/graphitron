package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A {@code @construct} two nestings below the table row it reads, from the {@code scenarios/construct-nested}
 * fact document: FilmLanguage.stub, declared by a type with no unit of its own, reached by Film's unit
 * through Film.details and FilmDetails.language. That the field is reached by a unit is decided at every
 * depth ({@link ConstructEmission#requireEveryRowConstructReached}), so Film's unit flips and the
 * construct's fetcher is emitted; its Java is compiled beside Film's unit and called down the nesting
 * fetchers on a row the test makes, as graphql-java would call them.
 */
@PipelineTier
class ProjectionNestedConstructTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "nestedconstruct";
    private static final List<String> DETAILS = List.of("details");
    private static final List<String> LANGUAGE = List.of("details", "language");
    private static final List<String> STUB = List.of("details", "language", "stub");

    private record Read(Map<String, ProjectionQuery.Unit> units, Map<String, RootQuery.Result> roots,
                        Map<String, List<String>> reaches, ConstructEmission constructs) {}

    private static Read read;
    private static EmittedCodeHarness harness;
    private static Class<?> film;
    private static Method details;
    private static Method language;
    private static Method stub;
    private static Method languageId;
    private static Method label;

    @BeforeAll
    static void emit() throws Exception {
        read = FACTS.read("scenarios/construct-nested", graph -> new Read(ProjectionQuery.read(graph.handle()),
            RootQuery.read(graph.handle()), ProjectionQuery.reaches(graph.handle()),
            ConstructEmission.read(graph.handle())));
        var result = ProjectionEmitter.emitAll(read.units(), PACKAGE).get("Film");
        if (!(result instanceof ProjectionEmitter.Result.Emitted emitted)) {
            throw new IllegalStateException("Film is not emitted: " + result);
        }
        var languageStub = read.constructs().types().get("LanguageStub");
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", emitted.unit());
        compiled.put(PACKAGE + ".constructs.LanguageStub", ProjectionEmitter.constructRecord(languageStub));
        var nestings = NestingFetchers.of(read.units(), type -> true, read.constructs());
        for (var coordinate : List.of("Film.details", "FilmDetails.language", "FilmLanguage.stub")) {
            var field = nestings.field(coordinate).orElseThrow(() -> new AssertionError("no fetcher for " + coordinate));
            var fetchers = TypeSpec.classBuilder(field.typeName() + "Fetchers").addModifiers(Modifier.PUBLIC);
            fetchers.addMethods(NestingFetchers.render(PACKAGE, field));
            compiled.put(PACKAGE + ".fetchers." + field.typeName() + "Fetchers", fetchers.build());
        }
        var stubFetchers = TypeSpec.classBuilder("LanguageStubFetchers").addModifiers(Modifier.PUBLIC);
        languageStub.fields().forEach(f -> stubFetchers.addMethod(ProjectionEmitter.componentFetcher(PACKAGE, languageStub, f)));
        compiled.put(PACKAGE + ".fetchers.LanguageStubFetchers", stubFetchers.build());
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : TableAliasesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(compiled);
        film = harness.load(PACKAGE + ".types.Film");
        details = harness.load(PACKAGE + ".fetchers.FilmFetchers").getMethod("details", Object.class);
        language = harness.load(PACKAGE + ".fetchers.FilmDetailsFetchers").getMethod("language", Object.class);
        stub = harness.load(PACKAGE + ".fetchers.FilmLanguageFetchers").getMethod("stub", Object.class);
        var languageFetchers = harness.load(PACKAGE + ".fetchers.LanguageStubFetchers");
        languageId = languageFetchers.getMethod("languageId", DataFetchingEnvironment.class);
        label = languageFetchers.getMethod("label", DataFetchingEnvironment.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("Film's unit reaches the construct two nestings down, so it flips and nothing is a model bug")
    void filmFlips() {
        var flip = ProjectionFlip.of(read.units(), ProjectionEmitter.emitAll(read.units(), PACKAGE), read.roots(),
            read.reaches(), read.constructs(), ChildLoadQuery.Loads.none());
        assertThat(flip.flips("Film")).isTrue();
        assertThat(read.units()).doesNotContainKeys("FilmDetails", "FilmLanguage");
        assertThatCode(() -> read.constructs().requireEveryRowConstructReached(read.units())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a construct reading its parent's row that no unit reaches is a model bug, named with its declaring type")
    void unreachedIsAModelBug() {
        var withoutFilm = new LinkedHashMap<>(read.units());
        withoutFilm.remove("Film");
        assertThatThrownBy(() -> read.constructs().requireEveryRowConstructReached(withoutFilm))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("Graphitron model bug (construct)")
            .hasMessageContaining("FilmLanguage.stub reaches LanguageStub from FilmLanguage, which no projection unit reaches");
    }

    @Test
    @DisplayName("present: the nesting fetchers hand the row down and the construct builds its record off it")
    void present() throws Exception {
        var row = row(3, "Title");
        var built = stub.invoke(null, language.invoke(null, details.invoke(null, row)));
        assertThat(languageId.invoke(null, env(built))).isEqualTo(3);
        assertThat(label.invoke(null, env(built))).isEqualTo("Title");
    }

    @Test
    @DisplayName("ALL: one column holding a value builds the record, the null column's component null")
    void presentWithANullComponent() throws Exception {
        var built = stub.invoke(null, language.invoke(null, details.invoke(null, row(null, "Title"))));
        assertThat(built).isNotNull();
        assertThat(languageId.invoke(null, env(built))).isNull();
        assertThat(label.invoke(null, env(built))).isEqualTo("Title");
    }

    @Test
    @DisplayName("absent: with both columns null the outer nesting answers null, and so does the construct on that row")
    void absent() throws Exception {
        var row = row(null, null);
        assertThat(details.invoke(null, row)).isNull();
        assertThat(stub.invoke(null, row)).isNull();
    }

    /**
     * A row of Film's unit as the fetchers down to the construct read it: the slots under their aliases,
     * and each occurrence's absence flag, set as the unit computes it from the columns filling the slots,
     * every level absent with the stub, its one member.
     */
    private static Record row(Integer originalLanguageId, String title) throws Exception {
        boolean absent = originalLanguageId == null && title == null;
        var values = new LinkedHashMap<Field<?>, Object>();
        values.put(field(ProjectionEmitter.slotConstant(STUB, "language_id"), Integer.class), originalLanguageId);
        values.put(field(ProjectionEmitter.slotConstant(STUB, "label"), String.class), title);
        for (var chain : List.of(DETAILS, LANGUAGE, STUB)) {
            values.put(field(ProjectionEmitter.absenceConstant(chain), Boolean.class), absent);
        }
        var record = DSL.using(SQLDialect.POSTGRES).newRecord(values.keySet().toArray(Field[]::new));
        values.forEach((f, v) -> set(record, f, v));
        return record;
    }

    /** What graphql-java hands a field of the record: the record as the source. */
    private static DataFetchingEnvironment env(Object source) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build();
    }

    private static <T> Field<T> field(String constant, Class<T> type) throws Exception {
        return DSL.field(DSL.name((String) film.getField(constant).get(null)), type);
    }

    @SuppressWarnings("unchecked")
    private static <T> void set(Record record, Field<T> field, Object value) {
        record.set(field, (T) value);
    }
}

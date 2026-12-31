package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingFieldSelectionSet;
import graphql.schema.SelectedField;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each nesting occurrence's absence, projected by a unit emitted from the store's facts, compiled and
 * run against PostgreSQL over film rows written for the case and rolled back: Film.facts, whose
 * non-null fields read length and release_year, is absent where either is null and present where only
 * its nullable description is; Film.extras, all of whose fields are nullable, is absent only where its
 * description, its original language's key and its inner nesting field rated all are; rated is absent
 * where its text_rating is null, and so is Film.rated over the same column. Film.wrapper, holding the
 * non-null facts, is absent where facts is, so its fetcher answers null and graphql-java never resolves
 * the non-null facts beneath it. Film.ratedRequired, the same member as Film.rated under a non-null
 * nesting field off the film's row, is never absent and projects no flag: its fetcher answers the row,
 * an object of nulls.
 * The flags are projected whatever the selection, and facts's fetcher answers null where its flag is
 * set whatever the selection asks for, its {@code @externalField} lowerTitle too, which the query does
 * not run to decide.
 */
@ExecutionTier
class ProjectionAbsenceExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "absence";
    private static final no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film FILM = Tables.FILM;

    private static EmittedCodeHarness harness;
    private static Method project;
    private static Method factsFetcher;
    private static String facts;
    private static String extras;
    private static String rated;
    private static String filmRated;
    private static String wrapper;
    private static String wrapperFacts;
    private static Method wrapperFetcher;
    private static Method ratedRequiredFetcher;
    private static Class<?> unit;

    @BeforeAll
    static void emit() throws Exception {
        var units = FACTS.read("scenarios/nesting-absence", graph -> ProjectionQuery.read(graph.handle()));
        var emitted = ProjectionEmitter.emitAll(units, PACKAGE);
        if (!(emitted.get("Film") instanceof ProjectionEmitter.Result.Emitted film)) {
            throw new IllegalStateException("Film is not emitted: " + emitted.get("Film"));
        }
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", film.unit());
        compiled.put(PACKAGE + ".fetchers.FilmFetchers", TypeSpec.classBuilder("FilmFetchers")
            .addModifiers(javax.lang.model.element.Modifier.PUBLIC)
            .addMethods(NestingFetchers.render(PACKAGE, NestingFetchers.of(units, type -> true, ConstructEmission.none())
                .field("Film.facts").orElseThrow()))
            .addMethods(NestingFetchers.render(PACKAGE, NestingFetchers.of(units, type -> true, ConstructEmission.none())
                .field("Film.wrapper").orElseThrow()))
            .addMethods(NestingFetchers.render(PACKAGE, NestingFetchers.of(units, type -> true, ConstructEmission.none())
                .field("Film.ratedRequired").orElseThrow()))
            .build());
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
        unit = harness.load(PACKAGE + ".types.Film");
        project = unit.getMethod("$project", Map.class, FILM.getClass(), DataFetchingEnvironment.class, org.jooq.Condition.class);
        facts = (String) unit.getField("ABSENT$facts").get(null);
        factsFetcher = harness.load(PACKAGE + ".fetchers.FilmFetchers").getMethod("facts", Object.class);
        extras = (String) unit.getField("ABSENT$extras").get(null);
        rated = (String) unit.getField("ABSENT$extras$rated").get(null);
        filmRated = (String) unit.getField("ABSENT$rated").get(null);
        wrapper = (String) unit.getField("ABSENT$wrapper").get(null);
        wrapperFacts = (String) unit.getField("ABSENT$wrapper$facts").get(null);
        var fetchers = harness.load(PACKAGE + ".fetchers.FilmFetchers");
        wrapperFetcher = fetchers.getMethod("wrapper", Object.class);
        ratedRequiredFetcher = fetchers.getMethod("ratedRequired", Object.class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("every column null: each nesting occurrence is absent")
    void allNull() throws Exception {
        assertThat(flags(film -> film)).containsExactly(true, true, true, true, true, true);
    }

    @Test
    @DisplayName("partly null: a non-null field's column null makes facts absent, one nullable field present keeps extras")
    void partlyNull() throws Exception {
        assertThat(flags(film -> film.set(FILM.LENGTH, (short) 100).set(FILM.DESCRIPTION, "set")))
            .containsExactly(true, false, true, true, true, true);
    }

    @Test
    @DisplayName("a non-null field's column null makes the object absent whatever its other fields hold")
    void aNonNullFieldsColumnNull() throws Exception {
        assertThat(flags(film -> film.set(FILM.RELEASE_YEAR, 2006).set(FILM.DESCRIPTION, "set")
            .set(FILM.ORIGINAL_LANGUAGE_ID, 1).set(FILM.TEXT_RATING, "PG")))
            .containsExactly(true, false, false, false, true, true);
    }

    @Test
    @DisplayName("a nullable field's column null leaves the object present where its non-null ones are set")
    void aNullableFieldsColumnNull() throws Exception {
        assertThat(flags(film -> film.set(FILM.LENGTH, (short) 100).set(FILM.RELEASE_YEAR, 2006)))
            .containsExactly(false, true, true, true, false, false);
    }

    @Test
    @DisplayName("a keyed reference alone keeps an object of nullable fields present")
    void aKeyedReferenceAlone() throws Exception {
        assertThat(flags(film -> film.set(FILM.ORIGINAL_LANGUAGE_ID, 1)))
            .containsExactly(true, false, true, true, true, true);
    }

    @Test
    @DisplayName("the flags are projected whatever the selection, under the names the unit declares")
    void projectedWhateverTheSelection() throws Exception {
        @SuppressWarnings("unchecked")
        var fields = (List<Field<?>>) project.invoke(null, Map.of(), FILM, null, org.jooq.impl.DSL.noCondition());
        assertThat(fields).extracting(Field::getName)
            .containsExactlyInAnyOrder(facts, extras, rated, filmRated, wrapper, wrapperFacts);
        assertThat(List.of(facts, extras, rated, filmRated, wrapper, wrapperFacts))
            .containsExactly("__absent_Film$facts", "__absent_Film$extras", "__absent_Film$extras/rated",
                "__absent_Film$rated", "__absent_Film$wrapper", "__absent_Film$wrapper/facts");
    }

    @Test
    @DisplayName("a non-null nesting field off the row declares no absence; one under a nesting field does")
    void aNonNullNestingFieldOffTheRowIsNeverAbsent() {
        assertThat(java.util.Arrays.stream(unit.getFields()).map(java.lang.reflect.Field::getName)
                .filter(name -> name.startsWith("ABSENT$")))
            .as("the unit's absence constants")
            .containsExactlyInAnyOrder("ABSENT$facts", "ABSENT$extras", "ABSENT$extras$rated", "ABSENT$rated",
                "ABSENT$wrapper", "ABSENT$wrapper$facts");
    }

    @Test
    @DisplayName("length and text_rating null: wrapper answers null, ratedRequired an object of nulls")
    void wrapperAnswersNullAndRatedRequiredAnObjectOfNulls() throws Exception {
        var read = new java.util.concurrent.atomic.AtomicReference<List<Object>>();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext dsl = DSL.using(configuration);
                int id = 990003;
                dsl.insertInto(FILM).set(FILM.FILM_ID, id).set(FILM.TITLE, "wrapped").set(FILM.LANGUAGE_ID, 1)
                    .set(FILM.RELEASE_YEAR, 2006).execute();
                @SuppressWarnings("unchecked")
                var fields = (List<Field<?>>) project.invoke(null, grouped(
                    field("wrapper", field("facts", field("length")), field("description")),
                    field("ratedRequired", field("textRating"))), FILM, null, org.jooq.impl.DSL.noCondition());
                var row = dsl.select(fields).from(FILM).where(FILM.FILM_ID.eq(id)).fetchOne();
                read.set(java.util.Arrays.asList(row, wrapperFetcher.invoke(null, row),
                    ratedRequiredFetcher.invoke(null, row)));
                throw new RolledBack();
            });
        } catch (RolledBack expected) {
            // The row is gone with the transaction.
        } catch (org.jooq.exception.DataAccessException e) {
            if (!(e.getCause() instanceof RolledBack)) throw e;
        }
        var answers = read.get();
        assertThat(answers.get(1)).as("wrapper, absent where its non-null facts is").isNull();
        assertThat(answers.get(2)).as("ratedRequired, never absent: the row its null text_rating is read off")
            .isSameAs(answers.get(0));
    }

    @Test
    @DisplayName("facts absent: null whatever the selection asks for, its @externalField too, which the query does not run to decide")
    void absentWhateverTheSelection() throws Exception {
        for (var selected : List.of(field("facts", field("length"), field("releaseYear")),
                                    field("facts", field("length"), field("lowerTitle")))) {
            var answer = facts(selected);
            assertThat(answer.flag()).as("facts's flag").isTrue();
            assertThat(answer.fetched()).as("what facts's fetcher answers").isNull();
        }
        assertThat(facts(field("facts", field("lowerTitle"))).row().get("__rk_facts/lowerTitle"))
            .as("lowerTitle on the same row").isEqualTo("absence");
    }

    /** A film row's facts flag, what facts's fetcher answers for {@code selected}, and the row it reads. */
    private record Answer(Boolean flag, Object fetched, org.jooq.Record row) {}

    /**
     * Facts's fetcher over a film row whose length and release year are null and whose title is set,
     * projected for {@code selected}, the row written in a transaction rolled back once it is read.
     */
    private static Answer facts(SelectedField selected) throws Exception {
        var read = new java.util.concurrent.atomic.AtomicReference<Answer>();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext dsl = DSL.using(configuration);
                int id = 990002;
                dsl.insertInto(FILM).set(FILM.FILM_ID, id).set(FILM.TITLE, "ABSENCE").set(FILM.LANGUAGE_ID, 1).execute();
                @SuppressWarnings("unchecked")
                var fields = (List<Field<?>>) project.invoke(null, grouped(selected), FILM, null, org.jooq.impl.DSL.noCondition());
                var row = dsl.select(fields).from(FILM).where(FILM.FILM_ID.eq(id)).fetchOne();
                read.set(new Answer(row.get(facts, Boolean.class), factsFetcher.invoke(null, row), row));
                throw new RolledBack();
            });
        } catch (RolledBack expected) {
            // The row is gone with the transaction.
        } catch (org.jooq.exception.DataAccessException e) {
            if (!(e.getCause() instanceof RolledBack)) throw e;
        }
        return read.get();
    }

    /** What a film row writes besides its title and language. */
    private interface Written {
        org.jooq.InsertSetMoreStep<?> on(org.jooq.InsertSetMoreStep<?> film);
    }

    /**
     * The facts, extras, extras.rated, rated, wrapper and wrapper.facts flags the unit projects for a film row {@code written}
     * sets, the row written in a transaction rolled back once they are read.
     */
    private static List<Boolean> flags(Written written) throws Exception {
        var read = new java.util.concurrent.atomic.AtomicReference<List<Boolean>>();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext dsl = DSL.using(configuration);
                int id = 990001;
                written.on(dsl.insertInto(FILM).set(FILM.FILM_ID, id).set(FILM.TITLE, "absence")
                    .set(FILM.LANGUAGE_ID, 1)).execute();
                @SuppressWarnings("unchecked")
                var fields = (List<Field<?>>) project.invoke(null, grouped(field("title")), FILM, null, org.jooq.impl.DSL.noCondition());
                var row = dsl.select(fields).from(FILM).where(FILM.FILM_ID.eq(id)).fetchOne();
                read.set(List.of(row.get(facts, Boolean.class), row.get(extras, Boolean.class),
                    row.get(rated, Boolean.class), row.get(filmRated, Boolean.class),
                    row.get(wrapper, Boolean.class), row.get(wrapperFacts, Boolean.class)));
                throw new RolledBack();
            });
        } catch (RolledBack expected) {
            // The row is gone with the transaction.
        } catch (org.jooq.exception.DataAccessException e) {
            if (!(e.getCause() instanceof RolledBack)) throw e;
        }
        return read.get();
    }

    /** Thrown to roll the case's row back once its flags are read. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RolledBack() {
            super(null, null, false, false);
        }
    }

    private static void qualify(String prefix, List<SelectedField> fields, java.util.Set<String> qualified) {
        for (var f : fields) {
            qualified.add(prefix + f.getName());
            qualify(prefix + f.getName() + "/", f.getSelectionSet().getImmediateFields(), qualified);
        }
    }

    private static Map<String, List<SelectedField>> grouped(SelectedField... fields) {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var f : fields) grouped.computeIfAbsent(f.getResultKey(), k -> new java.util.ArrayList<>()).add(f);
        return grouped;
    }

    /**
     * A selected field with its immediate children. Its selection set answers {@code containsAnyOf}
     * by the qualified names beneath it, as graphql-java matches a pattern naming no glob.
     */
    private static SelectedField field(String name, SelectedField... children) {
        var qualified = new java.util.HashSet<String>();
        qualify("", List.of(children), qualified);
        var selectionSet = (DataFetchingFieldSelectionSet) Proxy.newProxyInstance(
            ProjectionAbsenceExecutionTest.class.getClassLoader(), new Class<?>[] {DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields" -> List.of(children);
                case "containsAnyOf" -> qualified.contains((String) args[0])
                    || java.util.Arrays.stream((String[]) args[1]).anyMatch(qualified::contains);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (SelectedField) Proxy.newProxyInstance(ProjectionAbsenceExecutionTest.class.getClassLoader(),
            new Class<?>[] {SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName", "getResultKey", "toString" -> name;
                case "getSelectionSet" -> selectionSet;
                case "getArguments" -> Map.of();
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}

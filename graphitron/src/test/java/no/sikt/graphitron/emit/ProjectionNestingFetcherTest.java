package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The nesting fetchers {@link NestingFetchers} renders, compiled beside the unit whose
 * absence flags they read and called on a row: Film.facts, whose absence the unit projects, answers
 * null where the row states it absent and the row where it does not; a nesting field the store states
 * no absence for answers the row whatever it holds, as Film.ratedRequired, a non-null nesting field the
 * store states never absent, does: an object of nulls rather than null. The unit is read from the
 * {@code scenarios/nesting-absence} fact document.
 */
@UnitTier
class ProjectionNestingFetcherTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "nestingfetcher";

    private static EmittedCodeHarness harness;
    private static Method facts;
    private static Method never;
    private static Method ratedRequired;
    private static String factsAlias;

    @BeforeAll
    static void emit() throws Exception {
        var units = FACTS.read("scenarios/nesting-absence", graph -> ProjectionQuery.read(graph.handle()));
        if (!(ProjectionEmitter.emitAll(units, PACKAGE).get("Film") instanceof ProjectionEmitter.Result.Emitted film)) {
            throw new IllegalStateException("Film is not emitted");
        }
        var factsField = NestingFetchers.of(units, type -> true, ConstructEmission.none()).field("Film.facts")
            .orElseThrow();
        // Film.facts as its unit projects it, and the same field as one the store states no absence for.
        var neverField = new NestingFetchers.Field("Film", "never", java.util.List.of(new NestingFetchers.Occurrence(
            "Film.never", "Film", java.util.List.of("never"), false, java.util.Optional.empty(), java.util.List.of())));
        var ratedRequiredField = NestingFetchers.of(units, type -> true, ConstructEmission.none())
            .field("Film.ratedRequired").orElseThrow();
        var host = TypeSpec.classBuilder("FilmFetchers").addModifiers(Modifier.PUBLIC)
            .addMethods(NestingFetchers.render(PACKAGE, factsField))
            .addMethods(NestingFetchers.render(PACKAGE, neverField))
            .addMethods(NestingFetchers.render(PACKAGE, ratedRequiredField))
            .build();
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", film.unit());
        compiled.put(PACKAGE + ".fetchers.FilmFetchers", host);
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
        var fetchers = harness.load(PACKAGE + ".fetchers.FilmFetchers");
        facts = fetchers.getMethod("facts", Object.class);
        never = fetchers.getMethod("never", Object.class);
        ratedRequired = fetchers.getMethod("ratedRequired", Object.class);
        factsAlias = (String) harness.load(PACKAGE + ".types.Film").getField("ABSENT$facts").get(null);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("the flag set: the nesting field answers null")
    void absent() throws Exception {
        assertThat(facts.invoke(null, row(true))).isNull();
    }

    @Test
    @DisplayName("the flag unset: the nesting field answers the row it is projected on")
    void present() throws Exception {
        var row = row(false);
        assertThat(facts.invoke(null, row)).isSameAs(row);
    }

    @Test
    @DisplayName("no absence stated: the nesting field answers the row whatever it holds")
    void neverAbsent() throws Exception {
        var row = row(true);
        assertThat(never.invoke(null, row)).isSameAs(row);
    }

    @Test
    @DisplayName("a non-null nesting field: answers the row, never null, reading no absence flag")
    void nonNullNestingFieldAnswersTheRow() throws Exception {
        var row = row(true);
        assertThat(ratedRequired.invoke(null, row)).isSameAs(row);
    }

    /** A row stating Film.facts absent or not, under the name its unit projects the flag. */
    private static Record row(boolean absent) {
        var flag = DSL.field(DSL.name(factsAlias), Boolean.class);
        var record = DSL.using(SQLDialect.POSTGRES).newRecord(flag);
        record.set(flag, absent);
        return record;
    }
}

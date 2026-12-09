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
 * The nesting fetchers {@link ProjectionEmitter#nestingFetcher} renders, compiled beside the unit whose
 * absence flags they read and called on a row: Film.facts, whose absence the unit projects, answers
 * null where the row states it absent and the selection asks for none of its fields taking no part,
 * its {@code @externalField} lowerTitle, and the row where it does not; a nesting field the store states
 * no absence for answers the row whatever it holds. The unit is read from the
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
    private static String factsAlias;
    private static graphql.schema.DataFetcher<?> factsRegistered;
    private static graphql.schema.DataFetcher<?> neverRegistered;
    private static java.util.Map<String, ProjectionQuery.Unit> units;

    @BeforeAll
    static void emit() throws Exception {
        units = FACTS.read("scenarios/nesting-absence", graph -> ProjectionQuery.read(graph.handle()));
        if (!(ProjectionEmitter.emitAll(units, PACKAGE).get("Film") instanceof ProjectionEmitter.Result.Emitted film)) {
            throw new IllegalStateException("Film is not emitted");
        }
        var arm = units.get("Film").arms().stream().filter(a -> a.field().equals("facts")).findFirst().orElseThrow();
        // Film.facts as its unit projects it, and the same field as one the store states no absence for.
        var factsNesting = ProjectionFlip.Nesting.of("Film", arm);
        var neverNesting = new ProjectionFlip.Nesting("Film.never", "Film", java.util.List.of("never"), false,
            java.util.List.of());
        var host = TypeSpec.classBuilder("FilmFetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(ProjectionEmitter.nestingFetcher(PACKAGE, factsNesting))
            .addMethod(ProjectionEmitter.nestingFetcher(PACKAGE, neverNesting))
            .build();
        // Each registered as the generated schema registers it.
        var fetchersClass = com.palantir.javapoet.ClassName.get(PACKAGE + ".fetchers", "FilmFetchers");
        var fetcher = com.palantir.javapoet.ParameterizedTypeName.get(
            com.palantir.javapoet.ClassName.get("graphql.schema", "DataFetcher"),
            com.palantir.javapoet.WildcardTypeName.subtypeOf(Object.class));
        var registrations = TypeSpec.classBuilder("Registrations").addModifiers(Modifier.PUBLIC)
            .addField(com.palantir.javapoet.FieldSpec.builder(fetcher, "FACTS", Modifier.PUBLIC, Modifier.STATIC,
                Modifier.FINAL).initializer(ProjectionEmitter.nestingRegistration(PACKAGE, fetchersClass, factsNesting)).build())
            .addField(com.palantir.javapoet.FieldSpec.builder(fetcher, "NEVER", Modifier.PUBLIC, Modifier.STATIC,
                Modifier.FINAL).initializer(ProjectionEmitter.nestingRegistration(PACKAGE, fetchersClass, neverNesting)).build())
            .build();
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", film.unit());
        compiled.put(PACKAGE + ".fetchers.FilmFetchers", host);
        compiled.put(PACKAGE + ".fetchers.Registrations", registrations);
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.LightFetcherClassGenerator.generate(PACKAGE)) {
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
        var fetchers = harness.load(PACKAGE + ".fetchers.FilmFetchers");
        facts = fetchers.getMethod("facts", graphql.schema.DataFetchingEnvironment.class);
        never = fetchers.getMethod("never", Object.class);
        factsAlias = (String) harness.load(PACKAGE + ".types.Film").getField("ABSENT$facts").get(null);
        var registered = harness.load(PACKAGE + ".fetchers.Registrations");
        factsRegistered = (graphql.schema.DataFetcher<?>) registered.getField("FACTS").get(null);
        neverRegistered = (graphql.schema.DataFetcher<?>) registered.getField("NEVER").get(null);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("the flag set and only fields taking part asked for: the nesting field answers null")
    void absent() throws Exception {
        assertThat(facts.invoke(null, env(row(true), "length", "description"))).isNull();
    }

    @Test
    @DisplayName("the flag set and a field taking no part asked for: the nesting field answers the row")
    void keptByASelectedField() throws Exception {
        var row = row(true);
        assertThat(facts.invoke(null, env(row, "length", "lowerTitle"))).isSameAs(row);
    }

    @Test
    @DisplayName("the flag unset: the nesting field answers the row it is projected on")
    void present() throws Exception {
        var row = row(false);
        assertThat(facts.invoke(null, env(row, "length"))).isSameAs(row);
    }

    @Test
    @DisplayName("registered as the schema registers them: one reading the selection by itself, one reading its source as a light read")
    void registered() throws Exception {
        var row = row(true);
        assertThat(factsRegistered).isNotInstanceOf(graphql.schema.LightDataFetcher.class);
        assertThat(factsRegistered.get(env(row, "lowerTitle"))).as("facts, lowerTitle asked for").isSameAs(row);
        assertThat(factsRegistered.get(env(row, "length"))).as("facts, length asked for").isNull();
        assertThat(neverRegistered).isInstanceOf(graphql.schema.LightDataFetcher.class);
        assertThat(neverRegistered.get(env(row))).as("never").isSameAs(row);
    }

    @Test
    @DisplayName("the fields that keep each nesting object are those taking no part in its absence, an inner nesting field's own below it")
    void whatKeepsEachNestingObject() {
        var keeps = new java.util.TreeMap<String, java.util.List<String>>();
        for (var unit : units.values()) {
            for (var arm : unit.arms()) {
                if (arm.nesting()) keeps.put(arm.coordinate(), ProjectionFlip.keepsOf(arm));
            }
        }
        assertThat(keeps)
            .containsEntry("Film.facts", java.util.List.of("lowerTitle"))
            .containsEntry("Film.extras", java.util.List.of("rated/lowerTitle"))
            .containsEntry("ProjectNote.about", java.util.List.of())
            .containsEntry("Customer.contact", java.util.List.of("address"))
            .containsEntry("City.place", java.util.List.of("lowercase"))
            // Never absent, so nothing has to keep it.
            .containsEntry("Language.names", java.util.List.of())
            .hasSize(6);
    }

    /**
     * An environment over {@code source} whose selection beneath the field holds {@code selected},
     * matched as graphql-java matches a plain field name: by the field's qualified name.
     */
    private static graphql.schema.DataFetchingEnvironment env(Object source, String... selected) {
        var names = java.util.Set.of(selected);
        var selectionSet = (graphql.schema.DataFetchingFieldSelectionSet) java.lang.reflect.Proxy.newProxyInstance(
            ProjectionNestingFetcherTest.class.getClassLoader(),
            new Class<?>[] {graphql.schema.DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "containsAnyOf" -> names.contains((String) args[0])
                    || java.util.Arrays.stream((String[]) args[1]).anyMatch(names::contains);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (graphql.schema.DataFetchingEnvironment) java.lang.reflect.Proxy.newProxyInstance(
            ProjectionNestingFetcherTest.class.getClassLoader(),
            new Class<?>[] {graphql.schema.DataFetchingEnvironment.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getSource" -> source;
                case "getSelectionSet" -> selectionSet;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    @Test
    @DisplayName("no absence stated: the nesting field answers the row whatever it holds")
    void neverAbsent() throws Exception {
        var row = row(true);
        assertThat(never.invoke(null, row)).isSameAs(row);
    }

    /** A row stating Film.facts absent or not, under the name its unit projects the flag. */
    private static Record row(boolean absent) {
        var flag = DSL.field(DSL.name(factsAlias), Boolean.class);
        var record = DSL.using(SQLDialect.POSTGRES).newRecord(flag);
        record.set(flag, absent);
        return record;
    }
}

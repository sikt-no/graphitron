package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.Condition;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Authored conditions taking a list or an array of a Java enum, directly and as a bean's member,
 * emitted from the store's rows, compiled and run against PostgreSQL: each element of a list of enum
 * names reaches the method as its constant, as the binding's stored extraction says. Read over the
 * {@code scenarios/binding-enum-extraction} fact document.
 */
@ExecutionTier
class EnumListConditionEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "enumconditions";
    private static final no.sikt.graphitron.rewrite.test.jooq.public_.tables.Film FILM = Tables.FILM;

    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> com.palantir.javapoet.CodeBlock.of("env.getGraphQlContext().get($S)", key),
        coordinate -> com.palantir.javapoet.CodeBlock.of("null"),
        (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
        new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE));

    private static EmittedCodeHarness harness;
    private static Map<String, Method> conditions;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<ConditionQuery.Row> rows, NodeIdDecodeQuery decodes,
                    Map<BuildQuery.Root, BuildQuery.Result> builds) {}
        var read = FACTS.read("scenarios/binding-enum-extraction",
            graph -> new Read(ConditionQuery.read(graph.handle()), NodeIdDecodeQuery.read(graph.handle()),
                BuildQuery.read(graph.handle())));
        var type = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        for (var row : read.rows()) {
            var name = row.coordinate().substring(row.coordinate().indexOf('.') + 1);
            if (ConditionEmitter.emit(row, name, read.decodes(), RUNTIME,
                    no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass(PACKAGE), read.builds())
                    instanceof ConditionEmitter.Result.Emitted emitted) {
                type.addMethod(emitted.method());
                emitted.helpers().forEach(type::addMethod);
            }
        }
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Conditions", type.build());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(List.of(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(units);
        conditions = new HashMap<>();
        for (var m : harness.load(PACKAGE + ".Conditions").getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) conditions.put(m.getName(), m);
        }
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    private static Condition condition(String name, Map<String, Object> args) throws Exception {
        return (Condition) conditions.get(name).invoke(null, FILM, args);
    }

    /** The films the condition selects, by key, in key order. */
    private static List<Integer> films(Condition condition) {
        return TestDatabase.dsl().select(FILM.FILM_ID).from(FILM).where(condition).orderBy(FILM.FILM_ID)
            .fetch(FILM.FILM_ID);
    }

    private static final List<String> NAMES = List.of("NC_17", "G");

    private static List<Integer> rated() {
        return films(FILM.RATING.in(MpaaRating.NC_17, MpaaRating.G));
    }

    @Test
    @DisplayName("a List of the Java enum takes each enum name as its constant")
    void list() throws Exception {
        assertThat(films(condition("filmsRatedIn", Map.of("ratings", NAMES)))).isNotEmpty().isEqualTo(rated());
    }

    @Test
    @DisplayName("an array of the Java enum takes each enum name as its constant")
    void array() throws Exception {
        assertThat(films(condition("filmsRatedInArray", Map.of("ratings", NAMES)))).isNotEmpty().isEqualTo(rated());
    }

    @Test
    @DisplayName("a bean's List member of the Java enum takes each enum name as its constant")
    void beanMember() throws Exception {
        assertThat(films(condition("filmsRatedInBean", Map.of("filter", Map.of("ratings", NAMES)))))
            .isNotEmpty().isEqualTo(rated());
    }

    @Test
    @DisplayName("an absent list reaches the method as null, which filters nothing")
    void absent() throws Exception {
        assertThat(films(condition("filmsRatedIn", Map.of()))).isEqualTo(films(DSL.noCondition()));
        assertThat(films(condition("filmsRatedInArray", Map.of()))).isEqualTo(films(DSL.noCondition()));
    }
}

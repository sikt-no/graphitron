package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.conditions.ParentKeyConditionFixtures;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.ActorRecord;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.jooq.Condition;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.Row1;
import org.jooq.Row2;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A condition method taking its batch's parent keys, emitted from the store's rows, compiled strictly
 * and called: the method takes the keys as the {@code RowN} every batched rows method holds them in,
 * and hands its {@code @condition} each declared shape, converted and complete, a repeated key
 * included. A method whose signature takes no keys has no such parameter. Read over the
 * {@code scenarios/condition-parent-keys} fact document; the {@code @condition} methods are
 * {@link ParentKeyConditionFixtures}, which record what they were handed.
 */
@PipelineTier
// Shares ParentKeyConditionFixtures.RECEIVED, which each test clears and reads.
@ResourceLock("ParentKeyConditionFixtures.RECEIVED")
class ConditionParentKeysEmitterTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "parentkeys";
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);
    private static final FillEmitter.Runtime RUNTIME = new FillEmitter.Runtime(
        key -> com.palantir.javapoet.CodeBlock.of("null"),
        coordinate -> com.palantir.javapoet.CodeBlock.of("null"),
        (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
        new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE));

    private static EmittedCodeHarness harness;
    private static Map<String, Method> conditions;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<ConditionQuery.Row> rows, NodeIdDecodeQuery decodes) {}
        var read = FACTS.read("scenarios/condition-parent-keys",
            graph -> new Read(ConditionQuery.read(graph.handle()), NodeIdDecodeQuery.read(graph.handle())));
        var type = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        for (var row : read.rows()) {
            var name = row.coordinate().replace('.', '_');
            var result = ConditionEmitter.emit(row, name, read.decodes(), RUNTIME,
                no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass(PACKAGE));
            if (result instanceof ConditionEmitter.Result.Emitted emitted) {
                type.addMethod(emitted.method());
                emitted.helpers().forEach(type::addMethod);
            }
        }
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Conditions", type.build());
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator.generate()) {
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

    @BeforeEach
    void reset() {
        ParentKeyConditionFixtures.RECEIVED.clear();
    }

    /** Calls a keys-taking method with {@code keys}, and answers what its condition was handed. */
    private static Collection<?> handed(String name, Object table, Collection<?> keys) throws Exception {
        var condition = (Condition) conditions.get(name).invoke(null, table, Map.of(), keys);
        assertThat(condition).isNotNull();
        assertThat(ParentKeyConditionFixtures.RECEIVED).hasSize(1);
        return ParentKeyConditionFixtures.RECEIVED.getFirst();
    }

    /** Three actors' keys as a batched rows method holds them, one repeated. */
    private static List<Row1<Integer>> actorKeys() {
        return List.of(DSL.row(1), DSL.row(2), DSL.row(2));
    }

    /** Two cast entries' keys, film_actor's (actor_id, film_id). */
    private static List<Row2<Integer, Integer>> castKeys() {
        return List.of(DSL.row(1, 3), DSL.row(2, 4));
    }

    @Test
    void aSetOfRecord1_holdsEachKeyOnce() throws Exception {
        var keys = handed("Actor_categoryFilmCounts", Tables.ACTOR_CATEGORY_FILM_COUNT, actorKeys());
        assertThat(keys).isInstanceOf(Set.class);
        assertThat(keys).extracting(key -> (Object) ((Record1<?>) key).value1()).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void aListOfRow1_holdsEveryKeyInTheBatchsOrder() throws Exception {
        var keys = handed("Actor_categoryFilmCountsConnection", Tables.ACTOR_CATEGORY_FILM_COUNT, actorKeys());
        assertThat(keys).isInstanceOf(List.class);
        assertThat(keys).allSatisfy(key -> assertThat(key).isInstanceOf(Row1.class));
        assertThat(keys).extracting(key -> (Object) ((org.jooq.Param<?>) ((Row1<?>) key).field1()).getValue())
            .containsExactly(1, 2, 2);
    }

    @Test
    void aListOfTheParentTablesRecords_holdsTheKeyOnEach() throws Exception {
        var keys = handed("Actor_categoryFilmCountsByRecords", Tables.ACTOR_CATEGORY_FILM_COUNT, actorKeys());
        assertThat(keys).allSatisfy(key -> assertThat(key).isInstanceOf(ActorRecord.class));
        assertThat(keys).extracting(key -> (Object) ((ActorRecord) key).getActorId()).containsExactly(1, 2, 2);
    }

    @Test
    void aSetOfRecord2_holdsTheCompositeKeyWhole() throws Exception {
        var keys = handed("FilmActor_categoryFilmCounts", Tables.ACTOR_CATEGORY_FILM_COUNT, castKeys());
        assertThat(keys).extracting(key -> List.<Object>of(((Record2<?, ?>) key).value1(), ((Record2<?, ?>) key).value2()))
            .containsExactlyInAnyOrder(List.of(1, 3), List.of(2, 4));
    }

    @Test
    void aListOfRow2_holdsTheCompositeKeyWhole() throws Exception {
        var keys = handed("FilmActor_categoryFilmCountsByRows", Tables.ACTOR_CATEGORY_FILM_COUNT, castKeys());
        assertThat(keys).extracting(key -> List.<Object>of(
                ((org.jooq.Param<?>) ((Row2<?, ?>) key).field1()).getValue(),
                ((org.jooq.Param<?>) ((Row2<?, ?>) key).field2()).getValue()))
            .containsExactly(List.of(1, 3), List.of(2, 4));
    }

    @Test
    void aMethodTakingNoKeys_hasNoKeysParameter() {
        assertThat(conditions.get("Actor_categoryFilmCounts").getParameterTypes())
            .as("a keys-taking method").endsWith(Collection.class);
        assertThat(conditions.get("Actor_categoryFilmCountsIn").getParameterTypes())
            .as("a method whose signature takes no keys").doesNotContain(Collection.class).hasSize(2);
    }
}

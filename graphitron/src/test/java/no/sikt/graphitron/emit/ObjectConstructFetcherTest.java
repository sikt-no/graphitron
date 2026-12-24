package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeSpec;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.OutcomeClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.services.LanguageHolder;
import no.sikt.graphitron.rewrite.test.services.LanguageRef;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Java a {@code @construct} under a service's object is emitted as, compiled and called on a real
 * {@link LanguageHolder}: the record of LanguageStub built off the holder's accessors, the key through
 * {@code ref().languageId()}, the number off the primitive {@code languageNumber()}, the label off
 * {@code label()}. Each construct is read as the {@code scenarios/construct-object-parent} fact
 * document states it: LanguageHolder.stub, absent under ALL over all three values; LanguageHolder.keyStub,
 * whose LanguageKey has a non-null key and so is absent under ANY over the key alone; and
 * LanguageHolderOutcome.stub, whose holder arrives as the {@code Outcome} its producer handed back.
 */
@PipelineTier
class ObjectConstructFetcherTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "objectconstruct";

    private static EmittedCodeHarness harness;
    private static Method stub;
    private static Method anyStub;
    private static Method outcomeStub;
    private static Class<?> success;
    private static Class<?> errorList;

    @BeforeAll
    static void emit() throws Exception {
        var constructs = FACTS.read("scenarios/construct-object-parent", graph -> ConstructEmission.read(graph.handle()));
        var stated = constructs.objectConstructs().get("LanguageHolder.stub");
        var any = constructs.objectConstructs().get("LanguageHolder.keyStub");
        var outcome = constructs.objectConstructs().get("LanguageHolderOutcome.stub");
        assertThat(any.mode()).as("the store states the key stub's absence").isEqualTo("ANY");
        assertThat(outcome.parentOutcome()).as("the store states the outcome's construct reads its value").isTrue();
        var outcomeClass = ClassName.get(PACKAGE + ".schema", OutcomeClassGenerator.CLASS_NAME);
        var holder = TypeSpec.classBuilder("LanguageHolderFetchers").addModifiers(Modifier.PUBLIC);
        for (var construct : List.of(stated, any)) {
            holder.addMethod(ObjectConstructEmitter.fetcher(PACKAGE, construct, constructs.types().get(construct.type()), outcomeClass));
        }
        var holderOutcome = TypeSpec.classBuilder("LanguageHolderOutcomeFetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(ObjectConstructEmitter.fetcher(PACKAGE, outcome, constructs.types().get(outcome.type()), outcomeClass));
        var compiled = new HashMap<String, TypeSpec>();
        for (var name : List.of(stated.type(), any.type())) {
            compiled.put(PACKAGE + ".constructs." + name, ProjectionEmitter.constructRecord(constructs.types().get(name)));
        }
        compiled.put(PACKAGE + ".fetchers.LanguageHolderFetchers", holder.build());
        compiled.put(PACKAGE + ".fetchers.LanguageHolderOutcomeFetchers", holderOutcome.build());
        for (TypeSpec spec : OutcomeClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(compiled);
        var holderFetchers = harness.load(PACKAGE + ".fetchers.LanguageHolderFetchers");
        stub = holderFetchers.getMethod("stub", DataFetchingEnvironment.class);
        anyStub = holderFetchers.getMethod("keyStub", DataFetchingEnvironment.class);
        outcomeStub = harness.load(PACKAGE + ".fetchers.LanguageHolderOutcomeFetchers")
            .getMethod("stub", DataFetchingEnvironment.class);
        var outcomeType = harness.load(PACKAGE + ".schema." + OutcomeClassGenerator.CLASS_NAME);
        success = harness.load(outcomeType.getName() + "$" + OutcomeClassGenerator.SUCCESS_CLASS);
        errorList = harness.load(outcomeType.getName() + "$" + OutcomeClassGenerator.ERROR_LIST_CLASS);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("present: the record is built off the holder's accessors, in the order the store states")
    void present() throws Exception {
        var built = stub.invoke(null, env(new LanguageHolder(5, 7, "Five", new LanguageRef(5))));
        assertThat(components(built)).containsExactly(5, 7, "Five");
    }

    @Test
    @DisplayName("ANY over the key: a null key builds nothing, while ALL builds the stub with the key null")
    void nullKeyUnderAny() throws Exception {
        var holder = new LanguageHolder(null, 7, "Five", new LanguageRef(null));
        assertThat(anyStub.invoke(null, env(holder))).isNull();
        assertThat(components(stub.invoke(null, env(holder)))).containsExactly(null, 7, "Five");
        assertThat(components(anyStub.invoke(null, env(new LanguageHolder(5, 7, null, new LanguageRef(5))))))
            .as("the label takes no part in the key stub's absence").containsExactly(5, null);
    }

    @Test
    @DisplayName("ALL: one null value is not absence, its component null")
    void oneNullUnderAll() throws Exception {
        var built = stub.invoke(null, env(new LanguageHolder(5, 7, null, new LanguageRef(5))));
        assertThat(components(built)).containsExactly(5, 7, null);
    }

    @Test
    @DisplayName("a null member midway in a chain reads as null instead of throwing")
    void nullIntermediate() throws Exception {
        var holder = new LanguageHolder(5, 7, "Five", null);
        assertThat(components(stub.invoke(null, env(holder)))).containsExactly(null, 7, "Five");
        assertThat(anyStub.invoke(null, env(holder))).isNull();
    }

    @Test
    @DisplayName("no holder builds nothing")
    void nullSource() throws Exception {
        assertThat(stub.invoke(null, env(null))).isNull();
        assertThat(anyStub.invoke(null, env(null))).isNull();
        assertThat(outcomeStub.invoke(null, env(null))).isNull();
    }

    @Test
    @DisplayName("a primitive accessor fills its boxed component and so never proves the stub absent")
    void primitiveAccessor() throws Exception {
        var built = stub.invoke(null, env(new LanguageHolder(null, 0, null, null)));
        assertThat(components(built)).containsExactly(null, 0, null);
    }

    @Test
    @DisplayName("an outcome parent: its success's value is the holder, its error list builds nothing")
    void outcomeParent() throws Exception {
        var holder = new LanguageHolder(5, 7, "Five", new LanguageRef(5));
        var succeeded = success.getConstructors()[0].newInstance(holder);
        assertThat(components(outcomeStub.invoke(null, env(succeeded)))).containsExactly(5, 7, "Five");
        var failed = errorList.getConstructors()[0].newInstance(List.of());
        assertThat(outcomeStub.invoke(null, env(failed))).isNull();
    }

    /** What graphql-java hands the construct field: the parent object as the source. */
    private static DataFetchingEnvironment env(Object source) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build();
    }

    private static List<Object> components(Object record) {
        assertThat(record).isNotNull();
        return Arrays.stream(record.getClass().getRecordComponents()).map(c -> read(c, record)).toList();
    }

    private static Object read(RecordComponent component, Object record) {
        try {
            return component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}

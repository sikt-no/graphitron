package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.TransactionProvider;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The wrapper {@link ServiceEmission} emits around a {@code transactionControl: SERVICE} field's call
 * when the field carries {@code @outbox} success messages, compiled beside the real emitted
 * {@code GraphitronTransactionProvider} and called. A stub call records what it sees of the provider
 * it was handed; a stub companion records that it ran. On the owned path the messages are the
 * provider's pre-commit step for the length of the call and the previous step comes back in a
 * {@code finally}; off it they are written once, after the call.
 */
@UnitTier
class ServiceCommitWrapperTest {

    private static final String PACKAGE = "com.example";
    private static final ClassName PROVIDER = OwnedScope.provider(PACKAGE);
    private static final ClassName PROBES = ClassName.get(PACKAGE, "Probes");

    private static EmittedCodeHarness harness;
    private static Class<?> providerClass;
    private static Class<?> preCommitClass;
    private static Method wrapper;
    private static List<String> events;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void compile() throws Exception {
        Map<String, TypeSpec> units = new LinkedHashMap<>();
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        units.put(PROBES.canonicalName(), probes());
        harness = EmittedCodeHarness.compile(units);
        providerClass = harness.load(PROVIDER.canonicalName());
        preCommitClass = harness.load(PROVIDER.canonicalName() + "$PreCommit");
        var probes = harness.load(PROBES.canonicalName());
        wrapper = probes.getDeclaredMethod("writeWritten", graphql.schema.DataFetchingEnvironment.class, DSLContext.class);
        wrapper.setAccessible(true);
        events = (List<String>) probes.getDeclaredField("EVENTS").get(null);
    }

    @AfterAll
    static void close() {
        if (harness != null) {
            harness.close();
        }
    }

    @BeforeEach
    void reset() throws Exception {
        events.clear();
        harness.load(PROBES.canonicalName()).getDeclaredField("failure").set(null, null);
    }

    /**
     * The wrapper, a stub call that reports whether a step is installed and runs it, and a stub
     * companion that records it ran.
     */
    private static TypeSpec probes() {
        var env = ClassName.get("graphql.schema", "DataFetchingEnvironment");
        var dslContext = ClassName.get("org.jooq", "DSLContext");
        var string = TypeName.get(String.class);
        var call = MethodSpec.methodBuilder("writeCall")
            .addModifiers(Modifier.STATIC)
            .returns(string)
            .addParameter(env, "env")
            .addParameter(dslContext, "dsl")
            .addStatement("$T provider = $T.of(dsl)", PROVIDER, PROVIDER)
            .beginControlFlow("if (provider == null)")
            .addStatement("EVENTS.add($S)", "call off the owned path")
            .nextControlFlow("else")
            .addStatement("$T step = provider.beforeOutermostCommit(null)", OwnedScope.preCommit(PROVIDER))
            .addStatement("provider.beforeOutermostCommit(step)")
            .addStatement("EVENTS.add(step == null ? $S : $S)", "call, no step", "call, step installed")
            .beginControlFlow("if (step != null)")
            .addStatement("step.run(dsl)")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (failure != null)")
            .addStatement("throw failure")
            .endControlFlow()
            .addStatement("return $S", "written")
            .build();
        var companion = MethodSpec.methodBuilder("outboxWrite")
            .addModifiers(Modifier.STATIC)
            .addParameter(dslContext, "tx")
            .addParameter(env, "env")
            .addStatement("EVENTS.add($S)", "message")
            .build();
        var written = MethodSpec.methodBuilder("writeWritten")
            .addModifiers(Modifier.STATIC)
            .returns(string)
            .addParameter(env, "env")
            .addParameter(dslContext, "dsl")
            .addException(Exception.class)
            .addCode(ServiceEmission.serviceCommits(PROVIDER, "outboxWrite", "writeCall", PROBES, string, string, false))
            .build();
        return TypeSpec.classBuilder(PROBES)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addField(FieldSpec.builder(ParameterizedTypeName.get(List.class, String.class), "EVENTS",
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T<>()", java.util.ArrayList.class)
                .build())
            .addField(FieldSpec.builder(RuntimeException.class, "failure", Modifier.PUBLIC, Modifier.STATIC).build())
            .addMethod(call)
            .addMethod(companion)
            .addMethod(written)
            .build();
    }

    @Test
    void onTheOwnedPath_theMessagesAreTheStepForTheCall_andThePreviousStepComesBack() throws Throwable {
        Object provider = provider();
        Object previous = step();
        install(provider, previous);

        assertThat(call(owned(provider, SQLDialect.POSTGRES))).isEqualTo("written");

        assertThat(events).containsExactly("call, step installed", "message");
        assertThat(install(provider, null)).as("the step it replaced, restored").isSameAs(previous);
    }

    @Test
    void whenTheServiceThrows_thePreviousStepStillComesBack() throws Throwable {
        Object provider = provider();
        Object previous = step();
        install(provider, previous);
        var boom = new IllegalStateException("the service failed");
        harness.load(PROBES.canonicalName()).getDeclaredField("failure").set(null, boom);

        assertThatThrownBy(() -> call(owned(provider, SQLDialect.POSTGRES))).isSameAs(boom);

        assertThat(install(provider, null)).isSameAs(previous);
    }

    @Test
    void anUnsupportedDialect_isRefusedBeforeTheServiceIsCalled() throws Throwable {
        Object provider = provider();

        assertThatThrownBy(() -> call(owned(provider, SQLDialect.H2)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("PostgreSQL or Oracle");

        assertThat(events).as("the service never ran").isEmpty();
        assertThat(install(provider, null)).as("and no step was left behind").isNull();
    }

    @Test
    void offTheOwnedPath_theMessagesAreWrittenOnce_afterTheServiceReturned() throws Throwable {
        var dsl = DSL.using(new MockConnection(ctx -> new MockResult[]{new MockResult(0, null)}), SQLDialect.POSTGRES);

        assertThat(call(dsl)).isEqualTo("written");

        assertThat(events).containsExactly("call off the owned path", "message");
    }

    private static String call(DSLContext dsl) throws Throwable {
        try {
            return (String) wrapper.invoke(null, null, dsl);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object provider() throws Exception {
        var policy = harness.load(PROVIDER.canonicalName() + "$CommitPolicy").getField("COMMIT").get(null);
        java.util.function.Consumer<String> ignored = caller -> {};
        return providerClass.getConstructors()[0].newInstance(
            new MockConnection(ctx -> new MockResult[]{new MockResult(0, null)}), policy, ignored, ignored);
    }

    private static DSLContext owned(Object provider, SQLDialect dialect) {
        return DSL.using(new MockConnection(ctx -> new MockResult[]{new MockResult(1, null)}), dialect)
            .configuration().derive((TransactionProvider) provider).dsl();
    }

    private static Object step() {
        return Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{preCommitClass}, (p, m, a) -> switch (m.getName()) {
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "toString" -> "previous";
            default -> null;
        });
    }

    private static Object install(Object provider, Object step) throws Throwable {
        try {
            return providerClass.getMethod("beforeOutermostCommit", preCommitClass).invoke(provider, step);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}

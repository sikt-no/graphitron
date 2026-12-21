package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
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
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The wrapper {@link ServiceEmission} emits around a {@code transactionControl: SERVICE} field's call
 * when the field carries {@code @outbox} messages, compiled beside the real emitted
 * {@code GraphitronTransactionProvider} and called. A stub call records what it sees of the provider
 * it was handed and opens and closes transactions through the step it finds; stub companions record
 * that they ran. With begin messages configured, the step writes the begin message first in each
 * outermost transaction until one has committed and the continuation after, for the length of the
 * call, and the previous step comes back in a {@code finally}; without them no step is installed. The
 * success messages are written once the call returned with a success, on and off the owned path,
 * whether or not the service committed anything.
 */
@UnitTier
class ServiceCommitWrapperTest {

    private static final String PACKAGE = "com.example";
    private static final ClassName PROVIDER = OwnedScope.provider(PACKAGE);
    private static final ClassName PROBES = ClassName.get(PACKAGE, "Probes");
    private static final ClassName ANSWER = PROBES.nestedClass("Answer");

    private static EmittedCodeHarness harness;
    private static Class<?> providerClass;
    private static Class<?> stepClass;
    private static Method withBegin;
    private static Method withoutBegin;
    private static Method validated;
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
        stepClass = harness.load(PROVIDER.canonicalName() + "$" + OwnedScope.OUTERMOST_STEP_INTERFACE_NAME);
        var probes = harness.load(PROBES.canonicalName());
        withBegin = wrapper(probes, "withBegin");
        withoutBegin = wrapper(probes, "withoutBegin");
        validated = wrapper(probes, "validated");
        events = (List<String>) probes.getDeclaredField("EVENTS").get(null);
    }

    private static Method wrapper(Class<?> probes, String name) throws NoSuchMethodException {
        var method = probes.getDeclaredMethod(name, graphql.schema.DataFetchingEnvironment.class, DSLContext.class);
        method.setAccessible(true);
        return method;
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
        var probes = harness.load(PROBES.canonicalName());
        probes.getDeclaredField("failure").set(null, null);
        probes.getDeclaredField("refuse").setBoolean(null, false);
    }

    /**
     * Three wrappers, with begin messages, without, and over a call that answers an outcome; a stub
     * call that reports whether a step is installed and opens three transactions through it, the first
     * rolled back; and stub companions that record they ran.
     */
    private static TypeSpec probes() {
        var env = ClassName.get("graphql.schema", "DataFetchingEnvironment");
        var dslContext = ClassName.get("org.jooq", "DSLContext");
        var string = TypeName.get(String.class);
        var t = TypeVariableName.get("T");
        var answer = TypeSpec.interfaceBuilder(ANSWER)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.SEALED)
            .addTypeVariable(t)
            .addType(TypeSpec.recordBuilder("Success")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addTypeVariable(t)
                .recordConstructor(MethodSpec.constructorBuilder().addParameter(t, "value").build())
                .addSuperinterface(ParameterizedTypeName.get(ANSWER, t))
                .build())
            .addType(TypeSpec.recordBuilder("Refused")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addTypeVariable(t)
                .addSuperinterface(ParameterizedTypeName.get(ANSWER, t))
                .build())
            .build();
        var answered = ParameterizedTypeName.get(ANSWER, string);
        var step = OwnedScope.outermostStep(PROVIDER);
        var call = MethodSpec.methodBuilder("writeCall")
            .addModifiers(Modifier.STATIC)
            .returns(string)
            .addParameter(env, "env")
            .addParameter(dslContext, "dsl")
            .addStatement("$T provider = $T.of(dsl)", PROVIDER, PROVIDER)
            .beginControlFlow("if (provider == null)")
            .addStatement("EVENTS.add($S)", "call off the owned path")
            .nextControlFlow("else")
            .addStatement("$T step = provider.onOutermost(null)", step)
            .addStatement("provider.onOutermost(step)")
            .addStatement("EVENTS.add(step == null ? $S : $S)", "call, no step", "call, step installed")
            .beginControlFlow("if (step != null)")
            .addStatement("step.outermostBegun(dsl)")
            .addStatement("step.outermostClosed(false)")
            .addStatement("step.outermostBegun(dsl)")
            .addStatement("step.outermostClosed(true)")
            .addStatement("step.outermostBegun(dsl)")
            .addStatement("step.outermostClosed(true)")
            .endControlFlow()
            .endControlFlow()
            .beginControlFlow("if (failure != null)")
            .addStatement("throw failure")
            .endControlFlow()
            .addStatement("return $S", "written")
            .build();
        var validatedCall = MethodSpec.methodBuilder("validatedCall")
            .addModifiers(Modifier.STATIC)
            .returns(answered)
            .addParameter(env, "env")
            .addParameter(dslContext, "dsl")
            .addStatement("EVENTS.add($S)", "call")
            .addStatement("return refuse ? new $T<>() : new $T<>($S)", ANSWER.nestedClass("Refused"),
                ANSWER.nestedClass("Success"), "written")
            .build();
        var begin = companion("outboxBeginWrite", env, dslContext, "begin").build();
        var continuation = companion("outboxContinueWrite", env, dslContext, "continuation").build();
        var success = MethodSpec.methodBuilder("outboxWrite")
            .addModifiers(Modifier.STATIC)
            .addParameter(dslContext, "tx")
            .addParameter(env, "env")
            .addParameter(string, "result")
            .addStatement("EVENTS.add($S + result)", "message after ")
            .build();
        var steps = Optional.of(new ServiceEmission.BeginSteps("outboxBeginWrite", Optional.of("outboxContinueWrite")));
        return TypeSpec.classBuilder(PROBES)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addType(answer)
            .addField(FieldSpec.builder(ParameterizedTypeName.get(List.class, String.class), "EVENTS",
                    Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T<>()", java.util.ArrayList.class)
                .build())
            .addField(FieldSpec.builder(RuntimeException.class, "failure", Modifier.PUBLIC, Modifier.STATIC).build())
            .addField(FieldSpec.builder(boolean.class, "refuse", Modifier.PUBLIC, Modifier.STATIC).build())
            .addMethod(call)
            .addMethod(validatedCall)
            .addMethod(begin)
            .addMethod(continuation)
            .addMethod(success)
            .addMethod(wrapperMethod("withBegin", string, env, dslContext,
                ServiceEmission.serviceCommits(PROVIDER, steps, Optional.of("outboxWrite"), "writeCall", PROBES,
                    string, string, false)))
            .addMethod(wrapperMethod("withoutBegin", string, env, dslContext,
                ServiceEmission.serviceCommits(PROVIDER, Optional.empty(), Optional.of("outboxWrite"), "writeCall",
                    PROBES, string, string, false)))
            .addMethod(wrapperMethod("validated", answered, env, dslContext,
                ServiceEmission.serviceCommits(PROVIDER, Optional.empty(), Optional.of("outboxWrite"),
                    "validatedCall", PROBES, answered, string, true)))
            .build();
    }

    private static MethodSpec.Builder companion(String name, ClassName env, ClassName dslContext, String event) {
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.STATIC)
            .addParameter(dslContext, "tx")
            .addParameter(env, "env")
            .addStatement("EVENTS.add($S)", event);
    }

    private static MethodSpec wrapperMethod(String name, TypeName returns, ClassName env, ClassName dslContext,
                                            com.palantir.javapoet.CodeBlock code) {
        return MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.STATIC)
            .returns(returns)
            .addParameter(env, "env")
            .addParameter(dslContext, "dsl")
            .addException(Exception.class)
            .addCode(code)
            .build();
    }

    @Test
    void withBeginMessages_theStepWritesTheBeginUntilOneCommits_thenTheContinuation_andThePreviousStepComesBack()
            throws Throwable {
        Object provider = provider();
        Object previous = step();
        install(provider, previous);

        assertThat(call(withBegin, owned(provider))).isEqualTo("written");

        assertThat(events).containsExactly("call, step installed", "begin", "begin", "continuation",
            "message after written");
        assertThat(install(provider, null)).as("the step it replaced, restored").isSameAs(previous);
    }

    @Test
    void whenTheServiceThrows_thePreviousStepStillComesBack_andNoSuccessMessageIsWritten() throws Throwable {
        Object provider = provider();
        Object previous = step();
        install(provider, previous);
        var boom = new IllegalStateException("the service failed");
        harness.load(PROBES.canonicalName()).getDeclaredField("failure").set(null, boom);

        assertThatThrownBy(() -> call(withBegin, owned(provider))).isSameAs(boom);

        assertThat(events).doesNotContain("message after written");
        assertThat(install(provider, null)).isSameAs(previous);
    }

    @Test
    void withoutBeginMessages_noStepIsInstalled_andTheSuccessMessageFollowsACallThatCommittedNothing()
            throws Throwable {
        Object provider = provider();

        assertThat(call(withoutBegin, owned(provider))).isEqualTo("written");

        assertThat(events).containsExactly("call, no step", "message after written");
    }

    @Test
    void aValidationRefusal_writesNoSuccessMessage() throws Throwable {
        harness.load(PROBES.canonicalName()).getDeclaredField("refuse").setBoolean(null, true);

        call(validated, owned(provider()));

        assertThat(events).containsExactly("call");
    }

    @Test
    void aSuccessOutcome_writesTheSuccessMessageWithItsValue() throws Throwable {
        call(validated, owned(provider()));

        assertThat(events).containsExactly("call", "message after written");
    }

    @Test
    void offTheOwnedPath_noStepIsInstalled_andTheMessagesAreWrittenOnce_afterTheServiceReturned() throws Throwable {
        var dsl = DSL.using(new MockConnection(ctx -> new MockResult[]{new MockResult(0, null)}), SQLDialect.POSTGRES);

        assertThat(call(withBegin, dsl)).isEqualTo("written");

        assertThat(events).containsExactly("call off the owned path", "message after written");
    }

    private static Object call(Method wrapper, DSLContext dsl) throws Throwable {
        try {
            return wrapper.invoke(null, null, dsl);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object provider() throws Exception {
        var policy = harness.load(PROVIDER.canonicalName() + "$CommitPolicy").getField("COMMIT").get(null);
        java.util.function.Consumer<String> ignored = caller -> {};
        return providerClass.getConstructors()[0].newInstance(
            new MockConnection(ctx -> new MockResult[]{new MockResult(0, null)}), policy, ignored,
            (java.util.function.Consumer<Runnable>) Runnable::run);
    }

    private static DSLContext owned(Object provider) {
        return DSL.using(new MockConnection(ctx -> new MockResult[]{new MockResult(1, null)}), SQLDialect.POSTGRES)
            .configuration().derive((TransactionProvider) provider).dsl();
    }

    private static Object step() {
        return Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{stepClass}, (p, m, a) -> switch (m.getName()) {
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "toString" -> "previous";
            default -> null;
        });
    }

    private static Object install(Object provider, Object step) throws Throwable {
        try {
            return providerClass.getMethod("onOutermost", stepClass).invoke(provider, step);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}

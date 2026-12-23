package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.Scalars;
import graphql.execution.ExecutionId;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.GraphQLFieldDefinition;
import no.sikt.graphitron.rewrite.generators.schema.ErrorRouterClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionRuntimeClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code KeyLimits} compiled at Java 17 beside the runtime it reads its defaults from, and called
 * directly: how a lookup's lists are summed over an operation, when the limit is asked, and how an
 * answer is read. The hooks are put into the request's {@code GraphQLContext} under their classes, as
 * the instrumentation publishes a runtime's and an escape-hatch caller puts its own.
 */
@UnitTier
class KeyLimitsTest {

    private static final String PACKAGE = "com.example";
    private static final String SCHEMA_PACKAGE = PACKAGE + ".schema";

    private static EmittedCodeHarness harness;
    private static Class<?> keyLimits;
    private static Class<?> representationLimit;
    private static Class<?> nodeIdLimit;
    private static Class<?> clientException;

    @BeforeAll
    static void compile() {
        var lookups = new KeyLimitsEmitter.Lookups(true, true);
        Map<String, TypeSpec> units = new LinkedHashMap<>();
        for (TypeSpec spec : ConnectionRuntimeClassGenerator.generate(PACKAGE, SessionIdentityRows.empty(),
                ConnectionKeyShape.none(), null, false, false, FanOutLeases.none(), lookups)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : no.sikt.graphitron.rewrite.generators.util.GraphitronConnectionInstrumentationGenerator
                .generate(PACKAGE, null, SessionIdentityRows.empty(), false, lookups)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : ErrorRouterClassGenerator.generate(PACKAGE)) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        for (TypeSpec spec : java.util.List.of(KeyLimitsEmitter.representationLimit(PACKAGE),
                KeyLimitsEmitter.nodeIdLimit(PACKAGE), KeyLimitsEmitter.keyLimits(PACKAGE, lookups))) {
            units.put(SCHEMA_PACKAGE + "." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        keyLimits = harness.load(SCHEMA_PACKAGE + "." + KeyLimitsEmitter.CLASS_NAME);
        representationLimit = harness.load(SCHEMA_PACKAGE + "." + KeyLimitsEmitter.REPRESENTATION_LIMIT);
        nodeIdLimit = harness.load(SCHEMA_PACKAGE + "." + KeyLimitsEmitter.NODE_ID_LIMIT);
        clientException = harness.load(SCHEMA_PACKAGE + ".GraphitronClientException");
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    void exactlyTheLimitIsAdmitted_andOneMoreIsRefused() throws Throwable {
        var context = withNodeIdLimit(env -> 3);
        assertThatCode(() -> admitNodeIds(env(context, "a"), 3)).doesNotThrowAnyException();
        var fresh = withNodeIdLimit(env -> 3);
        assertThatThrownBy(() -> admitNodeIds(env(fresh, "a"), 4)).isInstanceOf(clientException)
            .hasMessage("nodes takes at most 3 ids in one request, and this request gives more."
                + " Split the ids over several requests.");
    }

    @Test
    void twoListsOfOneOperationAreSummed() throws Throwable {
        var context = withNodeIdLimit(env -> 3);
        admitNodeIds(env(context, "a"), 2);
        assertThatThrownBy(() -> admitNodeIds(env(context, "a"), 2)).isInstanceOf(clientException);
    }

    @Test
    void aListAfterTheCrossingIsRefusedToo() throws Throwable {
        var context = withNodeIdLimit(env -> 3);
        assertThatThrownBy(() -> admitNodeIds(env(context, "a"), 4)).isInstanceOf(clientException);
        assertThatThrownBy(() -> admitNodeIds(env(context, "a"), 1)).isInstanceOf(clientException);
    }

    @Test
    void theRefusalNamesTheFieldAsTheSchemaNamesIt() {
        var context = withNodeIdLimit(env -> 1);
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(context)
            .executionId(ExecutionId.from("a"))
            .fieldDefinition(GraphQLFieldDefinition.newFieldDefinition().name("allNodes").type(Scalars.GraphQLString).build())
            .build();
        assertThatThrownBy(() -> admitNodeIds(env, 2)).isInstanceOf(clientException)
            .hasMessageStartingWith("allNodes takes at most 1 ids in one request");
    }

    @Test
    void theRepresentationRefusalSaysToAskForFewerEntities() {
        var context = withRepresentationLimit(env -> 2);
        assertThatThrownBy(() -> admitRepresentations(env(context, "a"), 3)).isInstanceOf(clientException)
            .hasMessage("_entities takes at most 2 representations in one request, and this request gives more."
                + " Ask for fewer entities in one request.");
    }

    @Test
    void theTwoLookupsAreCountedApart() throws Throwable {
        var context = GraphQLContext.newContext().build();
        context.put(nodeIdLimit, hook(nodeIdLimit, "maxNodeIds", env -> 3));
        context.put(representationLimit, hook(representationLimit, "maxRepresentations", env -> 3));
        admitRepresentations(env(context, "a"), 3);
        assertThatCode(() -> admitNodeIds(env(context, "a"), 3)).doesNotThrowAnyException();
    }

    @Test
    void theLimitIsAskedOncePerOperation() throws Throwable {
        var asked = new AtomicInteger();
        var context = withNodeIdLimit(env -> {
            asked.incrementAndGet();
            return 10;
        });
        admitNodeIds(env(context, "a"), 2);
        admitNodeIds(env(context, "a"), 2);
        admitNodeIds(env(context, "a"), 2);
        assertThat(asked).hasValue(1);
    }

    @Test
    void aThrowingLimitLeavesTheDefault() throws Throwable {
        var context = withNodeIdLimit(env -> {
            throw new IllegalStateException("boom");
        });
        admitNodeIds(env(context, "a"), KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT);
        assertThatThrownBy(() -> admitNodeIds(env(context, "a"), 1)).isInstanceOf(clientException);
    }

    @Test
    void withNoLimitTheDefaultsHold() throws Throwable {
        admitNodeIds(env(GraphQLContext.newContext().build(), "a"), KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT);
        assertThatThrownBy(() -> admitNodeIds(env(GraphQLContext.newContext().build(), "a"),
            KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT + 1)).isInstanceOf(clientException);
        admitRepresentations(env(GraphQLContext.newContext().build(), "a"), KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT);
        assertThatThrownBy(() -> admitRepresentations(env(GraphQLContext.newContext().build(), "a"),
            KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT + 1)).isInstanceOf(clientException);
    }

    @Test
    void theDefaultsAreTheRuntimesConstants() throws Throwable {
        Class<?> runtime = harness.load(SCHEMA_PACKAGE + ".GraphitronRuntime");
        assertThat(runtime.getField(KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT_FIELD).get(null))
            .isEqualTo(KeyLimitsEmitter.DEFAULT_NODE_ID_LIMIT);
        assertThat(runtime.getField(KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT_FIELD).get(null))
            .isEqualTo(KeyLimitsEmitter.DEFAULT_REPRESENTATION_LIMIT);
    }

    @Test
    void zeroAndANegativeAnswerAdmitNothing() {
        for (int answer : new int[]{0, -5}) {
            var context = withNodeIdLimit(env -> answer);
            assertThatThrownBy(() -> admitNodeIds(env(context, "a"), 1)).as("answer %d", answer)
                .isInstanceOf(clientException)
                .hasMessageContaining("at most 0 ids");
        }
    }

    @Test
    void aLimitThatPutsAnEntryInTheContextWorks() throws Throwable {
        var context = GraphQLContext.newContext().build();
        context.put(nodeIdLimit, hook(nodeIdLimit, "maxNodeIds", env -> {
            env.getGraphQlContext().put("seen", true);
            return 5;
        }));
        admitNodeIds(env(context, "a"), 5);
        assertThat((Boolean) context.get("seen")).isTrue();
    }

    @Test
    void twoExecutionsSharingAContextAreCountedApart() throws Throwable {
        var context = withNodeIdLimit(env -> 3);
        admitNodeIds(env(context, "first"), 3);
        assertThatCode(() -> admitNodeIds(env(context, "second"), 3)).doesNotThrowAnyException();
    }

    // --- helpers -----------------------------------------------------------------------------------

    private static GraphQLContext withNodeIdLimit(ToIntFunction<DataFetchingEnvironment> limit) {
        var context = GraphQLContext.newContext().build();
        context.put(nodeIdLimit, hook(nodeIdLimit, "maxNodeIds", limit));
        return context;
    }

    private static GraphQLContext withRepresentationLimit(ToIntFunction<DataFetchingEnvironment> limit) {
        var context = GraphQLContext.newContext().build();
        context.put(representationLimit, hook(representationLimit, "maxRepresentations", limit));
        return context;
    }

    /** A generated limit hook answering through {@code limit}. */
    private static Object hook(Class<?> hookClass, String methodName, ToIntFunction<DataFetchingEnvironment> limit) {
        return Proxy.newProxyInstance(harness.classLoader(), new Class<?>[]{hookClass},
            (proxy, method, args) -> switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "TestLimit";
                default -> {
                    if (!method.getName().equals(methodName)) throw new AssertionError(method.getName());
                    yield limit.applyAsInt((DataFetchingEnvironment) args[0]);
                }
            });
    }

    private static DataFetchingEnvironment env(GraphQLContext context, String executionId) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(context)
            .executionId(ExecutionId.from(executionId))
            .executionStepInfo(graphql.execution.ExecutionStepInfo.newExecutionStepInfo()
                .type(Scalars.GraphQLString)
                .path(graphql.execution.ResultPath.rootPath().segment("nodes"))
                .build())
            .build();
    }

    private static void admitNodeIds(DataFetchingEnvironment env, int count) throws Throwable {
        invoke(KeyLimitsEmitter.ADMIT_NODE_IDS, env, count);
    }

    private static void admitRepresentations(DataFetchingEnvironment env, int count) throws Throwable {
        invoke(KeyLimitsEmitter.ADMIT_REPRESENTATIONS, env, count);
    }

    private static void invoke(String method, DataFetchingEnvironment env, int count) throws Throwable {
        try {
            keyLimits.getMethod(method, DataFetchingEnvironment.class, int.class).invoke(null, env, count);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}

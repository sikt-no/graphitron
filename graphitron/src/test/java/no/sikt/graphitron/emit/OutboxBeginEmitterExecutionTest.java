package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.execution.ExecutionId;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.OutboxFailureRuntime;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OutboxEmitter}'s begin and continuation companions, compiled and run against PostgreSQL. The
 * rows are read from fact documents: {@code scenarios/outbox-service-transactions}, whose fields carry
 * the configured begin message and, for the service that owns its transactions, its continuation;
 * {@code scenarios/outbox-begin-duplicate-event}, whose {@code Mutation.first} overrides it with its
 * own {@code on: BEGIN}; and {@code scenarios/outbox-begin-routine-target}, whose begin messages, its
 * configured one, a field's own and their continuations, go to the {@code <function>} target. Each case calls a companion inside a transaction it rolls back
 * and reads back the message it wrote: its type and its payload, the execution id included.
 */
@ExecutionTier
class OutboxBeginEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "outboxbeginrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);
    private static final String EXECUTION = "execution-1";
    private static final String ALIAS = "made";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;

    @BeforeAll
    static void emit() throws Exception {
        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the documents' begin messages read no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("a begin message reads no $error");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("a begin message reads no $error");
                }
            });
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper());
        var companions = new java.util.ArrayList<MethodSpec>();
        FACTS.read("scenarios/outbox-service-transactions", graph -> {
            var rows = OutboxQuery.read(graph.handle());
            companions.addAll(OutboxEmitter.renderBegin(rows.rowFor("Mutation", "writeInField").orElseThrow(),
                PACKAGE, runtime));
            companions.addAll(OutboxEmitter.renderBegin(rows.rowFor("Mutation", "writeOwn").orElseThrow(),
                PACKAGE, runtime));
            return null;
        });
        FACTS.read("scenarios/outbox-begin-duplicate-event", graph -> companions.addAll(OutboxEmitter.renderBegin(
            OutboxQuery.read(graph.handle()).rowFor("Mutation", "first").orElseThrow(), PACKAGE, runtime)));
        // The routine target's companions are named as the table target's are; they are told apart by host.
        var routineHost = TypeSpec.classBuilder("RoutineFetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper());
        FACTS.read("scenarios/outbox-begin-routine-target", graph -> {
            var rows = OutboxQuery.read(graph.handle());
            for (var field : List.of("writeInField", "writeOwn", "writeOwnApplied")) {
                routineHost.addMethods(OutboxEmitter.renderBegin(rows.rowFor("Mutation", field).orElseThrow(),
                    PACKAGE, runtime));
            }
            return null;
        });
        host.addMethods(companions);
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Fetchers", host.build());
        units.put(PACKAGE + ".RoutineFetchers", routineHost.build());
        harness = EmittedCodeHarness.compile(units);
        methods = new HashMap<>();
        for (var className : List.of("Fetchers", "RoutineFetchers")) {
            for (var m : harness.load(PACKAGE + "." + className).getDeclaredMethods()) {
                m.setAccessible(true);
                methods.put(className + "." + m.getName(), m);
            }
        }
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** What a transaction that is rolled back hands out: the messages it wrote, type and payload. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient List<Map<String, String>> messages;

        RolledBack(List<Map<String, String>> messages) {
            super(null, null, false, false);
            this.messages = messages;
        }
    }

    /**
     * The messages {@code companion} writes for {@code arguments}, each its type and its payload's keys
     * as JSON text, read in a transaction that is rolled back so no message outlives the case.
     */
    private static List<Map<String, String>> written(String companion, Map<String, Object> arguments) {
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .executionId(ExecutionId.from(EXECUTION))
            .mergedField(graphql.execution.MergedField.newMergedField(
                graphql.language.Field.newField("field").alias(ALIAS).build()).build())
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext tx = DSL.using(configuration);
                try {
                    methods.get(companion).invoke(null, tx, env);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
                }
                var out = new java.util.ArrayList<Map<String, String>>();
                // The rows this transaction wrote, which no other test's committed rows are.
                for (var message : tx.fetch("select id::text, type, written_by from outbox"
                        + " where xmin = pg_current_xact_id()::xid order by ctid")) {
                    var one = new LinkedHashMap<String, String>();
                    one.put("type", message.get(1, String.class));
                    // The function target's rows say they came through it; the table target's carry the default.
                    if ("routine".equals(message.get(2, String.class))) one.put("written_by", "routine");
                    tx.fetch("select e.key, e.value::text from outbox o, jsonb_each(o.payload::jsonb) e"
                            + " where o.id::text = ? order by e.key", message.get(0, String.class))
                        .forEach(r -> one.put(r.get(0, String.class), r.get(1, String.class)));
                    out.add(one);
                }
                throw new RolledBack(out);
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.messages;
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    @Test
    void aConfiguredBegin_writesTheCommonPayload_underTheDefaultEvent() {
        assertThat(written("Fetchers.outboxBeginWriteInField", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "Mutation.writeInField.begin", "execution", "\"" + EXECUTION + "\"",
                "response", "\"" + ALIAS + "\""));
    }

    @Test
    void theContinuation_writesTheSameKeys_underTheContinuationEvent() {
        assertThat(written("Fetchers.outboxBeginWriteOwn", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "Mutation.writeOwn.begin", "execution", "\"" + EXECUTION + "\"",
                "response", "\"" + ALIAS + "\""));
        assertThat(written("Fetchers.outboxContinueWriteOwn", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "Mutation.writeOwn.begin.cont", "execution", "\"" + EXECUTION + "\"",
                "response", "\"" + ALIAS + "\""));
    }

    @Test
    void anOverridingBegin_writesItsOwnMapping_underTheConfiguredEvent() {
        assertThat(written("Fetchers.outboxBeginFirst", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "Context", "marker", "\"m\""));
    }

    @Test
    void aConfiguredBegin_toTheFunctionTarget_carriesBothConfiguredPayloads() {
        assertThat(written("RoutineFetchers.outboxBeginWriteInField", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "RoutineContext", "written_by", "routine",
                "execution", "\"" + EXECUTION + "\"", "response", "\"" + ALIAS + "\"",
                "where", "\"Mutation.writeInField\""));
    }

    @Test
    void theContinuation_toTheFunctionTarget_restatesTheConfiguredBegin() {
        assertThat(written("RoutineFetchers.outboxContinueWriteOwn", Map.of("marker", "m")))
            .containsExactly(Map.of("type", "RoutineContext.cont", "written_by", "routine",
                "execution", "\"" + EXECUTION + "\"", "response", "\"" + ALIAS + "\"",
                "where", "\"Mutation.writeOwn\""));
    }

    @Test
    void anOverridingBegin_toTheFunctionTarget_andItsContinuation_writeItsOwnMapping() {
        var expected = Map.of("written_by", "routine", "execution", "\"" + EXECUTION + "\"",
            "response", "\"" + ALIAS + "\"", "marker", "\"m\"");
        var begin = new LinkedHashMap<String, String>(expected);
        begin.put("type", "AppliedContext");
        var continuation = new LinkedHashMap<String, String>(expected);
        continuation.put("type", "AppliedContext.cont");
        assertThat(written("RoutineFetchers.outboxBeginWriteOwnApplied", Map.of("marker", "m"))).containsExactly(begin);
        assertThat(written("RoutineFetchers.outboxContinueWriteOwnApplied", Map.of("marker", "m"))).containsExactly(continuation);
    }
}

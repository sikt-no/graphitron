package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.OutboxFailureRuntime;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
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
 * {@link OutboxEmitter}'s argument keys over an id of a node a {@code @construct} builds, compiled and
 * run against PostgreSQL. The row is read from {@code scenarios/constructed-node-id-outbox}, whose
 * {@code Mutation.reassign} carries a {@code ConstructedLanguage} id whole in {@code language} and
 * decodes the {@code language_id} slot named past it into {@code languageId}. The node has no table:
 * the slot decodes through the generated encoder's {@code decode<Type>}, which this test generates from
 * the graph's constructed nodes.
 */
@ExecutionTier
class OutboxConstructedNodeIdEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "outboxconstructedrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static Method encode;

    @BeforeAll
    static void emit() throws Exception {
        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's message reads no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's message reads no $error");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's message reads no $error");
                }
            });
        record Read(OutboxQuery.Row row, List<NodeIdEncoderQuery.ConstructedNode> constructed) {}
        var reassign = FACTS.read("scenarios/constructed-node-id-outbox", graph -> new Read(
            OutboxQuery.read(graph.handle()).rowFor("Mutation", "reassign").orElseThrow(),
            NodeIdEncoderQuery.readConstructed(graph.handle())));
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper())
            .addMethod(OutboxEmitter.renderService(reassign.row(), ClassName.OBJECT, PACKAGE, runtime));
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Fetchers", host.build());
        for (var spec : NodeIdEncoderClassGenerator.generate(List.of(), List.of(), List.of(),
                reassign.constructed(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        methods = harness.methods(PACKAGE + ".Fetchers");
        encode = harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME)
            .getMethod("encode", String.class, Object[].class);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** What a transaction that is rolled back hands out. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Map<String, String> payload;

        RolledBack(Map<String, String> payload) {
            super(null, null, false, false);
            this.payload = payload;
        }
    }

    /** The payload {@code Mutation.reassign} writes for {@code language}, read in a rolled-back transaction. */
    private static Map<String, String> reassign(Object language) {
        var arguments = new LinkedHashMap<String, Object>();
        arguments.put("marker", "m");
        arguments.put("language", language);
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext tx = DSL.using(configuration);
                try {
                    methods.get("reassign$Outbox").invoke(null, tx, env, null);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
                }
                var out = new LinkedHashMap<String, String>();
                tx.fetch("select e.key, e.value::text from outbox o, jsonb_each(o.payload::jsonb) e"
                        + " where o.type = ? order by e.key", "Reassigned")
                    .forEach(r -> out.put(r.get(0, String.class), r.get(1, String.class)));
                throw new RolledBack(out);
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.payload;
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    private static String language(int languageId) throws Exception {
        return (String) encode.invoke(null, "ConstructedLanguage", new Object[] {languageId});
    }

    @Test
    void theIdIsCarriedAsSent_andTheSlotNamedPastIt_isDecoded() throws Exception {
        var payload = reassign(language(3));

        assertThat(payload)
            .containsEntry("language", "\"" + language(3) + "\"")
            .as("language_id out of the id, through the node's key slot")
            .containsEntry("languageId", "3");
    }

    @Test
    void anIdThatDoesNotDecode_givesNullForTheSlot() {
        var payload = reassign("not an id");

        assertThat(payload)
            .containsEntry("language", "\"not an id\"")
            .containsEntry("languageId", "null");
    }
}

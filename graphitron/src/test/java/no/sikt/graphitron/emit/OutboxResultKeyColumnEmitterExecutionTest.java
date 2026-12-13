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
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.FilmRecord;
import no.sikt.graphitron.rewrite.test.services.FilmCardData;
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
 * {@link OutboxEmitter}'s {@code $result} key naming a key column past a node id, over a service's
 * returned value, compiled and run against PostgreSQL. The row is read from
 * {@code scenarios/outbox-result-key-column}, whose {@code Mutation.card} carries
 * {@code $result.film.id.film_id}: the companion is called with the {@link FilmCardData} the service
 * would have returned, inside a transaction it rolls back, and the payload it wrote is read back.
 */
@ExecutionTier
class OutboxResultKeyColumnEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "outboxresultkeycolumnrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);

    private static EmittedCodeHarness harness;
    private static Method card;

    @BeforeAll
    static void emit() throws Exception {
        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's messages read no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's messages read no $error");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's messages read no $error");
                }
            });
        record Read(OutboxQuery.Row row, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/outbox-result-key-column", graph -> new Read(
            OutboxQuery.read(graph.handle()).rowFor("Mutation", "card").orElseThrow(),
            NodeIdEncoderQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper())
            .addMethod(OutboxEmitter.renderService(read.row(), ClassName.get(FilmCardData.class), PACKAGE, runtime));
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Fetchers", host.build());
        for (var spec : NodeIdEncoderClassGenerator.generate(read.nodes(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        // The companion is package-private, as the fetchers' package calls it.
        for (var m : harness.load(PACKAGE + ".Fetchers").getDeclaredMethods()) {
            if (m.getParameterCount() == 3 && !m.isSynthetic()) {
                m.setAccessible(true);
                card = m;
            }
        }
        assertThat(card).as("the companion of Mutation.card").isNotNull();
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

    /**
     * The payload the companion writes for {@code result}, as each key's JSON text, read in a
     * transaction that is rolled back so no message outlives the case.
     */
    private static Map<String, String> payload(FilmCardData result) {
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .arguments(Map.of("filmId", 7))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext tx = DSL.using(configuration);
                try {
                    card.invoke(null, tx, env, result);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
                }
                var out = new LinkedHashMap<String, String>();
                tx.fetch("select e.key, e.value::text from outbox o, jsonb_each(o.payload::jsonb) e"
                        + " where o.type = ? order by e.key", "FilmCardMade")
                    .forEach(r -> out.put(r.get(0, String.class), r.get(1, String.class)));
                throw new RolledBack(out);
            });
        } catch (RuntimeException e) {
            // jOOQ may hand the signal back wrapped, as the cause of the rollback it made.
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.payload;
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    @Test
    void theKeyColumn_isReadOffTheRecordTheServiceHandsBack() {
        var film = new FilmRecord();
        film.setFilmId(7);

        assertThat(payload(new FilmCardData(film))).containsEntry("filmId", "7");
    }

    @Test
    void aRecordMissingOnTheWay_isNull() {
        assertThat(payload(new FilmCardData(null))).containsEntry("filmId", "null");
    }
}

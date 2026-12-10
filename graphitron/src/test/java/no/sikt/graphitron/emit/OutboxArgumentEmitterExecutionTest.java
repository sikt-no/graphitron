package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OutboxEmitter}'s argument keys read through lists, compiled and run against PostgreSQL. The
 * rows are read from two fact documents: {@code scenarios/outbox-argument-through-list}, whose
 * {@code Mutation.listed} reads a scalar through one, two and three lists, and
 * {@code scenarios/outbox-node-id}, whose {@code Mutation.recast} reads node ids and key columns named
 * past them through a list of input objects. Each case calls a field's companion with an argument
 * map built for it, inside a transaction it rolls back, and reads the payload the message was
 * written with.
 *
 * <p>The generated runtime the companion names is the stub {@link OutboxFailureRuntime}'s exception;
 * the node id encoder and the column checks it decodes through are generated, from the
 * {@code outbox-node-id} graph's nodes.
 */
@ExecutionTier
class OutboxArgumentEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "outboxargumentrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static Method encode;

    @BeforeAll
    static void emit() throws Exception {
        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the documents' messages read no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the documents' messages read no $error");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the documents' messages read no $error");
                }
            });
        var listed = FACTS.read("scenarios/outbox-argument-through-list",
            graph -> OutboxQuery.read(graph.handle()).rowFor("Mutation", "listed").orElseThrow());
        record NodeRead(OutboxQuery.Row row, List<NodeIdEncoderQuery.Node> nodes) {}
        var recast = FACTS.read("scenarios/outbox-node-id", graph -> new NodeRead(
            OutboxQuery.read(graph.handle()).rowFor("Mutation", "recast").orElseThrow(),
            NodeIdEncoderQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper())
            .addMethod(OutboxEmitter.renderService(listed, ClassName.OBJECT, PACKAGE, runtime))
            .addMethod(OutboxEmitter.renderService(recast.row(), ClassName.OBJECT, PACKAGE, runtime));
        var units = new HashMap<String, TypeSpec>();
        units.put(PACKAGE + ".Fetchers", host.build());
        for (var spec : NodeIdEncoderClassGenerator.generate(recast.nodes(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compile(units);
        methods = new HashMap<>();
        // The companions are package-private, as the fetchers' package calls them.
        for (var m : harness.load(PACKAGE + ".Fetchers").getDeclaredMethods()) {
            m.setAccessible(true);
            methods.put(m.getName(), m);
        }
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

    /**
     * The payload {@code companion} writes for {@code arguments}, as each key's JSON text, read in a
     * transaction that is rolled back so no message outlives the case.
     */
    private static Map<String, String> payload(String companion, String event, Map<String, Object> arguments) {
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext tx = DSL.using(configuration);
                try {
                    methods.get(companion).invoke(null, tx, env, null);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
                }
                var out = new LinkedHashMap<String, String>();
                tx.fetch("select e.key, e.value::text from outbox o, jsonb_each(o.payload::jsonb) e"
                        + " where o.type = ? order by e.key", event)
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

    private static Map<String, String> listed(Map<String, Object> arguments) {
        return payload("outboxListed", "Listed", arguments);
    }

    private static Map<String, String> recast(Map<String, Object> arguments) {
        return payload("outboxRecast", "Recast", arguments);
    }

    /** An argument map that may hold a {@code null}, which {@link Map#of} refuses. */
    private static Map<String, Object> arguments(Object... keysAndValues) {
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) out.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return out;
    }

    private static String filmActor(int actorId, int filmId) throws Exception {
        return (String) encode.invoke(null, "FilmActor", new Object[] {actorId, filmId});
    }

    private static String film(int filmId) throws Exception {
        return (String) encode.invoke(null, "Film", new Object[] {filmId});
    }

    @Test
    void twoElements_giveTwoValues_inTheOrderSent() {
        var payload = listed(arguments("marker", "m", "in", List.of(Map.of("title", "A"), Map.of("title", "B"))));

        assertThat(payload).containsEntry("titles", "[\"A\", \"B\"]");
    }

    @Test
    void anElementWithNoValue_givesNullAtItsPlace() {
        var payload = listed(arguments("marker", "m", "in", Arrays.asList(
            Map.of("title", "A"), Map.of(), null, arguments("title", null), Map.of("title", "E"))));

        assertThat(payload)
            .as("an element leaving the field out, a null element and a field set to null each keep a place")
            .containsEntry("titles", "[\"A\", null, null, null, \"E\"]");
    }

    @Test
    void aListLeftOut_orNull_leavesTheKeyAbsent() {
        assertThat(listed(arguments("marker", "m"))).doesNotContainKeys("titles", "labels", "codes");
        assertThat(listed(arguments("marker", "m", "in", null))).doesNotContainKeys("titles", "labels", "codes");
    }

    @Test
    void anEmptyList_isAnEmptyArray() {
        assertThat(listed(arguments("marker", "m", "in", List.of())))
            .containsEntry("titles", "[]")
            .containsEntry("labels", "[]")
            .containsEntry("codes", "[]");
    }

    @Test
    void twoLists_areArraysTwoDeep_andThreeListsThreeDeep() {
        var payload = listed(arguments("marker", "m", "in", Arrays.asList(
            Map.of("title", "A", "cells", List.of(
                Map.of("label", "a1", "marks", List.of(Map.of("code", "x"), Map.of("code", "y"))),
                Map.of("label", "a2", "marks", List.of()))),
            Map.of("title", "B"),
            Map.of("title", "C", "cells", List.of(Map.of("label", "c1", "marks", List.of(Map.of("code", "z"))))))));

        assertThat(payload)
            .containsEntry("titles", "[\"A\", \"B\", \"C\"]")
            .as("an element leaving its list out is null at its place, the arrays still line up")
            .containsEntry("labels", "[[\"a1\", \"a2\"], null, [\"c1\"]]")
            .containsEntry("codes", "[[[\"x\", \"y\"], []], null, [[\"z\"]]]");
    }

    @Test
    void nodeIds_throughAList_areCarriedAsSent() throws Exception {
        var payload = recast(arguments("marker", "m", "refs", List.of(
            Map.of("film", film(7), "filmActor", filmActor(2, 7), "filmActors", List.of(filmActor(2, 7), filmActor(3, 8))),
            Map.of("film", film(9), "filmActor", filmActor(4, 9), "filmActors", List.of()))));

        assertThat(payload)
            .containsEntry("eachFilm", "[\"" + film(7) + "\", \"" + film(9) + "\"]")
            .as("a list of ids inside each element is read whole, a list inside the array")
            .containsEntry("eachActors", "[[\"" + filmActor(2, 7) + "\", \"" + filmActor(3, 8) + "\"], []]")
            .as("ref was left out, so the keys read through it are absent")
            .doesNotContainKeys("film", "actor", "actors", "actorId", "filmIds");
    }

    @Test
    void aKeyColumn_isDecodedPerElement_andPerElementOfAnIdListReadThroughAList() throws Exception {
        var payload = recast(arguments("marker", "m", "refs", Arrays.asList(
            Map.of("filmActor", filmActor(2, 7), "filmActors", List.of(filmActor(2, 7), filmActor(3, 8))),
            null,
            Map.of("filmActor", "not an id", "filmActors", List.of(filmActor(5, 1))))));

        assertThat(payload)
            .as("film_id out of each element's id; an id that does not decode, and a null element, null")
            .containsEntry("eachFilmId", "[7, null, null]")
            .as("actor_id out of each id of each element's list")
            .containsEntry("eachActorIds", "[[2, 3], null, [5]]");
    }

    @Test
    void aKeyColumn_withNoListAbove_decodesTheIdOrEachIdOfAList() throws Exception {
        var payload = recast(arguments("marker", "m", "ref",
            Map.of("film", film(7), "filmActor", filmActor(2, 7), "filmActors", List.of(filmActor(2, 7), filmActor(3, 8)))));

        assertThat(payload)
            .containsEntry("actorId", "2")
            .containsEntry("filmIds", "[7, 8]")
            .doesNotContainKeys("eachFilm", "eachFilmId", "eachActors", "eachActorIds");
    }
}

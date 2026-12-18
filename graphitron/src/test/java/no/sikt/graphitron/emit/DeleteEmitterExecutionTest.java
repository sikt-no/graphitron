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
import no.sikt.graphitron.rewrite.generators.schema.ZeroRowsMatchedExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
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
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DeleteEmitter} over every delete of the {@code scenarios/delete-write} fact document, compiled
 * beside the generated node id encoder, transaction provider and miss exception, and run against
 * PostgreSQL. A delete builds each input into the written table's record and deletes the rows they name
 * in one statement; the rows deleted come back in the input's order, a key named twice answered in each
 * place; a key that matches no row is answered with the input that named it, or, with failOnMissing,
 * fails the call and rolls back every row the statement deleted; a delete whose input covers no key
 * answers every row its filter matched, from a list of filters or one; a key is read from inside a
 * grouping input field, from an id the written table's node decodes, or from ids of the tables its
 * foreign keys reference; a node keyed on more than the primary key carries the column the row held,
 * or the one the input sent where the key matched nothing; a column two input fields bind is checked
 * to agree before anything is deleted, a disagreement failing the call. Each case runs in a
 * transaction it rolls back, setting up the rows it deletes there.
 */
@ExecutionTier
class DeleteEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "deleterun";
    private static final ClassName HOST = ClassName.get(PACKAGE, "Deletes");
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static Method encode;
    private static Class<?> zeroRowsMatched;
    /** Each delete's payload field methods, by the delete's field name, then the payload field's. */
    private static Map<String, Map<String, String>> payloadFields;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<DeleteQuery.Row> deletes, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/delete-write",
            graph -> new Read(DeleteQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        assertThat(read.deletes()).extracting(DeleteQuery.Row::fieldName).containsExactlyInAnyOrder(
            "dropFilm", "dropFilms", "dropFilmsStrict", "dropBinByCode", "dropFilmPayload", "dropFilmsPayload",
            "dropFilmsWithErrors", "dropFilmsOfTitle", "dropFilmsTitled", "dropFilmsTitledPayload",
            "dropFilmGrouped", "dropFilmActors", "dropFilmActorsByBareId", "dropFilmActorsByRefs",
            "dropInventoryUnits", "dropFilmActorTwice", "dropInventoryUnitOfStore", "dropInventoryUnitInStore");
        var outbox = new OutboxEmitter.Runtime(ClassName.get(OutboxFailureRuntime.class).nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's deletes carry no @outbox");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's deletes carry no @outbox");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's deletes carry no @outbox");
                }
            });
        var runtime = new DeleteEmitter.Runtime(PACKAGE, new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE), outbox);
        var host = TypeSpec.classBuilder(HOST).addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        payloadFields = new HashMap<>();
        for (var row : read.deletes()) {
            var rendered = DeleteEmitter.render(row, OutboxQuery.FieldOutbox.none(), runtime);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            var fields = new LinkedHashMap<String, String>();
            rendered.payloadFields().forEach((field, method) -> {
                host.addMethod(method);
                fields.put(field, method.name());
            });
            payloadFields.put(row.fieldName(), fields);
        }
        units.put(HOST.canonicalName(), host.build());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.nodes(), PACKAGE, List.of())) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            units.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : ZeroRowsMatchedExceptionClassGenerator.generate()) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            units.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        units.put(PACKAGE + ".schema.OwnedConnections", LiftEmitterPipelineTest.ownedConnectionsStub());
        harness = EmittedCodeHarness.compileStrictly(units);
        methods = new HashMap<>();
        for (var m : harness.load(HOST.canonicalName()).getDeclaredMethods()) {
            m.setAccessible(true);
            methods.put(m.getName(), m);
        }
        encode = harness.load(ENCODER.reflectionName()).getMethod("encode", String.class, Object[].class);
        zeroRowsMatched = harness.load(PACKAGE + ".schema." + ZeroRowsMatchedExceptionClassGenerator.CLASS_NAME);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** What a delete answered, what its payload's fields read, what was left afterwards, and how many deletes ran. */
    private record Ran<T>(Object answered, Map<String, Object> fields, T after, int deletes) {}

    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object ran;

        RolledBack(Object ran) {
            super(null, null, false, false);
            this.ran = ran;
        }
    }

    /** The rows a case sets up, and the arguments it calls the delete with. */
    private interface Setup {
        Map<String, Object> arguments(DSLContext tx) throws Exception;
    }

    /**
     * Calls the delete {@code field} in a transaction that is rolled back, with the arguments
     * {@code setup} hands after writing the rows it needs there, then each of its payload's fields on
     * what it answered, and reads what {@code after} selects. A throw from the delete is rethrown once
     * {@code after} has read what the failed call left.
     */
    @SuppressWarnings("unchecked")
    private static <T> Ran<T> run(String field, Setup setup, Function<DSLContext, T> after) {
        var thrown = new RuntimeException[1];
        Object[] left = new Object[1];
        try {
            TestDatabase.dsl().transaction(configuration -> {
                var deletes = new java.util.concurrent.atomic.AtomicInteger();
                org.jooq.ExecuteListener counting = new org.jooq.ExecuteListener() {
                    @Override
                    public void executeStart(org.jooq.ExecuteContext ctx) {
                        if (ctx.sql() != null && ctx.sql().stripLeading().toLowerCase(java.util.Locale.ROOT).startsWith("delete")) {
                            deletes.incrementAndGet();
                        }
                    }
                };
                DSLContext tx = DSL.using(configuration.derive(new org.jooq.impl.DefaultExecuteListenerProvider(counting)));
                var arguments = setup.arguments(tx);
                DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                    .graphQLContext(GraphQLContext.newContext().build())
                    .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
                    .build();
                Object answered;
                try {
                    answered = invoke(field + "Call", env, tx);
                } catch (RuntimeException e) {
                    thrown[0] = e;
                    left[0] = after.apply(tx);
                    throw new RolledBack(null);
                }
                int ran = deletes.get();
                var fields = new LinkedHashMap<String, Object>();
                for (var entry : payloadFields.get(field).entrySet()) {
                    fields.put(entry.getKey(), invoke(entry.getValue(), env, tx, answered));
                }
                throw new RolledBack(new Ran<>(answered, fields, after.apply(tx), ran));
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) {
                    if (thrown[0] != null) {
                        throw new Failed(thrown[0], left[0]);
                    }
                    return (Ran<T>) rolledBack.ran;
                }
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    /** A delete that threw, with what was left after it. */
    private static final class Failed extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object left;

        Failed(RuntimeException cause, Object left) {
            super(cause);
            this.left = left;
        }
    }

    private static Object invoke(String method, Object... args) {
        try {
            return methods.get(method).invoke(null, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static String id(String type, Object... key) {
        try {
            return (String) encode.invoke(null, type, key);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** A new film titled {@code title}, its key. */
    private static int film(DSLContext tx, String title) {
        return tx.insertInto(Tables.FILM, Tables.FILM.TITLE, Tables.FILM.LANGUAGE_ID).values(title, 1)
            .returning(Tables.FILM.FILM_ID).fetchOne(Tables.FILM.FILM_ID);
    }

    /** The keys of {@code ids} still in the film table. */
    private static Function<DSLContext, List<Integer>> filmsLeft(int[] ids) {
        return tx -> tx.select(Tables.FILM.FILM_ID).from(Tables.FILM)
            .where(Tables.FILM.FILM_ID.in(java.util.Arrays.stream(ids).boxed().toList()))
            .orderBy(Tables.FILM.FILM_ID).fetch(Tables.FILM.FILM_ID);
    }

    private static String title() {
        return "delete-" + java.util.UUID.randomUUID();
    }

    /** A film key no row holds. */
    private static final int MISSING = 2_000_000_000;

    private static Map<String, Object> filmKey(int id) {
        return Map.of("filmId", id);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theRowsDeletedComeBackInTheInputsOrderInOneStatement() {
        int[] ids = new int[2];
        var ran = run("dropFilms", tx -> {
            ids[0] = film(tx, title());
            ids[1] = film(tx, title());
            return Map.of("in", List.of(filmKey(ids[1]), filmKey(ids[0])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactly(id("Film", ids[1]), id("Film", ids[0]));
        assertThat(ran.after()).isEmpty();
        assertThat(ran.deletes()).as("one statement for the list").isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aKeyMatchingNoRowIsAnsweredWithTheInputKey() {
        int[] ids = new int[1];
        var ran = run("dropFilms", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", List.of(filmKey(MISSING), filmKey(ids[0])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactly(id("Film", MISSING), id("Film", ids[0]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void aSingleKeyMatchingNoRowIsAnsweredWithTheInputKey() {
        var ran = run("dropFilm", tx -> Map.of("in", filmKey(MISSING)), tx -> null);
        assertThat(ran.answered()).isEqualTo(id("Film", MISSING));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aKeyNamedTwiceIsAnsweredInEachPlace() {
        int[] ids = new int[1];
        var ran = run("dropFilms", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", List.of(filmKey(ids[0]), filmKey(ids[0])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactly(id("Film", ids[0]), id("Film", ids[0]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void anEmptyListDeletesNothingAndRunsNoStatement() {
        var ran = run("dropFilms", tx -> Map.of("in", List.of()), tx -> null);
        assertThat((List<?>) ran.answered()).isEmpty();
        assertThat(ran.deletes()).isZero();
    }

    @Test
    void aFailingMissThrowsAndRollsBackTheRowsTheStatementDeleted() {
        int[] ids = new int[1];
        assertThatThrownBy(() -> run("dropFilmsStrict", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", List.of(filmKey(ids[0]), filmKey(MISSING)));
        }, tx -> filmsLeft(ids).apply(tx)))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(zeroRowsMatched).hasMessageContaining("matched zero rows");
                assertThat(failed.left).as("the matched film is still there").isEqualTo(List.of(ids[0]));
            });
    }

    @Test
    @SuppressWarnings("unchecked")
    void aStrictDeleteMatchingEveryKeyDeletesThemAll() {
        int[] ids = new int[2];
        var ran = run("dropFilmsStrict", tx -> {
            ids[0] = film(tx, title());
            ids[1] = film(tx, title());
            return Map.of("in", List.of(filmKey(ids[0]), filmKey(ids[1])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactly(id("Film", ids[0]), id("Film", ids[1]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void aUniqueKeyDeleteAnswersTheRowsPrimaryKeyAndFailsOnAMiss() {
        int[] bin = new int[1];
        String code = "bin-" + java.util.UUID.randomUUID();
        var ran = run("dropBinByCode", tx -> {
            bin[0] = tx.insertInto(Tables.STORAGE_BIN, Tables.STORAGE_BIN.CODE, Tables.STORAGE_BIN.LABEL)
                .values(code, "label").returning(Tables.STORAGE_BIN.BIN_ID).fetchOne(Tables.STORAGE_BIN.BIN_ID);
            return Map.of("in", Map.of("code", code));
        }, tx -> tx.fetchCount(Tables.STORAGE_BIN, Tables.STORAGE_BIN.CODE.eq(code)));
        assertThat(ran.answered()).isEqualTo(id("StorageBin", bin[0]));
        assertThat(ran.after()).isZero();
        assertThatThrownBy(() -> run("dropBinByCode", tx -> Map.of("in", Map.of("code", code)), tx -> null))
            .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.getCause()).isInstanceOf(zeroRowsMatched));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aDeleteCoveringNoKeyAnswersEveryRowItsFilterMatched() {
        int[] ids = new int[2];
        String title = title();
        var ran = run("dropFilmsOfTitle", tx -> {
            ids[0] = film(tx, title);
            ids[1] = film(tx, title);
            return Map.of("in", List.of(Map.of("title", title)));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactlyInAnyOrder(id("Film", ids[0]), id("Film", ids[1]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void aPayloadsIdFieldEncodesTheRowDeleted() {
        int[] ids = new int[1];
        var ran = run("dropFilmPayload", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", filmKey(ids[0]));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat(ran.fields().get("id")).isEqualTo(id("Film", ids[0]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void aPayloadOfAListHoldsEveryInputInOrderBesideItsErrorsField() {
        int[] ids = new int[1];
        var ran = run("dropFilmsWithErrors", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", List.of(filmKey(MISSING), filmKey(ids[0])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat(ran.fields()).containsOnlyKeys("ids");
        assertThat(ran.fields().get("ids")).isEqualTo(List.of(id("Film", MISSING), id("Film", ids[0])));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCompositeKeyCarriedByANodeIdDeletesItsRow() {
        int[] film = new int[1];
        var ran = run("dropFilmActors", tx -> {
            film[0] = film(tx, title());
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[0]).execute();
            return Map.of("in", List.of(Map.of("id", id("FilmActor", 1, film[0]))));
        }, tx -> tx.fetchCount(Tables.FILM_ACTOR, Tables.FILM_ACTOR.FILM_ID.eq(film[0])));
        assertThat((List<String>) ran.answered()).containsExactly(id("FilmActor", 1, film[0]));
        assertThat(ran.after()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aNodeKeysTailIsMatchedOnAndAMissIsAnsweredWithTheInputsId() {
        int[] inventory = new int[2];
        int missing = MISSING;
        var ran = run("dropInventoryUnits", tx -> {
            int film = film(tx, title());
            for (int i = 0; i < 2; i++) {
                inventory[i] = tx.insertInto(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID, Tables.INVENTORY.FILM_ID,
                        Tables.INVENTORY.STORE_ID)
                    .values(1_000_000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000), film, 2)
                    .returning(Tables.INVENTORY.INVENTORY_ID).fetchOne(Tables.INVENTORY.INVENTORY_ID);
            }
            // The first id names the row's store; the second names store 1, the row being in store 2,
            // and the id's store_id is matched on, so it names no row.
            return Map.of("in", List.of(Map.of("id", id("InventoryUnit", inventory[0], 2)),
                Map.of("id", id("InventoryUnit", inventory[1], 1)),
                Map.of("id", id("InventoryUnit", missing, 7))));
        }, tx -> tx.fetchCount(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID.in(inventory[0], inventory[1])));
        assertThat((List<String>) ran.answered()).containsExactly(id("InventoryUnit", inventory[0], 2),
            id("InventoryUnit", inventory[1], 1), id("InventoryUnit", missing, 7));
        assertThat(ran.after()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void oneFilterCoveringNoKeyAnswersEveryRowItMatchedInOneStatement() {
        int[] ids = new int[2];
        String title = title();
        var ran = run("dropFilmsTitled", tx -> {
            ids[0] = film(tx, title);
            ids[1] = film(tx, title);
            return Map.of("in", Map.of("title", title));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.answered()).containsExactlyInAnyOrder(id("Film", ids[0]), id("Film", ids[1]));
        assertThat(ran.after()).isEmpty();
        assertThat(ran.deletes()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListDataFieldUnderOneFilterHoldsEveryRowItDeleted() {
        int[] ids = new int[2];
        String title = title();
        var ran = run("dropFilmsTitledPayload", tx -> {
            ids[0] = film(tx, title);
            ids[1] = film(tx, title);
            return Map.of("in", Map.of("title", title));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat((List<String>) ran.fields().get("ids"))
            .containsExactlyInAnyOrder(id("Film", ids[0]), id("Film", ids[1]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    void aKeyInsideAGroupingFieldDeletesItsRow() {
        int[] ids = new int[1];
        var ran = run("dropFilmGrouped", tx -> {
            ids[0] = film(tx, title());
            return Map.of("in", Map.of("keys", filmKey(ids[0])));
        }, tx -> filmsLeft(ids).apply(tx));
        assertThat(ran.answered()).isEqualTo(id("Film", ids[0]));
        assertThat(ran.after()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void anIdWithNoNodeIdIsDecodedAsTheWrittenTablesNode() {
        int[] film = new int[1];
        var ran = run("dropFilmActorsByBareId", tx -> {
            film[0] = film(tx, title());
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[0]).execute();
            return Map.of("in", List.of(Map.of("id", id("FilmActor", 1, film[0]))));
        }, tx -> tx.fetchCount(Tables.FILM_ACTOR, Tables.FILM_ACTOR.FILM_ID.eq(film[0])));
        assertThat((List<String>) ran.answered()).containsExactly(id("FilmActor", 1, film[0]));
        assertThat(ran.after()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void idsOfTheReferencedTablesNameTheKeyAndAMissFails() {
        int[] film = new int[1];
        var ran = run("dropFilmActorsByRefs", tx -> {
            film[0] = film(tx, title());
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[0]).execute();
            return Map.of("in", List.of(Map.of("actor", id("Actor", 1), "film", id("Film", film[0]))));
        }, tx -> tx.fetchCount(Tables.FILM_ACTOR, Tables.FILM_ACTOR.FILM_ID.eq(film[0])));
        assertThat((List<String>) ran.answered()).containsExactly(id("FilmActor", 1, film[0]));
        assertThat(ran.after()).isZero();
        assertThatThrownBy(() -> run("dropFilmActorsByRefs",
                tx -> Map.of("in", List.of(Map.of("actor", id("Actor", 1), "film", id("Film", MISSING)))), tx -> null))
            .isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.getCause()).isInstanceOf(zeroRowsMatched));
    }

    /** The film_actor rows of {@code film}. */
    private static Function<DSLContext, Integer> castOf(int[] film) {
        return tx -> tx.fetchCount(Tables.FILM_ACTOR, Tables.FILM_ACTOR.FILM_ID.eq(film[0]));
    }

    @Test
    void aColumnTwoFieldsBindIsMatchedOnceWhereTheyAgree() {
        int[] film = new int[1];
        var ran = run("dropFilmActorTwice", tx -> {
            film[0] = film(tx, title());
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[0]).execute();
            return Map.of("in", Map.of("id", id("FilmActor", 1, film[0]), "filmId", film[0]));
        }, castOf(film));
        assertThat(ran.answered()).isEqualTo(id("FilmActor", 1, film[0]));
        assertThat(ran.after()).isZero();
        assertThat(ran.deletes()).isEqualTo(1);
    }

    @Test
    void aColumnTwoFieldsBindFailsTheCallBeforeAnythingIsDeletedWhereTheyDisagree() {
        int[] film = new int[2];
        assertThatThrownBy(() -> run("dropFilmActorTwice", tx -> {
            film[0] = film(tx, title());
            film[1] = film(tx, title());
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[0]).execute();
            tx.insertInto(Tables.FILM_ACTOR, Tables.FILM_ACTOR.ACTOR_ID, Tables.FILM_ACTOR.FILM_ID).values(1, film[1]).execute();
            return Map.of("in", Map.of("id", id("FilmActor", 1, film[0]), "filmId", film[1]));
        }, tx -> List.of(castOf(new int[] {film[0]}).apply(tx), castOf(new int[] {film[1]}).apply(tx))))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(graphql.GraphqlErrorException.class)
                    .hasMessageContaining("Conflicting values supplied for");
                assertThat(failed.left).as("neither row is deleted").isEqualTo(List.of(1, 1));
            });
    }

    @Test
    void aNodeKeysTailAFieldFiltersOnMustAgreeWithTheId() {
        int[] inventory = new int[1];
        Setup setup = tx -> {
            int film = film(tx, title());
            inventory[0] = tx.insertInto(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID, Tables.INVENTORY.FILM_ID,
                    Tables.INVENTORY.STORE_ID)
                .values(1_000_000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000), film, 2)
                .returning(Tables.INVENTORY.INVENTORY_ID).fetchOne(Tables.INVENTORY.INVENTORY_ID);
            return Map.of();
        };
        Function<DSLContext, Integer> left = tx -> tx.fetchCount(Tables.INVENTORY,
            Tables.INVENTORY.INVENTORY_ID.eq(inventory[0]));
        assertThatThrownBy(() -> run("dropInventoryUnitOfStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 1), "storeId", 2));
        }, left))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(graphql.GraphqlErrorException.class);
                assertThat(failed.left).isEqualTo(1);
            });
        var ran = run("dropInventoryUnitOfStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 2), "storeId", 2));
        }, left);
        assertThat(ran.answered()).isEqualTo(id("InventoryUnit", inventory[0], 2));
        assertThat(ran.after()).isZero();
    }

    @Test
    void aFieldAgreeingWithTheIdNarrowsNothingSoAMissIsAnsweredWithTheIdSent() {
        int[] inventory = new int[1];
        Setup setup = tx -> {
            int film = film(tx, title());
            inventory[0] = tx.insertInto(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID, Tables.INVENTORY.FILM_ID,
                    Tables.INVENTORY.STORE_ID)
                .values(1_000_000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000), film, 2)
                .returning(Tables.INVENTORY.INVENTORY_ID).fetchOne(Tables.INVENTORY.INVENTORY_ID);
            return Map.of();
        };
        Function<DSLContext, Integer> left = tx -> tx.fetchCount(Tables.INVENTORY,
            Tables.INVENTORY.INVENTORY_ID.eq(inventory[0]));

        // The current id with a storeId agreeing with it deletes the row and answers the id.
        var deleted = run("dropInventoryUnitInStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 2), "storeId", 2));
        }, left);
        assertThat(deleted.answered()).isEqualTo(id("InventoryUnit", inventory[0], 2));
        assertThat(deleted.after()).isZero();

        // A stale id, naming store 1 with the row in store 2, and a storeId agreeing with it match no
        // row: nothing is deleted, and the miss is answered with the id sent.
        var stale = run("dropInventoryUnitInStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 1), "storeId", 1));
        }, left);
        assertThat(stale.answered()).isEqualTo(id("InventoryUnit", inventory[0], 1));
        assertThat(stale.after()).isEqualTo(1);

        // An id naming no row at all is answered with the id sent too.
        var missing = run("dropInventoryUnitInStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", MISSING, 2), "storeId", 2));
        }, left);
        assertThat(missing.answered()).isEqualTo(id("InventoryUnit", MISSING, 2));
        assertThat(missing.after()).isEqualTo(1);

        // A storeId disagreeing with the id fails the call before anything is deleted.
        assertThatThrownBy(() -> run("dropInventoryUnitInStore", tx -> {
            setup.arguments(tx);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 2), "storeId", 1));
        }, left))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(graphql.GraphqlErrorException.class);
                assertThat(failed.left).isEqualTo(1);
            });
    }
}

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
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link UpdateEmitter} over every update of the {@code scenarios/update-run} fact document, compiled
 * beside the generated node id encoder, transaction provider and exceptions, and run against PostgreSQL.
 * An update builds each input into the written table's record and writes the columns the input sent
 * among those its statement may set: a list whose inputs all send the same columns in one statement,
 * one whose inputs differ a statement per input; an input sending no column to set writes nothing and
 * reads its row back. A key matching no row answers null for a single input and null in its place in a
 * list of the table's type or of ids, and fails a list into a payload, rolling back what was written. A list
 * naming one key twice, and two inputs binding one column to different values, fail the call before
 * anything is written. An explicit null for a reference clears what nothing else holds. Each case runs
 * in a transaction it rolls back, setting up the rows it updates there.
 */
@ExecutionTier
class UpdateEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "updaterun";
    private static final ClassName HOST = ClassName.get(PACKAGE, "Updates");
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static Method encode;
    private static Class<?> zeroRowsMatched;
    private static Class<?> clientError;
    /** Each update's payload field methods, by the update's field name, then the payload field's. */
    private static Map<String, Map<String, String>> payloadFields;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<UpdateQuery.Row> updates, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/update-run",
            graph -> new Read(UpdateQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        assertThat(read.updates()).extracting(UpdateQuery.Row::fieldName).containsExactlyInAnyOrder(
            "patchFilm", "patchFilmPayload", "patchFilms", "patchFilmIds", "patchFilmsPayload", "reparentScene",
            "refileInventoryUnit");
        var outbox = new OutboxEmitter.Runtime(ClassName.get(OutboxFailureRuntime.class).nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's updates carry no @outbox");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's updates carry no @outbox");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's updates carry no @outbox");
                }
            });
        Function<String, ClassName> projection = type -> ClassName.get(PACKAGE, type);
        var runtime = new UpdateEmitter.Runtime(PACKAGE, ClassName.get(PACKAGE, "SelectionOccurrences"), projection,
            new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE), outbox, type -> false);
        var host = TypeSpec.classBuilder(HOST).addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        payloadFields = new HashMap<>();
        for (var row : read.updates()) {
            var rendered = UpdateEmitter.render(row, OutboxQuery.FieldOutbox.none(), runtime);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            var fields = new LinkedHashMap<String, String>();
            rendered.payloadFields().forEach((field, method) -> {
                host.addMethod(method);
                fields.put(field, method.name());
            });
            payloadFields.put(row.fieldName(), fields);
            if (row.answer() instanceof InsertQuery.Answer.Records records) {
                units.putIfAbsent(PACKAGE + "." + records.lift().targetType(),
                    LiftEmitterPipelineTest.projectionStub(records.lift().targetType()));
            }
            if (row.answer() instanceof InsertQuery.Answer.Payload payload) {
                payload.data().forEach(d -> units.putIfAbsent(PACKAGE + "." + d.lift().targetType(),
                    LiftEmitterPipelineTest.projectionStub(d.lift().targetType())));
            }
        }
        units.put(HOST.canonicalName(), host.build());
        units.put(PACKAGE + ".SelectionOccurrences", LiftEmitterPipelineTest.selectionStub());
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
        clientError = harness.load(PACKAGE + ".schema." + GraphitronClientExceptionClassGenerator.CLASS_NAME);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /**
     * What an update answered, what its payload's fields read, what was there afterwards, and the
     * UPDATE statements it ran, in order.
     */
    private record Ran<T>(Object answered, Map<String, Object> fields, T after, List<String> updates) {}

    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object ran;

        RolledBack(Object ran) {
            super(null, null, false, false);
            this.ran = ran;
        }
    }

    /** The rows a case sets up, and the arguments it calls the update with. */
    private interface Setup {
        Map<String, Object> arguments(DSLContext tx) throws Exception;
    }

    /** An update that threw, with what was there after it and the UPDATE statements it ran. */
    private static final class Failed extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object left;
        final transient List<String> updates;

        Failed(RuntimeException cause, Object left, List<String> updates) {
            super(cause);
            this.left = left;
            this.updates = updates;
        }
    }

    /**
     * Calls the update {@code field} in a transaction that is rolled back, with the arguments
     * {@code setup} hands after writing the rows it needs there, then each of its payload's fields on
     * what it answered where that is not null, and reads what {@code after} selects. A throw from the update is rethrown, as
     * {@link Failed}, once {@code after} has read what the failed call left.
     */
    private static <T> Ran<T> run(String field, Setup setup, Function<DSLContext, T> after) {
        return run(field, setup, after, null);
    }

    /**
     * As {@link #run(String, Setup, Function)}, {@code afterWrite} running on the case's connection as soon
     * as an UPDATE statement is done, before anything reads the rows written, as another session's change
     * committing between the write's commit and the read after it would land.
     */
    @SuppressWarnings("unchecked")
    private static <T> Ran<T> run(String field, Setup setup, Function<DSLContext, T> after,
                                  java.util.function.Consumer<DSLContext> afterWrite) {
        var thrown = new RuntimeException[1];
        Object[] left = new Object[1];
        var updates = new ArrayList<String>();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                var counting = new org.jooq.ExecuteListener() {
                    @Override
                    public void executeStart(org.jooq.ExecuteContext ctx) {
                        if (ctx.sql() != null && ctx.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("update")) {
                            updates.add(ctx.sql().toLowerCase(Locale.ROOT));
                        }
                    }

                    @Override
                    public void end(org.jooq.ExecuteContext ctx) {
                        if (afterWrite != null && ctx.sql() != null
                                && ctx.sql().stripLeading().toLowerCase(Locale.ROOT).startsWith("update")) {
                            // On the case's own configuration, which this listener does not watch.
                            afterWrite.accept(DSL.using(configuration));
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
                var ran = List.copyOf(updates);
                var fields = new LinkedHashMap<String, Object>();
                // A null payload has no fields to read: GraphQL stops at the null.
                for (var entry : answered == null ? Map.<String, String>of().entrySet()
                        : payloadFields.get(field).entrySet()) {
                    fields.put(entry.getKey(), invoke(entry.getValue(), env, tx, answered));
                }
                throw new RolledBack(new Ran<>(answered, fields, after.apply(tx), ran));
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) {
                    if (thrown[0] != null) {
                        throw new Failed(thrown[0], left[0], List.copyOf(updates));
                    }
                    return (Ran<T>) rolledBack.ran;
                }
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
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

    private static String marker() {
        return "update-" + java.util.UUID.randomUUID();
    }

    /** A film key no row holds. */
    private static final int MISSING = 2_000_000_000;

    /** A new film titled {@code title} and described {@code description}, its key. */
    private static int film(DSLContext tx, String title, String description) {
        return tx.insertInto(Tables.FILM, Tables.FILM.TITLE, Tables.FILM.DESCRIPTION, Tables.FILM.LANGUAGE_ID)
            .values(title, description, 1)
            .returning(Tables.FILM.FILM_ID).fetchOne(Tables.FILM.FILM_ID);
    }

    /** The (title, description) of each of {@code ids}, in their order. */
    private static Function<DSLContext, List<List<String>>> films(int[] ids) {
        return tx -> java.util.Arrays.stream(ids).mapToObj(id -> {
            var r = tx.select(Tables.FILM.TITLE, Tables.FILM.DESCRIPTION).from(Tables.FILM)
                .where(Tables.FILM.FILM_ID.eq(id)).fetchOne();
            return java.util.Arrays.asList(r.value1(), r.value2());
        }).toList();
    }

    private static Map<String, Object> patch(int filmId, String column, String value) {
        var m = new HashMap<String, Object>();
        m.put("filmId", filmId);
        if (column != null) m.put(column, value);
        return m;
    }

    /** The SET list of an UPDATE statement, as the statement names it. */
    private static String setClause(String update) {
        int set = update.indexOf(" set ");
        int end = update.indexOf(" from ", set);
        if (end < 0) end = update.indexOf(" where ", set);
        return update.substring(set, end);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inputsSendingTheSameColumnsAreWrittenInOneStatementAndAnsweredInTheInputsOrder() {
        int[] ids = new int[2];
        String a = marker();
        String b = marker();
        var ran = run("patchFilms", tx -> {
            ids[0] = film(tx, "old", "kept");
            ids[1] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(ids[1], "title", b), patch(ids[0], "title", a)));
        }, films(ids));
        assertThat(ran.after()).containsExactly(List.of(a, "kept"), List.of(b, "kept"));
        assertThat((List<Record>) ran.answered()).extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(ids[1], ids[0]);
        assertThat(ran.updates()).as("one statement for the list").hasSize(1);
    }

    @Test
    void inputsSendingDifferentColumnsAreWrittenAStatementEachEachWritingOnlyWhatItSent() {
        int[] ids = new int[2];
        String title = marker();
        String description = marker();
        var ran = run("patchFilms", tx -> {
            ids[0] = film(tx, "old", "kept");
            ids[1] = film(tx, "kept", "old");
            return Map.of("in", List.of(patch(ids[0], "title", title), patch(ids[1], "description", description)));
        }, films(ids));
        assertThat(ran.after()).containsExactly(List.of(title, "kept"), List.of("kept", description));
        assertThat(ran.updates()).as("a statement per input").hasSize(2);
    }

    @Test
    void anExplicitNullForAPlainColumnWritesNull() {
        int[] ids = new int[1];
        var ran = run("patchFilm", tx -> {
            ids[0] = film(tx, "kept", "old");
            return Map.of("in", patch(ids[0], "description", null));
        }, films(ids));
        assertThat(ran.after()).containsExactly(java.util.Arrays.asList("kept", null));
    }

    @Test
    void theKeyIsMatchedOnAndNeverSet() {
        int[] ids = new int[1];
        var ran = run("patchFilm", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", patch(ids[0], "title", "new"));
        }, films(ids));
        assertThat(ran.after()).containsExactly(List.of("new", "kept"));
        assertThat(ran.updates()).singleElement().satisfies(u -> assertThat(setClause(u)).doesNotContain("film_id"));
    }

    @Test
    void everyColumnTheIdCarriesIsMatchedOnAndNeverSet() {
        int[] inventory = new int[1];
        int[] films = new int[2];
        var ran = run("refileInventoryUnit", tx -> {
            films[0] = film(tx, marker(), null);
            films[1] = film(tx, marker(), null);
            inventory[0] = insertInventory(tx, films[0], 2);
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 2), "filmId", films[1]));
        }, tx -> filmAndStore(tx, inventory[0]));
        assertThat(ran.after()).containsExactly(films[1], 2);
        assertThat(ran.updates()).singleElement().satisfies(u -> assertThat(setClause(u)).doesNotContain("store_id"));
    }

    @Test
    void anIdWhoseTailNoLongerAgreesWithItsRowMatchesNoRow() {
        int[] inventory = new int[1];
        int[] films = new int[2];
        var ran = run("refileInventoryUnit", tx -> {
            films[0] = film(tx, marker(), null);
            films[1] = film(tx, marker(), null);
            inventory[0] = insertInventory(tx, films[0], 2);
            // The id names store 1; the row is in store 2, so the id names no row and nothing is written.
            return Map.of("in", Map.of("id", id("InventoryUnit", inventory[0], 1), "filmId", films[1]));
        }, tx -> filmAndStore(tx, inventory[0]));
        assertThat(ran.answered()).isNull();
        assertThat(ran.after()).containsExactly(films[0], 2);
    }

    private static int insertInventory(DSLContext tx, int film, int store) {
        return tx.insertInto(Tables.INVENTORY, Tables.INVENTORY.INVENTORY_ID, Tables.INVENTORY.FILM_ID,
                Tables.INVENTORY.STORE_ID)
            .values(1_000_000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000), film, store)
            .returning(Tables.INVENTORY.INVENTORY_ID).fetchOne(Tables.INVENTORY.INVENTORY_ID);
    }

    private static List<Object> filmAndStore(DSLContext tx, int inventory) {
        return tx.select(Tables.INVENTORY.FILM_ID, Tables.INVENTORY.STORE_ID).from(Tables.INVENTORY)
            .where(Tables.INVENTORY.INVENTORY_ID.eq(inventory)).fetchOne().intoList();
    }

    @Test
    void anInputSendingNoColumnToSetWritesNothingAndAnswersItsRow() {
        int[] ids = new int[1];
        var ran = run("patchFilms", tx -> {
            ids[0] = film(tx, "kept", "kept");
            return Map.of("in", List.of(patch(ids[0], null, null)));
        }, films(ids));
        assertThat((List<?>) ran.answered()).hasSize(1);
        assertThat(ran.after()).containsExactly(List.of("kept", "kept"));
        assertThat(ran.updates()).isEmpty();
    }

    @Test
    void aSingleInputWhoseKeyMatchesNoRowAnswersNull() {
        var ran = run("patchFilm", tx -> Map.of("in", patch(MISSING, "title", "x")), tx -> null);
        assertThat(ran.answered()).isNull();
        var payload = run("patchFilmPayload", tx -> Map.of("in", patch(MISSING, "title", "x")), tx -> null);
        assertThat(payload.answered()).as("the whole payload").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListOfTheTablesTypeOrOfIdsAnswersAnInputThatMissedWithNullInItsPlace() {
        int[] ids = new int[1];
        var rows = run("patchFilms", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(MISSING, "title", "x"), patch(ids[0], "title", "new")));
        }, films(ids));
        assertThat((List<Record>) rows.answered()).as("the answer in the input's order")
            .extracting(r -> r == null ? null : r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(null, ids[0]);
        assertThat(rows.after()).containsExactly(List.of("new", "kept"));
        var nodeIds = run("patchFilmIds", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(ids[0], "title", "new"), patch(MISSING, "title", "x")));
        }, films(ids));
        assertThat((List<Object>) nodeIds.answered()).containsExactly(id("Film", ids[0]), null);
    }

    /**
     * Deletes the films of {@code ids}: a row written gone before the read after the write's commit, as
     * another session's delete, or a row-level security policy hiding it from the reader, leaves it.
     */
    private static java.util.function.Consumer<DSLContext> deleteFilms(int[] ids) {
        return dsl -> dsl.deleteFrom(Tables.FILM).where(Tables.FILM.FILM_ID.in(
            java.util.Arrays.stream(ids).boxed().toList())).execute();
    }

    @Test
    void aRowUpdatedThatTheReadAfterTheCommitDoesNotFindAnswersNull() {
        int[] ids = new int[1];
        var ran = run("patchFilm", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", patch(ids[0], "title", "new"));
        }, tx -> tx.fetchCount(Tables.FILM, Tables.FILM.FILM_ID.eq(ids[0])), deleteFilms(ids));
        assertThat(ran.updates()).as("the update ran").hasSize(1);
        assertThat(ran.after()).as("its row is gone by the read").isZero();
        assertThat(ran.answered()).as("a miss, not an error").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRowUpdatedThatTheReadAfterTheCommitDoesNotFindIsNullInItsPlace() {
        int[] kept = new int[1];
        int[] gone = new int[1];
        var ran = run("patchFilms", tx -> {
            gone[0] = film(tx, "old", "kept");
            kept[0] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(gone[0], "title", "new"), patch(kept[0], "title", "new")));
        }, films(kept), deleteFilms(gone));
        assertThat(ran.updates()).as("one statement updated both").hasSize(1);
        assertThat((List<Record>) ran.answered()).as("null where the gone row was, in the input's order")
            .extracting(r -> r == null ? null : r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(null, kept[0]);
        assertThat(ran.after()).containsExactly(List.of("new", "kept"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListIntoAPayloadMatchingEveryKeyHoldsEveryRowInTheInputsOrder() {
        int[] ids = new int[2];
        var ran = run("patchFilmsPayload", tx -> {
            ids[0] = film(tx, "old", "kept");
            ids[1] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(ids[1], "title", "b"), patch(ids[0], "title", "a")));
        }, films(ids));
        assertThat((List<Record>) ran.fields().get("films")).extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactly(ids[1], ids[0]);
    }

    @Test
    void aListIntoAPayloadFailsOnAMissCountingItAndRollsBackWhatWasWritten() {
        int[] ids = new int[1];
        assertThatThrownBy(() -> run("patchFilmsPayload", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(ids[0], "title", "new"), patch(MISSING, "title", "x")));
        }, films(ids)))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(zeroRowsMatched).hasMessageContaining("matched zero rows");
                assertThat(failed.left).as("the matched film is as it was").isEqualTo(List.of(List.of("old", "kept")));
            });
    }

    @Test
    void anInputSendingNoColumnToSetStillFailsAPayloadListWhereItsKeyMatchesNoRow() {
        assertThatThrownBy(() -> run("patchFilmsPayload", tx -> Map.of("in", List.of(patch(MISSING, null, null))),
                tx -> null))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(zeroRowsMatched);
                assertThat(failed.updates).isEmpty();
            });
    }

    @Test
    void anEmptyListWritesNothingAndRunsNoStatement() {
        var ran = run("patchFilms", tx -> Map.of("in", List.of()), tx -> null);
        assertThat((List<?>) ran.answered()).isEmpty();
        assertThat(ran.updates()).isEmpty();
    }

    @Test
    void aListNamingOneKeyTwiceFailsBeforeAnythingIsWritten() {
        int[] ids = new int[1];
        assertThatThrownBy(() -> run("patchFilms", tx -> {
            ids[0] = film(tx, "old", "kept");
            return Map.of("in", List.of(patch(ids[0], "title", "a"), patch(ids[0], "title", "b")));
        }, films(ids)))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(clientError).hasMessageContaining("more than once");
                assertThat(failed.updates).isEmpty();
                assertThat(failed.left).isEqualTo(List.of(List.of("old", "kept")));
            });
    }

    /** Scenes 1 and 2 of a new film, 2 the child of 1, both labelled {@code label}; the film's key. */
    private static int scenes(DSLContext tx, String label) {
        int film = film(tx, marker(), null);
        tx.insertInto(Tables.FILM_SCENE, Tables.FILM_SCENE.FILM_ID, Tables.FILM_SCENE.SCENE_NO,
                Tables.FILM_SCENE.PARENT_SCENE_NO, Tables.FILM_SCENE.LABEL)
            .values(film, 1, null, label).values(film, 2, 1, label).execute();
        return film;
    }

    /** The (parent_scene_no, label) of scene {@code sceneNo} of {@code film[0]}. */
    private static Function<DSLContext, List<Object>> scene(int[] film, int sceneNo) {
        return tx -> tx.select(Tables.FILM_SCENE.PARENT_SCENE_NO, Tables.FILM_SCENE.LABEL).from(Tables.FILM_SCENE)
            .where(Tables.FILM_SCENE.FILM_ID.eq(film[0]), Tables.FILM_SCENE.SCENE_NO.eq(sceneNo))
            .fetchOne().intoList();
    }

    @Test
    void anExplicitNullParentClearsTheParentAndKeepsTheFilmItsIdHolds() {
        int[] film = new int[1];
        var ran = run("reparentScene", tx -> {
            film[0] = scenes(tx, "kept");
            var in = new HashMap<String, Object>();
            in.put("id", id("FilmScene", film[0], 2));
            in.put("parent", null);
            return Map.of("in", in);
        }, scene(film, 2));
        assertThat(ran.after()).containsExactly(null, "kept");
        assertThat(ran.updates()).singleElement().satisfies(u -> assertThat(setClause(u)).doesNotContain("film_id"));
    }

    @Test
    void twoInputsBindingOneColumnToDifferentValuesFailBeforeAnythingIsWritten() {
        int[] film = new int[2];
        assertThatThrownBy(() -> run("reparentScene", tx -> {
            film[0] = scenes(tx, "kept");
            film[1] = scenes(tx, "kept");
            // The scene is film[0]'s; the parent named is film[1]'s, so film_id is bound twice, differently.
            return Map.of("in", Map.of("id", id("FilmScene", film[0], 2), "parent", id("FilmScene", film[1], 1),
                "label", "new"));
        }, scene(film, 2)))
            .isInstanceOfSatisfying(Failed.class, failed -> {
                assertThat(failed.getCause()).isInstanceOf(clientError)
                    .hasMessageContaining("Conflicting values supplied for");
                assertThat(failed.updates).isEmpty();
                assertThat(failed.left).isEqualTo(java.util.Arrays.asList(1, "kept"));
            });
    }

    @Test
    void twoInputsBindingOneColumnAlikeWriteTheRow() {
        int[] film = new int[1];
        var ran = run("reparentScene", tx -> {
            film[0] = scenes(tx, "kept");
            tx.insertInto(Tables.FILM_SCENE, Tables.FILM_SCENE.FILM_ID, Tables.FILM_SCENE.SCENE_NO)
                .values(film[0], 3).execute();
            return Map.of("in", Map.of("id", id("FilmScene", film[0], 2), "parent", id("FilmScene", film[0], 3),
                "label", "new"));
        }, scene(film, 2));
        assertThat(ran.after()).containsExactly(3, "new");
        assertThat(ran.answered()).isNotNull();
    }
}

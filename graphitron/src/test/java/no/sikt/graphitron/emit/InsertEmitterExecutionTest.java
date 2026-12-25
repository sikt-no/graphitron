package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.OutboxFailureRuntime;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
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

/**
 * {@link InsertEmitter} over every insert of the {@code scenarios/insert-write} fact document, compiled
 * beside the generated node id encoder and transaction provider and run against PostgreSQL. An insert
 * builds its input into the written table's record and inserts it, a column the client did not send
 * taking the table's default; a list of inputs writes one row per input in one statement, handed back
 * in the input's order, a column one input sets and another leaves unset taking the default for the
 * latter, and an empty list running no statement; the rows written are lifted onto the field's type, or their node ids encoded, or held by a
 * payload whose fields read them. The document's shapes include a composite-key node id carrying the
 * new row's own key, an ID payload field, a list data field under a single input, two data fields in one
 * payload, and a payload of errors alone. Each case runs in a transaction it rolls back.
 */
@ExecutionTier
class InsertEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "insertrun";
    private static final ClassName HOST = ClassName.get(PACKAGE, "Inserts");
    private static final ClassName ENCODER = ClassName.get(PACKAGE + ".util", NodeIdEncoderClassGenerator.CLASS_NAME);

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static Method encode;
    /** Each insert's payload field methods, by the insert's field name, then the payload field's. */
    private static Map<String, Map<String, String>> payloadFields;

    @BeforeAll
    static void emit() throws Exception {
        record Read(List<InsertQuery.Row> inserts, List<NodeIdEncoderQuery.Node> nodes) {}
        var read = FACTS.read("scenarios/insert-write",
            graph -> new Read(InsertQuery.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle())));
        var outbox = new OutboxEmitter.Runtime(ClassName.get(OutboxFailureRuntime.class).nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's inserts carry no @outbox");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's inserts carry no @outbox");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("the document's inserts carry no @outbox");
                }
            });
        Function<String, ClassName> projection = type -> ClassName.get(PACKAGE, type);
        var runtime = new InsertEmitter.Runtime(PACKAGE, ClassName.get(PACKAGE, "SelectionOccurrences"), projection,
            new NodeIdDecodeEmitter.Runtime(ENCODER, PACKAGE), outbox);
        var host = TypeSpec.classBuilder(HOST).addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        payloadFields = new HashMap<>();
        for (var row : read.inserts()) {
            var rendered = InsertEmitter.render(row, HOST, OutboxQuery.FieldOutbox.none(), runtime);
            host.addMethod(rendered.body());
            rendered.helpers().forEach(host::addMethod);
            var fields = new HashMap<String, String>();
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
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** What an insert answered and what its payload's fields read, with the written table's rows to compare. */
    private record Ran(Object answered, Map<String, Object> fields, Result<Record> films, int inserts) {}

    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Ran ran;

        RolledBack(Ran ran) {
            super(null, null, false, false);
            this.ran = ran;
        }
    }

    /**
     * Calls the insert {@code field} with {@code arguments} in a transaction that is rolled back, then
     * each of its payload's fields on what it answered, and reads the films titled {@code title}.
     */
    private static Ran run(String field, Map<String, Object> arguments, String title) {
        return run(field, arguments, tx -> tx.select(Tables.FILM.fields()).from(Tables.FILM)
            .where(Tables.FILM.TITLE.eq(title)).orderBy(Tables.FILM.FILM_ID).fetch());
    }

    /**
     * Calls the insert {@code field} with {@code arguments} in a transaction that is rolled back, then
     * each of its payload's fields on what it answered, and reads what {@code read} selects.
     */
    private static Ran run(String field, Map<String, Object> arguments, Function<DSLContext, Result<Record>> read) {
        return run(field, arguments, read, null);
    }

    /**
     * As {@link #run(String, Map, Function)}, {@code afterWrite} running on the case's connection as soon as
     * the insert statement is done, before anything reads the rows written, as another session's change
     * committing between the write's commit and the read after it would land.
     */
    private static Ran run(String field, Map<String, Object> arguments, Function<DSLContext, Result<Record>> read,
                           java.util.function.Consumer<DSLContext> afterWrite) {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                var inserts = new java.util.concurrent.atomic.AtomicInteger();
                org.jooq.ExecuteListener counting = new org.jooq.ExecuteListener() {
                    @Override
                    public void executeStart(org.jooq.ExecuteContext ctx) {
                        if (ctx.sql() != null && ctx.sql().stripLeading().toLowerCase(java.util.Locale.ROOT).startsWith("insert")) {
                            inserts.incrementAndGet();
                        }
                    }

                    @Override
                    public void end(org.jooq.ExecuteContext ctx) {
                        if (afterWrite != null && ctx.sql() != null
                                && ctx.sql().stripLeading().toLowerCase(java.util.Locale.ROOT).startsWith("insert")) {
                            // On the case's own configuration, which this listener does not watch.
                            afterWrite.accept(DSL.using(configuration));
                        }
                    }
                };
                DSLContext tx = DSL.using(configuration.derive(new org.jooq.impl.DefaultExecuteListenerProvider(counting)));
                Object answered = invoke(field + "Call", env, tx);
                int written = inserts.get();
                var fields = new LinkedHashMap<String, Object>();
                for (var entry : payloadFields.get(field).entrySet()) {
                    fields.put(entry.getKey(), invoke(entry.getValue(), env, tx, answered));
                }
                var films = read.apply(tx);
                throw new RolledBack(new Ran(answered, fields, films, written));
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.ran;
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

    private static String filmId(Object id) throws Exception {
        return (String) encode.invoke(null, "Film", new Object[] {id});
    }

    private static Map<String, Object> film(String title) {
        return Map.of("title", title, "languageId", 1);
    }

    private static String title() {
        return "insert-" + java.util.UUID.randomUUID();
    }

    @Test
    void anInsertWritesTheColumnsSentAndLeavesTheRestToTheTablesDefaults() {
        var title = title();
        var ran = run("addFilm", Map.of("in", film(title)), title);
        assertThat(ran.films()).hasSize(1);
        var written = ran.films().get(0);
        assertThat(written.get(Tables.FILM.LANGUAGE_ID)).isEqualTo(1);
        assertThat(written.get(Tables.FILM.RENTAL_DURATION)).as("the column's default").isEqualTo((short) 3);
        var lifted = (Record) ran.answered();
        assertThat(lifted.get(Tables.FILM.FILM_ID.getName())).isEqualTo(written.get(Tables.FILM.FILM_ID));
        assertThat(lifted.get(Tables.FILM.TITLE.getName())).isEqualTo(title);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListOfInputsWritesARowEachAndHandsThemBackInTheInputsOrder() {
        var title = title();
        var ran = run("addFilms", Map.of("in", List.of(
            Map.of("title", title, "languageId", 1, "rentalDuration", 7),
            Map.of("title", title, "languageId", 2))), title);
        assertThat(ran.films()).extracting(r -> r.get(Tables.FILM.RENTAL_DURATION))
            .containsExactly((short) 7, (short) 3);
        assertThat((List<Record>) ran.answered()).extracting(r -> r.get(Tables.FILM.LANGUAGE_ID.getName()))
            .containsExactly(1, 2);
        assertThat((List<Record>) ran.answered()).extracting(r -> r.get(Tables.FILM.FILM_ID.getName()))
            .containsExactlyElementsOf(ran.films().getValues(Tables.FILM.FILM_ID));
        assertThat(ran.inserts()).as("one statement for the list").isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theRowsReturnedLineUpWithTheInputsOrderWhateverTheKeysOrder() {
        var title = title();
        var ran = run("addFilms", Map.of("in", List.of(
            Map.of("title", title + "-c", "languageId", 3),
            Map.of("title", title + "-a", "languageId", 1),
            Map.of("title", title + "-b", "languageId", 2, "rentalDuration", 5))), title + "-a");
        assertThat((List<Record>) ran.answered()).extracting(r -> r.get(Tables.FILM.TITLE.getName()))
            .containsExactly(title + "-c", title + "-a", title + "-b");
        assertThat(ran.inserts()).isEqualTo(1);
    }

    @Test
    void anEmptyListWritesNothingAndRunsNoStatement() {
        var ran = run("addFilms", Map.of("in", List.of()), "");
        assertThat((List<?>) ran.answered()).isEmpty();
        assertThat(ran.inserts()).isZero();
    }

    @Test
    void anIdReturnIsTheNodeIdOfTheRowWritten() throws Exception {
        var title = title();
        var ran = run("addFilmId", Map.of("in", film(title)), title);
        assertThat(ran.answered()).isEqualTo(filmId(ran.films().get(0).get(Tables.FILM.FILM_ID)));
    }

    @Test
    void aListOfIdsIsOneNodeIdPerRowWrittenInTheInputsOrder() throws Exception {
        var title = title();
        var ran = run("addFilmIds", Map.of("in", List.of(film(title), film(title))), title);
        assertThat(ran.answered()).isEqualTo(List.of(
            filmId(ran.films().get(0).get(Tables.FILM.FILM_ID)), filmId(ran.films().get(1).get(Tables.FILM.FILM_ID))));
    }

    @Test
    void aCompositeKeyNodeIdCarriesTheNewRowsOwnKey() throws Exception {
        var pair = TestDatabase.dsl().select(Tables.ACTOR.ACTOR_ID, Tables.FILM.FILM_ID)
            .from(Tables.ACTOR, Tables.FILM)
            .whereNotExists(DSL.selectOne().from(Tables.FILM_ACTOR).where(
                Tables.FILM_ACTOR.ACTOR_ID.eq(Tables.ACTOR.ACTOR_ID), Tables.FILM_ACTOR.FILM_ID.eq(Tables.FILM.FILM_ID)))
            .limit(1).fetchOne();
        var id = (String) encode.invoke(null, "FilmActor", new Object[] {pair.value1(), pair.value2()});
        var ran = run("addFilmActor", Map.of("in", Map.of("id", id)), "");
        var lifted = (Record) ran.answered();
        assertThat(lifted.get(Tables.FILM_ACTOR.ACTOR_ID.getName())).isEqualTo(pair.value1());
        assertThat(lifted.get(Tables.FILM_ACTOR.FILM_ID.getName())).isEqualTo(pair.value2());
    }

    @Test
    void aPayloadsDataFieldReadsTheRowWritten() {
        var title = title();
        var ran = run("addFilmPayload", Map.of("in", film(title)), title);
        var film = (Record) ran.fields().get("film");
        assertThat(film.get(Tables.FILM.FILM_ID.getName())).isEqualTo(ran.films().get(0).get(Tables.FILM.FILM_ID));
    }

    @Test
    void aPayloadsIdFieldIsTheNodeIdOfTheRowWritten() throws Exception {
        var title = title();
        var ran = run("addFilmIdPayload", Map.of("in", film(title)), title);
        assertThat(ran.fields().get("id")).isEqualTo(filmId(ran.films().get(0).get(Tables.FILM.FILM_ID)));
    }

    @Test
    void severalDataFieldsInOnePayloadEachReadTheRowWritten() {
        var title = title();
        var ran = run("addFilmTwicePayload", Map.of("in", film(title)), title);
        var id = ran.films().get(0).get(Tables.FILM.FILM_ID);
        assertThat(((Record) ran.fields().get("film")).get(Tables.FILM.FILM_ID.getName())).isEqualTo(id);
        assertThat(((Record) ran.fields().get("again")).get(Tables.FILM.FILM_ID.getName())).isEqualTo(id);
    }

    @Test
    void aPayloadOfErrorsAloneStillWrites() {
        var title = title();
        var ran = run("addFilmErrorsPayload", Map.of("in", film(title)), title);
        assertThat(ran.films()).hasSize(1);
        assertThat(ran.fields()).isEmpty();
    }

    /**
     * An inventory row of film 1 in store 2, under a key no seeded row holds: the seed writes its keys
     * itself, so the table's sequence would hand out one already taken.
     */
    private static Map<String, Object> inventory() {
        return Map.of("inventoryId", 1_000_000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000),
            "filmId", 1, "storeId", 2);
    }

    /** The inventory rows of the film and store the insert wrote, newest last. */
    private static Function<DSLContext, Result<Record>> inventoryOf(int film, int store) {
        return tx -> tx.select(Tables.INVENTORY.fields()).from(Tables.INVENTORY)
            .where(Tables.INVENTORY.FILM_ID.eq(film), Tables.INVENTORY.STORE_ID.eq(store))
            .orderBy(Tables.INVENTORY.INVENTORY_ID).fetch();
    }

    @Test
    void aNodeIdKeyedOnMoreThanThePrimaryKeyIsEncodedFromTheKeyColumnsTheWriteReturned() throws Exception {
        var ran = run("addInventoryId", Map.of("in", inventory()), inventoryOf(1, 2));
        var written = ran.films().get(ran.films().size() - 1);
        assertThat(ran.answered()).isEqualTo(encode.invoke(null, "InventoryUnit",
            new Object[] {written.get(Tables.INVENTORY.INVENTORY_ID), written.get(Tables.INVENTORY.STORE_ID)}));
    }

    @Test
    void aPayloadIdNamingANodeKeyedOnMoreThanThePrimaryKeyIsEncodedFromTheKeyColumnsTheWriteReturned()
            throws Exception {
        var ran = run("addInventoryIdPayload", Map.of("in", inventory()), inventoryOf(1, 2));
        var written = ran.films().get(ran.films().size() - 1);
        assertThat(ran.fields().get("id")).isEqualTo(encode.invoke(null, "InventoryUnit",
            new Object[] {written.get(Tables.INVENTORY.INVENTORY_ID), written.get(Tables.INVENTORY.STORE_ID)}));
    }

    @Test
    void aRowLiftedByItsKeyReadsTheColumnsTheWriteDidNotReturn() {
        var ran = run("addInventoryRow", Map.of("in", inventory()), inventoryOf(1, 2));
        var written = ran.films().get(ran.films().size() - 1);
        var lifted = (Record) ran.answered();
        assertThat(lifted.get(Tables.INVENTORY.INVENTORY_ID.getName()))
            .isEqualTo(written.get(Tables.INVENTORY.INVENTORY_ID));
        assertThat(lifted.get(Tables.INVENTORY.FILM_ID.getName())).as("a column only the lift reads").isEqualTo(1);
    }

    /**
     * Deletes the films titled {@code title}: a row written gone before the read after the write's
     * commit, as another session's delete, or a row-level security policy hiding it from the reader, leaves it.
     */
    private static java.util.function.Consumer<DSLContext> deleteFilms(String title) {
        return dsl -> dsl.deleteFrom(Tables.FILM).where(Tables.FILM.TITLE.eq(title)).execute();
    }

    @Test
    void aRowWrittenThatTheReadAfterTheCommitDoesNotFindAnswersNull() {
        var title = title();
        var ran = run("addFilm", Map.of("in", film(title)), tx -> tx.select(Tables.FILM.fields()).from(Tables.FILM)
            .where(Tables.FILM.TITLE.eq(title)).fetch(), deleteFilms(title));
        assertThat(ran.inserts()).as("the insert ran").isEqualTo(1);
        assertThat(ran.films()).as("its row is gone by the read").isEmpty();
        assertThat(ran.answered()).as("a miss, not an error").isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRowWrittenThatTheReadAfterTheCommitDoesNotFindIsNullInItsPlace() {
        var title = title();
        var gone = title + "-gone";
        var ran = run("addFilms", Map.of("in", List.of(film(gone), film(title), film(gone))),
            tx -> tx.select(Tables.FILM.fields()).from(Tables.FILM).where(Tables.FILM.TITLE.eq(title)).fetch(),
            deleteFilms(gone));
        assertThat(ran.inserts()).as("one statement wrote all three").isEqualTo(1);
        assertThat((List<Record>) ran.answered()).as("null where each gone row was, in the input's order")
            .extracting(r -> r == null ? null : r.get(Tables.FILM.TITLE.getName()))
            .containsExactly(null, title, null);
    }
}

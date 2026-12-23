package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import graphql.GraphQLContext;
import graphql.execution.ExecutionId;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.OutboxFailureRuntime;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.render.CatalogRefs;
import no.sikt.graphitron.rewrite.generators.util.GraphitronTransactionProviderGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Record1;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OwnedTransactionBody} around stub writes, compiled beside the emitted
 * {@code GraphitronTransactionProvider} and run against PostgreSQL. The rows are read from two fact
 * documents: {@code scenarios/outbox-error-outcome}, whose {@code Mutation.createFilm} is a DML write
 * with a {@code FilmCreated} success message, and {@code scenarios/outbox-service-transactions},
 * whose {@code Mutation.writeInField} is a service write with a begin message and a success message;
 * and from {@code scenarios/outbox-begin-every-mutation}, whose {@code Mutation.rentFilm} is a routine
 * write with no {@code @outbox} that writes the configured begin message, a begin and no row.
 * A stub write leaves a {@code Write} message of its own, so the order the outbox holds a call's
 * messages in is the order the body ran its parts in. Each case runs in a transaction it rolls back.
 */
@ExecutionTier
class OwnedTransactionBodyExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "ownedtransactionrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);
    private static final ClassName PROBES = ClassName.get(PACKAGE, "Probes");
    private static final ClassName ANSWER = PROBES.nestedClass("Answer");
    private static final ClassName DSL_CLASS = ClassName.get(DSL.class);
    private static final ClassName DSL_CONTEXT = ClassName.get(DSLContext.class);
    private static final ClassName ENV = ClassName.get(DataFetchingEnvironment.class);
    private static final String BEGIN = "Mutation.writeInField.begin";
    private static final String SERVICE_SUCCESS = "Mutation.writeInField";
    private static final String ROUTINE_BEGIN = "Mutation.rentFilm.begin";

    private static EmittedCodeHarness harness;
    private static Map<String, Method> methods;
    private static OwnedTransactionBody.Emitted bare;

    @BeforeAll
    static void emit() throws Exception {
        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the documents' messages read no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    throw new AssertionError("a success or begin message reads no $error");
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    throw new AssertionError("a success or begin message reads no $error");
                }
            });
        var write = FACTS.read("scenarios/outbox-error-outcome",
            graph -> OutboxQuery.read(graph.handle()).at("Mutation", "createFilm"));
        var service = FACTS.read("scenarios/outbox-service-transactions",
            graph -> OutboxQuery.read(graph.handle()).at("Mutation", "writeInField"));

        var routine = FACTS.read("scenarios/outbox-begin-every-mutation",
            graph -> OutboxQuery.read(graph.handle()).at("Mutation", "rentFilm"));
        assertThat(routine.row()).as("a field with no @outbox has no row").isEmpty();
        assertThat(routine.begin()).as("and writes the configured begin message").isPresent();

        var table = ((OutboxQuery.Write) write.row().orElseThrow().producer()).table();
        var filmId = CodeBlock.of("$T.$L.FILM_ID", CatalogRefs.className(table.constantsClassName()),
            table.javaFieldName());
        TypeName record = ParameterizedTypeName.get(ClassName.get(Record1.class), ClassName.get(Integer.class));
        TypeName result = ParameterizedTypeName.get(ClassName.get("org.jooq", "Result"), record);
        TypeName answered = ParameterizedTypeName.get(ANSWER, ClassName.get(String.class));
        var captured = List.of("FILM_ID");

        var one = new OwnedTransactionBody.Expression(
            CodeBlock.of("$T.write($T.using(tx), marker, id)", PROBES, DSL_CLASS),
            OwnedTransactionBody.Written.rows(record, false, captured));
        var loop = new OwnedTransactionBody.Statements(into -> CodeBlock.builder()
                .addStatement("$T $L = $T.using(tx).newResult($L)", result, into, DSL_CLASS, filmId)
                .beginControlFlow("for (int i = 0; i < n; i++)")
                .addStatement("$L.add($T.write($T.using(tx), marker, i + 1))", into, PROBES, DSL_CLASS)
                .endControlFlow()
                .build(),
            OwnedTransactionBody.Written.rows(result, true, captured));
        var answer = new OwnedTransactionBody.Statements(into -> CodeBlock.builder()
                .addStatement("$T $L = $T.answer($T.using(tx), marker)", String.class, into, PROBES, DSL_CLASS)
                .build(),
            OwnedTransactionBody.Written.answer(ClassName.get(String.class)));
        var judged = new OwnedTransactionBody.Statements(into -> CodeBlock.builder()
                .addStatement("$T $L = $T.judge($T.using(tx), marker, refuse)", answered, into, PROBES, DSL_CLASS)
                .build(),
            OwnedTransactionBody.Written.outcome(answered, ANSWER.nestedClass("Success"), ClassName.get(String.class)));

        bare = OwnedTransactionBody.render(OutboxQuery.FieldOutbox.none(), one, "dsl", PACKAGE, runtime);
        var companions = new ArrayList<MethodSpec>();
        var fetchers = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper())
            .addMethod(body("single", record, OwnedTransactionBody.render(write, one, "dsl", PACKAGE, runtime),
                companions, Integer.class, "id"))
            .addMethod(body("bare", record, bare, companions, Integer.class, "id"))
            .addMethod(body("looped", result, OwnedTransactionBody.render(write, loop, "dsl", PACKAGE, runtime),
                companions, int.class, "n"))
            .addMethod(body("answered", ClassName.get(String.class),
                OwnedTransactionBody.render(service, answer, "dsl", PACKAGE, runtime),
                companions, null, null))
            .addMethod(body("judged", answered,
                OwnedTransactionBody.render(service, judged, "dsl", PACKAGE, runtime),
                companions, boolean.class, "refuse"))
            // A routine write's capture is one expression on tx, as the routine-write emitter hands it in.
            .addMethod(body("routine", record, OwnedTransactionBody.render(routine, one, "dsl", PACKAGE, runtime),
                companions, Integer.class, "id"));
        // The two service bodies render the same begin and success companions; the two DML bodies
        // render the write's companion over a row and over a result, which overload.
        var seen = new java.util.HashSet<String>();
        companions.stream().filter(m -> seen.add(m.toString())).forEach(fetchers::addMethod);

        var dir = Files.createTempDirectory("ownedtransaction");
        var files = new ArrayList<Path>();
        files.add(JavaFile.builder(PACKAGE, fetchers.build()).build().writeToPath(dir));
        files.add(JavaFile.builder(PACKAGE, probes(filmId, record)).build().writeToPath(dir));
        for (var spec : GraphitronTransactionProviderGenerator.generate(PACKAGE)) {
            files.add(JavaFile.builder(PACKAGE + ".schema", spec).build().writeToPath(dir));
        }
        files.add(JavaFile.builder(PACKAGE + ".schema", LiftEmitterPipelineTest.ownedConnectionsStub()).build()
            .writeToPath(dir));
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        methods = harness.methods(PACKAGE + ".Fetchers");
    }

    /**
     * {@code static <type> <name>(DataFetchingEnvironment env, DSLContext dsl, String marker[, <extra>])},
     * returning the body's transaction; the body's companions are collected into {@code companions}.
     */
    private static MethodSpec body(String name, TypeName type, OwnedTransactionBody.Emitted emitted,
                                   List<MethodSpec> companions, Class<?> extraType, String extra) {
        companions.addAll(emitted.companions());
        var method = MethodSpec.methodBuilder(name)
            .addModifiers(Modifier.STATIC)
            .returns(type)
            .addParameter(ENV, "env")
            .addParameter(DSL_CONTEXT, "dsl")
            .addParameter(String.class, "marker")
            // commitWrite declares it: opening the transaction for the field's reads can fail after
            // the commit. A refused commit is a DataAccessException.
            .addException(java.sql.SQLException.class);
        if (extraType != null) {
            method.addParameter(extraType, extra);
        }
        return method.addCode(CodeBlock.builder().add("return ").add(emitted.transaction()).add(";\n").build())
            .build();
    }

    /**
     * The stub writes: each leaves a {@code Write} message carrying its marker, then answers the
     * written row, a service's answer, or an outcome that refuses where asked to.
     */
    private static TypeSpec probes(CodeBlock filmId, TypeName record) {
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
        var string = ClassName.get(String.class);
        return TypeSpec.classBuilder(PROBES).addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addType(answer)
            .addMethod(MethodSpec.methodBuilder("write")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(record)
                .addParameter(DSL_CONTEXT, "tx")
                .addParameter(string, "marker")
                .addParameter(Integer.class, "id")
                .addStatement("tx.execute($S, marker)",
                    "insert into outbox (type, payload) values ('Write', jsonb_build_object('marker', ?::text))")
                .beginControlFlow("if (id == null)")
                .addStatement("return null")
                .endControlFlow()
                .addStatement("$T r = tx.newRecord($L)", record, filmId)
                .addStatement("r.value1(id)")
                .addStatement("return r")
                .build())
            .addMethod(MethodSpec.methodBuilder("answer")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(string)
                .addParameter(DSL_CONTEXT, "tx")
                .addParameter(string, "marker")
                .addStatement("write(tx, marker, null)")
                .addStatement("return marker")
                .build())
            .addMethod(MethodSpec.methodBuilder("judge")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(ParameterizedTypeName.get(ANSWER, string))
                .addParameter(DSL_CONTEXT, "tx")
                .addParameter(string, "marker")
                .addParameter(boolean.class, "refuse")
                .addStatement("write(tx, marker, null)")
                .addStatement("return refuse ? new $T<>() : new $T<>(marker)",
                    ANSWER.nestedClass("Refused"), ANSWER.nestedClass("Success"))
                .build())
            .build();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    /** What a call answered and the types of the messages it left, in the order written. */
    private record Ran(Object answered, List<String> messages) {}

    /** What a transaction that is rolled back hands out. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Ran ran;

        RolledBack(Ran ran) {
            super(null, null, false, false);
            this.ran = ran;
        }
    }

    /**
     * Calls {@code method} with {@code marker} and {@code extra} in a transaction that is rolled back,
     * and reads the messages carrying the marker, in the order the outbox's insert positions put them.
     */
    private static Ran run(String method, Map<String, Object> arguments, String marker, Object... extra) {
        var env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .executionId(ExecutionId.from(marker))
            .mergedField(graphql.execution.MergedField.newMergedField(
                graphql.language.Field.newField(method).build()).build())
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
        try {
            TestDatabase.dsl().transaction(configuration -> {
                DSLContext tx = DSL.using(configuration);
                var args = new ArrayList<Object>(List.of(env, tx, marker));
                args.addAll(java.util.Arrays.asList(extra));
                Object answered;
                try {
                    answered = methods.get(method).invoke(null, args.toArray());
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new RuntimeException(e.getCause());
                }
                var types = tx.fetch("select type from outbox where strpos(payload::text, ?) > 0 order by lsn", marker)
                    .getValues(0, String.class);
                throw new RolledBack(new Ran(answered, types));
            });
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RolledBack rolledBack) return rolledBack.ran;
            }
            throw e;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    private static String marker() {
        return "owned-" + UUID.randomUUID();
    }

    private static Ran write(String method, Object extra) {
        var marker = marker();
        return run(method, Map.of("in", Map.of("title", marker)), marker, extra);
    }

    private static Ran service(String method, Object... extra) {
        var marker = marker();
        return run(method, Map.of("marker", marker), marker, extra);
    }

    @Test
    void anExpression_isWrittenThenItsSuccessMessage() {
        var ran = write("single", 7);

        assertThat(ran.messages()).containsExactly("Write", "FilmCreated");
        assertThat(((Record1<?>) ran.answered()).value1()).as("the body answers what was written").isEqualTo(7);
    }

    @Test
    void aWriteThatMatchedNothing_writesNoSuccessMessage() {
        var ran = write("single", (Object) null);

        assertThat(ran.messages()).containsExactly("Write");
        assertThat(ran.answered()).isNull();
    }

    @Test
    void statementsAroundALoop_writeTheSuccessMessageOncePerCall() {
        var ran = write("looped", 3);

        assertThat(ran.messages()).containsExactly("Write", "Write", "Write", "FilmCreated");
        assertThat((List<?>) ran.answered()).hasSize(3);
    }

    @Test
    void statementsThatWroteNoRow_writeNoSuccessMessage() {
        var ran = write("looped", 0);

        assertThat(ran.messages()).isEmpty();
        assertThat((List<?>) ran.answered()).isEmpty();
    }

    @Test
    void anExpressionWithNoCompanion_isInlinedWithNothingBesideIt() {
        assertThat(bare.companions()).as("no companion is rendered for a field the store states none for").isEmpty();
        assertThat(bare.readsJsonValue()).isFalse();

        var ran = write("bare", 7);

        assertThat(ran.messages()).containsExactly("Write");
        assertThat(((Record1<?>) ran.answered()).value1()).isEqualTo(7);
    }

    @Test
    void aServiceWrite_isBegunThenWrittenThenItsSuccessMessage() {
        var ran = service("answered");

        assertThat(ran.messages()).containsExactly(BEGIN, "Write", SERVICE_SUCCESS);
    }

    @Test
    void aRoutineShapedWriteWithNoOutbox_isBegunThenWritten_inOneTransaction() {
        var ran = write("routine", 7);

        assertThat(ran.messages()).as("the begin message, then the write, and no success message")
            .containsExactly(ROUTINE_BEGIN, "Write");
        assertThat(((Record1<?>) ran.answered()).value1()).isEqualTo(7);
    }

    @Test
    void aRefusedOutcome_writesNoSuccessMessage() {
        assertThat(service("judged", true).messages()).containsExactly(BEGIN, "Write");
        assertThat(service("judged", false).messages()).containsExactly(BEGIN, "Write", SERVICE_SUCCESS);
    }
}

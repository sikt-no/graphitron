package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import no.sikt.graphitron.emit.stub.OutboxFailureRuntime;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.util.ErrorTypeFetcherClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @construct} of texts on an {@code @error} type's field, emitted as the store states it and
 * compiled: the record it builds, the error type's constant and the fetcher answering it, the
 * constructed type's field fetchers reading the record back, and an {@code @outbox(on: ERROR)}
 * companion reading the claimed error's constant whole, as a JSON object, and one text of it, run
 * against PostgreSQL. Read from the {@code scenarios/error-constant-field} fact document, whose two
 * error types each build a {@code Feilnavn} from three texts.
 *
 * <p>The companion's type choice is the stub {@link OutboxFailureRuntime}'s, the claimed exception's
 * message naming the member; its field read is the member's own fetchers class, as the generated
 * runtime's is.
 */
@ExecutionTier
class ErrorConstantEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "errorconstantrun";
    private static final ClassName RUNTIME = ClassName.get(OutboxFailureRuntime.class);
    private static final String EVENT = "FilmFailed";

    private static EmittedCodeHarness harness;

    private record Read(ConstructEmission constructs, OutboxQuery.Rows rows) {}

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read("scenarios/error-constant-field",
            graph -> new Read(ConstructEmission.read(graph.handle()), OutboxQuery.read(graph.handle())));
        var feilnavn = read.constructs().types().get("Feilnavn");
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".constructs.Feilnavn", ProjectionEmitter.constructRecord(feilnavn));
        var feilnavnFetchers = TypeSpec.classBuilder("FeilnavnFetchers").addModifiers(Modifier.PUBLIC);
        feilnavn.fields().forEach(f -> feilnavnFetchers.addMethod(ProjectionEmitter.componentFetcher(PACKAGE, feilnavn, f)));
        compiled.put(PACKAGE + ".fetchers.FeilnavnFetchers", feilnavnFetchers.build());
        for (var member : List.of("FilmLanguageMissing", "FilmGone")) {
            var cls = TypeSpec.classBuilder(member + "Fetchers").addModifiers(Modifier.PUBLIC);
            ErrorTypeFetcherClassGenerator.addConstants(cls, read.constructs().constantsOn(member), PACKAGE);
            compiled.put(PACKAGE + ".fetchers." + member + "Fetchers", cls.build());
        }

        var runtime = new OutboxEmitter.Runtime(RUNTIME.nestedClass("EmitException"),
            (member, coordinate) -> {
                throw new AssertionError("the document's failure message reads no session member");
            },
            new OutboxEmitter.ErrorReads() {
                @Override
                public CodeBlock typeChoice(String containerName, String sourceLocal, String envLocal) {
                    return CodeBlock.of("$T.typeOf($S, $L)", RUNTIME, containerName, sourceLocal);
                }

                @Override
                public CodeBlock fieldRead(String memberType, String field, String sourceLocal, String envLocal) {
                    return CodeBlock.of("$T.$L($L, $L)", ClassName.get(PACKAGE + ".fetchers", memberType + "Fetchers"),
                        ErrorTypeFetcherClassGenerator.readMethodName(field), sourceLocal, envLocal);
                }
            });
        var row = read.rows().rowFor("Mutation", "createFilm").orElseThrow();
        var host = TypeSpec.classBuilder("Fetchers").addModifiers(Modifier.PUBLIC)
            .addMethod(OutboxEmitter.jsonValueHelper())
            .addMethod(MethodSpec.methodBuilder("createFilm")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addParameter(DataFetchingEnvironment.class, "env")
                .addCode(OutboxEmitter.registration(row, RUNTIME))
                .build())
            .addMethods(OutboxEmitter.renderFailed(row, PACKAGE, runtime));
        compiled.put(PACKAGE + ".Fetchers", host.build());
        // The provider a generated transaction is opened through: here no scope is open, so it opens
        // the transaction on the context it is handed.
        var t = com.palantir.javapoet.TypeVariableName.get("T");
        compiled.put(PACKAGE + ".schema.GraphitronTransactionProvider",
            TypeSpec.classBuilder("GraphitronTransactionProvider").addModifiers(Modifier.PUBLIC)
                .addMethod(MethodSpec.methodBuilder("inTransaction")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .addTypeVariable(t)
                    .returns(t)
                    .addParameter(org.jooq.DSLContext.class, "dsl")
                    .addParameter(com.palantir.javapoet.ParameterizedTypeName.get(
                        ClassName.get(org.jooq.TransactionalCallable.class), t), "body")
                    .addStatement("return dsl.transactionResult(body)")
                    .build())
                .build());
        harness = EmittedCodeHarness.compile(compiled);
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
        TestDatabase.dsl().execute("delete from outbox where type = ?", EVENT);
    }

    @BeforeEach
    void forget() {
        OutboxFailureRuntime.registered = null;
        OutboxFailureRuntime.registeredEvents = null;
    }

    private static DataFetchingEnvironment env(Object source, Map<String, Object> arguments) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
            .graphQLContext(GraphQLContext.newContext().build())
            .source(source)
            .arguments(() -> graphql.collect.ImmutableMapWithNullValues.copyOf(arguments))
            .build();
    }

    private static Object call(String className, String method, DataFetchingEnvironment env) throws Exception {
        return harness.load(PACKAGE + "." + className).getMethod(method, DataFetchingEnvironment.class)
            .invoke(null, env);
    }

    @Test
    @DisplayName("the error type's field answers the record of its texts, whatever the error, and the type's fields read it")
    void theFieldAnswersTheConstant() throws Exception {
        var gone = call("fetchers.FilmGoneFetchers", "navn", env(new IllegalStateException("one"), Map.of()));
        var again = call("fetchers.FilmGoneFetchers", "navn", env(new IllegalStateException("another"), Map.of()));
        assertThat(again).as("one instance, whatever the error").isSameAs(gone);
        assertThat(call("fetchers.FeilnavnFetchers", "nb", env(gone, Map.of()))).isEqualTo("Filmen, borte");
        assertThat(call("fetchers.FeilnavnFetchers", "nn", env(gone, Map.of()))).isEqualTo("Filmen, borte");
        assertThat(call("fetchers.FeilnavnFetchers", "en", env(gone, Map.of()))).isEqualTo("The film, gone");

        var missing = call("fetchers.FilmLanguageMissingFetchers", "navn", env(null, Map.of()));
        assertThat(call("fetchers.FeilnavnFetchers", "nn", env(missing, Map.of())))
            .as("each error type its own texts, read through the one record type")
            .isEqualTo("Språket finst ikkje");
    }

    @Test
    @DisplayName("a failure message reads the claimed error's constant whole, as an object, and one text of it")
    void theOutboxReadsTheConstant() throws Exception {
        var title = "error-constant-" + UUID.randomUUID();
        harness.load(PACKAGE + ".Fetchers").getMethod("createFilm", DataFetchingEnvironment.class)
            .invoke(null, env(null, Map.of("in", Map.of("title", title))));
        assertThat(OutboxFailureRuntime.registered).as("the fetcher registered its failure companion").isNotNull();

        OutboxFailureRuntime.registered.write(TestDatabase.dsl(), new IllegalStateException("FilmLanguageMissing"));

        assertThat(TestDatabase.dsl().fetch("select payload -> 'feilnavn' ->> 'nb' as nb,"
                    + " payload -> 'feilnavn' ->> 'nn' as nn, payload -> 'feilnavn' ->> 'en' as en,"
                    + " payload ->> 'navnNb' as navn_nb, jsonb_typeof(payload -> 'feilnavn') as shape"
                    + " from outbox where type = ? order by occurred_at desc limit 1", EVENT).intoMaps())
            .singleElement().satisfies(row -> assertThat(row)
                .containsEntry("shape", "object")
                .containsEntry("nb", "Språket finnes ikke")
                .containsEntry("nn", "Språket finst ikkje")
                .containsEntry("en", "The language does not exist")
                .containsEntry("navn_nb", "Språket finnes ikke"));
    }

    @Test
    @DisplayName("nothing claimed leaves both keys out")
    void nothingClaimed() throws Exception {
        harness.load(PACKAGE + ".Fetchers").getMethod("createFilm", DataFetchingEnvironment.class)
            .invoke(null, env(null, Map.of("in", Map.of("title", "x"))));
        int before = TestDatabase.dsl().fetchCount(TestDatabase.dsl().selectFrom("outbox")
            .where("type = ? and (payload -> 'feilnavn' is not null or payload -> 'navnNb' is not null)", EVENT));
        int written = TestDatabase.dsl().fetchCount(TestDatabase.dsl().selectFrom("outbox").where("type = ?", EVENT));

        OutboxFailureRuntime.registered.write(TestDatabase.dsl(), null);

        assertThat(TestDatabase.dsl().fetchCount(TestDatabase.dsl().selectFrom("outbox")
            .where("type = ? and (payload -> 'feilnavn' is not null or payload -> 'navnNb' is not null)", EVENT)))
            .isEqualTo(before);
        assertThat(TestDatabase.dsl().fetchCount(TestDatabase.dsl().selectFrom("outbox").where("type = ?", EVENT)))
            .as("the message is written all the same")
            .isEqualTo(written + 1);
    }
}

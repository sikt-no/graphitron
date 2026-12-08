package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.rewrite.model.LoaderRegistration;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The one guard of {@link DataLoaderFetcherEmitter#build} nothing else pins: a synchronous throw out
 * of the key extraction is caught and routed rather than escaping {@code DataFetcher.get()}
 * unredacted. The rest of the method runs at the execution tier. This reads the rendered method,
 * which the testing page bans, and stays only until an execution-tier case throws out of a key
 * extraction and sees the error routed.
 */
@UnitTier
class DataLoaderFetcherEmitterTest {

    private static final ClassName RECORD = ClassName.get("org.jooq", "Record");
    private static final ClassName LIST   = ClassName.get("java.util", "List");
    private static final ClassName CF     = ClassName.get("java.util.concurrent", "CompletableFuture");
    private static final ClassName DFR    = ClassName.get("graphql.execution", "DataFetcherResult");
    private static final ClassName ROUTER = ClassName.get("com.example.schema", "ErrorRouter");

    private static final TypeName KEY              = ClassName.bestGuess("java.lang.Integer");
    private static final TypeName LIST_OF_RECORD   = ParameterizedTypeName.get(LIST, RECORD);
    private static final TypeName ASYNC_RESULT     = ParameterizedTypeName.get(
        CF, ParameterizedTypeName.get(DFR, LIST_OF_RECORD));

    private static final CodeBlock LAMBDA   = CodeBlock.of("(keys, batchEnv) -> { /* lambda */ }");
    private static final CodeBlock KEY_EXTRACTION = CodeBlock.builder()
        .addStatement("$T key = ((org.jooq.Record) env.getSource()).get($S)", Integer.class, "language_id")
        .build();
    private static final CodeBlock TRIVIAL_TAIL = CodeBlock.of(".thenApply(java.util.function.Function.identity())");
    private static final CodeBlock LOADER_NAME = CodeBlock.builder()
        .addStatement("$T name = $T.join($S, env.getExecutionStepInfo().getPath().getKeysOnly()) + $S",
            String.class, String.class, "/", "@Film")
        .build();
    private static final CodeBlock CATCH_BODY = CodeBlock.of("return $T.completedFuture(null);\n", CF);

    @Test
    void keyExtractionAndDispatch_areWrappedInTryCatchRoutingSyncCatchBody() {
        // A synchronous throw out of the key extraction (before dispatch) must be
        // caught and routed, not escape DataFetcher.get() unredacted. The guard wraps the
        // extraction + dispatch + async tail; the caller-supplied catch body is the arm.
        var reg = new LoaderRegistration(
            true, LoaderRegistration.Container.POSITIONAL_LIST, LoaderRegistration.Dispatch.LOAD_ONE);

        MethodSpec spec = DataLoaderFetcherEmitter.build(
            "films",
            KEY, LIST_OF_RECORD, ASYNC_RESULT,
            reg,
            LAMBDA, CodeBlock.of(""), KEY_EXTRACTION, TRIVIAL_TAIL, CATCH_BODY, LOADER_NAME, ROUTER);

        String src = spec.toString();
        // Loader registration is outside the guard; the key extraction is inside it.
        int registration = src.indexOf("computeIfAbsent");
        int tryStart = src.indexOf("try {");
        int extraction = src.indexOf("key = ((org.jooq.Record) env.getSource())");
        int catchArm = src.indexOf("catch (java.lang.Throwable e)");
        assertThat(tryStart).isGreaterThan(registration);
        assertThat(extraction).isGreaterThan(tryStart);
        assertThat(catchArm).isGreaterThan(extraction);
        assertThat(src).contains("return java.util.concurrent.CompletableFuture.completedFuture(null);");
    }
}

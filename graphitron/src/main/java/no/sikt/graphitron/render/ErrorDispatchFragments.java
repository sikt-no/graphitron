package no.sikt.graphitron.render;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

/**
 * The {@code catch} arm of a synchronous fetcher entry point: how a throw reaches the generated
 * error router, and what the router is asked to do with it.
 *
 * <p>The primitives ({@link #redact}, {@link #redactArm}) take the generated classes they
 * name.
 */
public final class ErrorDispatchFragments {

    private ErrorDispatchFragments() {}

    /** The {@code Outcome} unit's success arm. */
    private static final String SUCCESS_CLASS = "Success";

    /** {@code Outcome<X>}: the value type an entry point on the {@code Outcome} transport declares. */
    public static TypeName outcomeType(ClassName outcome, TypeName valueType) {
        return ParameterizedTypeName.get(outcome, FetcherResult.boxed(valueType));
    }

    /**
     * The success return on the {@code Outcome} transport: the local wrapped in
     * {@code Outcome.Success}. {@code declaredType} is {@link #outcomeType}'s answer.
     */
    public static CodeBlock outcomeSuccessReturn(ClassName outcome, TypeName declaredType,
            String payloadLocal, ConnectionKeyHandDown handDown) {
        return FetcherResult.outcomeSuccess(declaredType, outcome.nestedClass(SUCCESS_CLASS),
            payloadLocal, handDown);
    }

    /**
     * The privacy disposition, as a bare expression over the named throwable local:
     * {@code ErrorRouter.surfaceClientErrorOrRedact(<var>, env)}. A client exception surfaces its
     * own message; every other throwable redacts to a correlation id. It is the whole arm on a
     * fetcher without a channel and the unmatched tail of a channel's claim. Shared by the
     * synchronous catch arms and the asynchronous {@code .exceptionally} tails, which is why it
     * is an expression rather than a statement.
     */
    public static CodeBlock redact(ClassName errorRouterClass, String throwableVar) {
        return CodeBlock.of("$T.surfaceClientErrorOrRedact($L, env)", errorRouterClass, throwableVar);
    }

    /** {@link #redact} as the arm's whole {@code return} statement. */
    public static CodeBlock redactArm(ClassName errorRouterClass, String throwableVar) {
        return CodeBlock.of("return $L;\n", redact(errorRouterClass, throwableVar));
    }
}

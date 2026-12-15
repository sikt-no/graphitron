package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The one renderer of a transaction graphitron's own fetcher opens. Every generated transaction goes
 * through here, which renders the emitted {@code GraphitronTransactionProvider}'s {@code inTransaction}:
 * inside a transaction already open on the owned path the write runs in it and takes no savepoint, and
 * otherwise it opens one. A mutation field's write goes through {@link #committedWrite}, which renders
 * the whole transaction, head, body and tail, the tail committing the field's write as soon as it is
 * done ({@code OwnedConnections.commitWrite}), so the field's reads run after the commit in a fresh
 * transaction. A transaction that is no field's write, the failure messages written after a rollback
 * or a service's success messages written after it returned, opens through {@link #transactionResult}.
 * A write emitter added later gets both by calling this rather than by remembering them.
 * {@code OwnedScopeSeamGuardTest} fails the build when an emitter renders a transaction any other way.
 */
public final class OwnedScope {

    private static final String PROVIDER_CLASS_NAME = "GraphitronTransactionProvider";

    private OwnedScope() {}

    /** The emitted provider, which lives beside the runtime in {@code <outputPackage>.schema}. */
    public static ClassName provider(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", PROVIDER_CLASS_NAME);
    }

    /**
     * The provider's nested interface a step run as each outermost transaction opens and closes is,
     * {@code void outermostBegun(DSLContext tx)} and {@code void outermostClosed(boolean committed)}:
     * how a service-controlled field's fetcher writes its {@code @outbox} begin message first in each
     * transaction its service opens.
     */
    public static ClassName outermostStep(ClassName provider) {
        return provider.nestedClass(OUTERMOST_STEP_INTERFACE_NAME);
    }

    /** The simple name of {@link #outermostStep}, which the provider's generator declares it under. */
    public static final String OUTERMOST_STEP_INTERFACE_NAME = "OutermostStep";

    /** The emitted connection carrier, beside the provider in {@code <outputPackage>.schema}. */
    public static ClassName ownedConnections(ClassName provider) {
        return provider.peerClass(OWNED_CONNECTIONS_CLASS_NAME);
    }

    private static final String OWNED_CONNECTIONS_CLASS_NAME = "OwnedConnections";

    /**
     * A mutation field's write, the whole transaction:
     * {@code OwnedConnections.commitWrite(env, <Provider>.inTransaction(dsl, tx -> <body>))}, evaluating to
     * what {@code body} produced once the field's write has committed. Rendered where the fetcher's
     * {@code DataFetchingEnvironment} is in scope as {@code env}.
     *
     * @param provider the emitted provider, from {@link #provider}
     * @param dsl      the name of the {@code DSLContext} local the transaction is opened on
     * @param body     the lambda's body: an expression on {@code tx}, or a block
     */
    public static CodeBlock committedWrite(ClassName provider, String dsl, CodeBlock body) {
        return CodeBlock.builder().add(committedWriteHead(provider, dsl)).add(body).add(COMMITTED_WRITE_TAIL).build();
    }

    /**
     * The head of {@link #committedWrite}, for a caller rendering the body between it and
     * {@link #COMMITTED_WRITE_TAIL} as part of a longer statement.
     */
    public static CodeBlock committedWriteHead(ClassName provider, String dsl) {
        return CodeBlock.of("$T.commitWrite(env, $L", ownedConnections(provider), transactionResult(provider, dsl));
    }

    /**
     * A mutation field's write that runs in the field's transaction as it is, a service's call:
     * {@code OwnedConnections.commitWrite(env, <call>)}, evaluating to what the call answered once the
     * field's write has committed. Rendered where the fetcher's environment is in scope as {@code env}.
     *
     * @param ownedConnections the emitted connection carrier, from {@link #ownedConnections}
     * @param call             the call
     */
    public static CodeBlock committedCall(ClassName ownedConnections, CodeBlock call) {
        return CodeBlock.of("$T.commitWrite(env, $L)", ownedConnections, call);
    }

    /** What closes {@link #committedWriteHead}. */
    public static final String COMMITTED_WRITE_TAIL = "))";

    /**
     * The head of a transaction graphitron opens that is no field's write: {@code <Provider>.inTransaction(dsl, tx -> }.
     * The caller appends the lambda body and the closing parenthesis.
     *
     * @param provider the emitted provider, from {@link #provider}
     * @param dsl      the name of the {@code DSLContext} local the transaction is opened on
     */
    public static CodeBlock transactionResult(ClassName provider, String dsl) {
        return CodeBlock.of("$T.inTransaction($L, tx -> ", provider, dsl);
    }
}

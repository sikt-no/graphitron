package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The one renderer of a transaction graphitron's own fetcher opens. Every generated transaction goes
 * through {@link #transactionResult}, which renders the emitted {@code GraphitronTransactionProvider}'s
 * {@code inTransaction}: inside a transaction already open on the owned path the write runs in it and
 * takes no savepoint, and otherwise it opens one. A write emitter added later gets that by calling
 * this rather than by remembering it. {@code OwnedScopeSeamGuardTest} fails the build when an emitter
 * renders a transaction any other way.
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

    /**
     * The head of graphitron's own transaction: {@code <Provider>.inTransaction(dsl, tx -> }.
     * The caller appends the lambda body and the closing parenthesis.
     *
     * @param provider the emitted provider, from {@link #provider}
     * @param dsl      the name of the {@code DSLContext} local the transaction is opened on
     */
    public static CodeBlock transactionResult(ClassName provider, String dsl) {
        return CodeBlock.of("$T.inTransaction($L, tx -> ", provider, dsl);
    }
}

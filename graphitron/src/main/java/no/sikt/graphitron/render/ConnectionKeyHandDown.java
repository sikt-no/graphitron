package no.sikt.graphitron.render;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * The connection key a fetcher's success envelope hands down its subtree: {@code .localContext(<key>)}
 * when the fetcher read on a connection its subtree's inherited acquisitions must take again, nothing
 * otherwise.
 *
 * <p>graphql-java gives each field one per-subtree value slot, {@code localContext}, and in generated
 * code that slot carries a generated {@code ConnectionKey}, optionally carried with the voucher its
 * entity was handed ({@code ConnectionKey.Carried}, in a build that accepts vouchers), and nothing else;
 * errors travel on the payload's {@code Outcome}. Every reader unwraps the slot through the key's one
 * read ({@code ConnectionKey.keyIn}), so a carried key is never invisible to one. This type is how the invariant reaches the emitters: the success envelope
 * ({@link FetcherResult#success}) and every helper threading toward it take a hand-down rather than a
 * free builder tail, and the one keyed factory builds the {@code ConnectionKey} itself, so neither a
 * non-routing writer nor a routing one can put anything else in the slot. The factories are public
 * because the resolvers that mint a keyed hand-down live on both sides of the render boundary; that
 * only routing code calls {@link #divined} is held by the generator test tier's {@code localContext}
 * ownership guard, which also keeps the slot's literal out of every other generator source.
 */
public final class ConnectionKeyHandDown {

    private static final ConnectionKeyHandDown NONE = new ConnectionKeyHandDown(CodeBlock.of(""));

    private final CodeBlock builderTail;

    private ConnectionKeyHandDown(CodeBlock builderTail) {
        this.builderTail = builderTail;
    }

    /** Nothing rides down: the single-tenant form, and every routed site that divined no key. */
    public static ConnectionKeyHandDown none() {
        return NONE;
    }

    /**
     * Hands down the connection key of the tenant held in {@code tenantKeyLocal}.
     *
     * @param tenantKeyLocal the local holding the divined tenant
     * @param connectionKey the build's generated {@code ConnectionKey}
     */
    public static ConnectionKeyHandDown divined(String tenantKeyLocal, ClassName connectionKey) {
        return new ConnectionKeyHandDown(CodeBlock.of(".localContext($T.forTenant($L))", connectionKey, tenantKeyLocal));
    }

    /**
     * Hands down the connection key a fetcher built and acquired by, held in {@code keyLocal}: the whole
     * key, every part of it, rather than one part to build it from again.
     *
     * @param keyLocal the local holding the built {@code ConnectionKey}
     */
    public static ConnectionKeyHandDown ofKey(String keyLocal) {
        return new ConnectionKeyHandDown(CodeBlock.of(".localContext($L)", keyLocal));
    }

    /**
     * Hands down the connection key held in {@code keyLocal} carried with the voucher held in
     * {@code voucherLocal}: the entity dispatch's slot for an entity a field of which the voucher routes,
     * so that field can read the voucher back, while every other reader reads the key.
     *
     * @param keyLocal the local holding the built {@code ConnectionKey}
     * @param voucherLocal the local holding the representation's voucher as received, possibly null
     * @param connectionKey the build's generated {@code ConnectionKey}
     */
    public static ConnectionKeyHandDown ofKeyCarrying(String keyLocal, String voucherLocal, ClassName connectionKey) {
        return new ConnectionKeyHandDown(CodeBlock.of(".localContext(new $T($L, $L))",
            connectionKey.nestedClass(no.sikt.graphitron.emit.ConnectionKeyShape.CARRIED_CLASS_NAME), keyLocal, voucherLocal));
    }

    /**
     * Hands down the vouched key a field the voucher routes read on: the key of the vouched-for set its
     * parent's value joined, which its batch closed before reading, so its rows' subtree reads on the
     * same key whatever set the operation has started since.
     *
     * @param vouchedSetLocal the local holding the carrier's {@code VouchedSet} the fetcher took
     */
    public static ConnectionKeyHandDown ofVouchedSet(String vouchedSetLocal) {
        return new ConnectionKeyHandDown(CodeBlock.of(".localContext($L.key())", vouchedSetLocal));
    }

    /** The {@code DataFetcherResult} builder call this hand-down appends; empty for {@link #none()}. */
    public CodeBlock builderTail() {
        return builderTail;
    }
}

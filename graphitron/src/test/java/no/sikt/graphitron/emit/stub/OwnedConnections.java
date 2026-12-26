package no.sikt.graphitron.emit.stub;

import graphql.schema.DataFetchingEnvironment;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;

/**
 * The connection carrier a routed child frame calls into, standing in for the generated one: the tenant
 * a parent's column names, the loader name carrying it or the vouched-for set, and a context per key
 * that holds the key, so the body reading it says which connection its batch ran on.
 */
public final class OwnedConnections {

    private OwnedConnections() {}

    /** The key a context was opened on, under this name in its data. */
    public static final String KEY = "connectionKey";

    /**
     * The tenant a non-null column names. A stand-in: the tens of a film id, so films 11 and 12 share a
     * tenant and film 21 has its own.
     */
    public static Integer divinedTenant(Integer value) {
        return value / 10;
    }

    /** {@link #divinedTenant}, where a null column names no tenant. */
    public static Integer namedTenant(Integer value) {
        return value == null ? null : divinedTenant(value);
    }

    public static String tenantLoaderName(DataFetchingEnvironment env, String declaringType, Object tenant) {
        return String.join("/", env.getExecutionStepInfo().getPath().getKeysOnly()) + "@" + declaringType
            + " tenant:" + tenant;
    }

    public static String vouchedLoaderName(DataFetchingEnvironment env, String declaringType, VouchedSet set) {
        return String.join("/", env.getExecutionStepInfo().getPath().getKeysOnly()) + "@" + declaringType
            + " vouched:" + set.index();
    }

    public static String handedDownLoaderName(DataFetchingEnvironment env, String declaringType) {
        return String.join("/", env.getExecutionStepInfo().getPath().getKeysOnly()) + "@" + declaringType
            + " handed down";
    }

    /** The context on the key the parent's producer handed down: here one holding a key saying so. */
    public static DSLContext dslHandedDown(DataFetchingEnvironment env) {
        return dslFor(env, new ConnectionKey("handed down"));
    }

    /** The voucher the parent was handed: here its local context. */
    public static Object voucherHandedDown(DataFetchingEnvironment env) {
        return env.getLocalContext();
    }

    public static DSLContext dslFor(DataFetchingEnvironment env, ConnectionKey key) {
        DSLContext dsl = DSL.using(SQLDialect.DEFAULT);
        dsl.data(KEY, key);
        return dsl;
    }

    public static OwnedConnections of(DataFetchingEnvironment env) {
        return new OwnedConnections();
    }

    /** The key of the set the fetch's voucher joined. */
    public ConnectionKey closeVouchedAdmittedBy(DataFetchingEnvironment env) {
        return EntityFetcherDispatch.admitFilmVoucher(env, voucherHandedDown(env)).key();
    }

    /** The vouched-for set a voucher joined, by its index. */
    public record VouchedSet(int index) {
        public ConnectionKey key() {
            return new ConnectionKey("vouched " + index);
        }
    }
}

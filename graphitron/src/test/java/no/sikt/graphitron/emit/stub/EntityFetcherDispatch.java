package no.sikt.graphitron.emit.stub;

import graphql.schema.DataFetchingEnvironment;

/** The entity dispatch admitting a voucher into a vouched-for set: here the set is the voucher's length. */
public final class EntityFetcherDispatch {

    private EntityFetcherDispatch() {}

    public static OwnedConnections.VouchedSet admitFilmVoucher(DataFetchingEnvironment env, Object voucher) {
        return new OwnedConnections.VouchedSet(voucher.toString().length());
    }
}

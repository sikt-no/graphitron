package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION_PART;

/**
 * The fields whose connection is keyed by the voucher their parent entity was handed, by schema
 * coordinate ({@code Type.field}): the producers the store routes ({@code ROUTED}) by a
 * {@code VOUCHED_FOR} part. The store is the one decider of which fields read with a voucher's access;
 * the walk splits each such field and the emitters key its connection by the vouched-for values its
 * parents present, reading this rather than the guard or the directive.
 */
public final class VoucherRouteQuery {

    private VoucherRouteQuery() {}

    /** The graph's fields routed by their parent entity's voucher, by coordinate. */
    public static Set<String> read(StoreHandle store) {
        var o = GRAPHITRON_OCCURRENCE;
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var p = GRAPHITRON_OCCURRENCE_CONNECTION_PART;
        return Set.copyOf(store.dsl().selectDistinct(o.ELEMENT_COORDINATE)
            .from(c)
            .join(p).on(p.GRAPH_NAME.eq(c.GRAPH_NAME), p.COORDINATE.eq(c.COORDINATE), p.OUTCOME.eq(c.OUTCOME))
            .join(o).on(o.GRAPH_NAME.eq(c.GRAPH_NAME), o.COORDINATE.eq(c.COORDINATE))
            .where(c.GRAPH_NAME.eq(store.graphName()), c.OUTCOME.eq("ROUTED"), p.PART.eq("VOUCHED_FOR"))
            .fetch(o.ELEMENT_COORDINATE));
    }
}

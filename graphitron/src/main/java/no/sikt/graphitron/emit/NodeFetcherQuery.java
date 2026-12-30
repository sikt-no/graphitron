package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_OVER_TABLE;

/**
 * Whether the graph has the node fetcher, {@code QueryNodeFetcher}: exactly where
 * {@code graphitron_node} states a resolvable node and {@code graphitron_node_over_table} states it
 * over a table, every such node being served by its id. The fetcher's writer asks it; a reader that
 * needs the same answer asks its own query.
 */
public final class NodeFetcherQuery {

    private NodeFetcherQuery() {}

    /** Whether the store states a resolvable node over a table. */
    public static boolean serves(StoreHandle store) {
        var n = GRAPHITRON_NODE;
        var t = GRAPHITRON_NODE_OVER_TABLE;
        return store.dsl().fetchExists(store.dsl().selectOne().from(n)
            .join(t).on(t.GRAPH_NAME.eq(n.GRAPH_NAME), t.TYPE_NAME.eq(n.TYPE_NAME))
            .where(n.GRAPH_NAME.eq(store.graphName()), n.RESOLVABLE.isTrue()));
    }
}

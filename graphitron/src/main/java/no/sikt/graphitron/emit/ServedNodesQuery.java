package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_SERVED_BY_ID;

/**
 * The node types {@code Query.node} serves by their id, as {@code graphitron_node_served_by_id} states
 * them: the walk's tenant fold decides how the node lookup enters each of these, and no other.
 */
public final class ServedNodesQuery {

    private ServedNodesQuery() {}

    /** The graph's node types served by id. */
    public static Set<String> read(StoreHandle store) {
        var s = GRAPHITRON_NODE_SERVED_BY_ID;
        return Set.copyOf(store.dsl().select(s.TYPE_NAME)
            .from(s)
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .fetch(s.TYPE_NAME));
    }
}

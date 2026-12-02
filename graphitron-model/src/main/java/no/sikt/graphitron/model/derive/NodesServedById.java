package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_SERVED_BY_ID;
import static org.jooq.impl.DSL.noCondition;

/**
 * The nodes this subgraph fetches by their id: writes {@code graphitron_node_served_by_id} from the
 * rule beside it, staged. A served node whose key does not carry its table's tenant column is
 * no refusal: its decoded id names no tenant, and the connection key carries none. A node is served by id when it is resolvable and its own
 * {@code id} binds the node id at its table, which {@link OccurrenceBindings} states; a stub another
 * subgraph owns, and a node whose {@code id} carries {@code @field}, are not.
 *
 * <p>Runs as a stage of the graphitron gatherer after the stage writing the occurrence bindings it
 * reads. The node lookup and the entity dispatch both read the relation, so neither states the
 * predicate itself.
 */
public final class NodesServedById {

    private NodesServedById() {}

    /** Stages the graph's nodes served by id. */
    public static void derive(DSLContext dsl, String graph) {
        var t = GRAPHITRON_NODE_SERVED_BY_ID;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.TYPE_NAME),
            List.of(t.GRAPH_NAME, t.TYPE_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            noCondition(), "graphitron", "nodes-served-by-id", "graphitron_node_served_by_id_rule", graph);
    }
}

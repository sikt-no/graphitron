package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_SERVED_BY_ID;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * The nodes this subgraph fetches by their id: writes {@code graphitron_node_served_by_id} from the
 * rule beside it, marked and swept, and refuses a served node over a tenant-scoped table whose node id
 * key does not carry the tenant column, since a decoded id would name no tenant to fetch from. A node is served by id when it is resolvable and its own
 * {@code id} binds the node id at its table, which {@link OccurrenceBindings} states; a stub another
 * subgraph owns, and a node whose {@code id} carries {@code @field}, are not.
 *
 * <p>Runs as a stage of the graphitron gatherer after the stage writing the occurrence bindings it
 * reads. The node lookup and the entity dispatch both read the relation, so neither states the
 * predicate itself.
 */
public final class NodesServedById {

    private NodesServedById() {}

    /** Writes the graph's nodes served by id, sweeps the rest, and raises the stage's defect. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_NODE_SERVED_BY_ID;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.TYPE_NAME),
            List.of(t.GRAPH_NAME, t.TYPE_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME,
                t.TOUCHED_AT),
            "graphitron", "nodes-served-by-id", "graphitron_node_served_by_id_rule", graph, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.NODES_SERVED_BY_ID);
    }
}

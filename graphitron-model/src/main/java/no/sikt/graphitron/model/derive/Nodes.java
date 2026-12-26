package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_node}: which of a graph's types are nodes,
 * from every source that can make one, and the wire type id each answers to.
 *
 * <p>Two sources and one precondition. A type is a node because it carries {@code @node}, or
 * because it implements the Relay {@code Node} interface over a table whose generated class
 * publishes node metadata the catalog could use. Either way it must be table bound
 * first: {@code @node} only takes effect on a type that also carries {@code @table}, so both arms
 * read {@code graphitron_tabletype} and a {@code @node} on an unbound type stays in
 * {@code graphql_directive_application} and does not reach here. Which types those are is the anti-join between
 * the two, and that is where an author is told.
 *
 * <p>The type id is resolved rather than carried as written, in three tiers tried in order: what the
 * author declared, what the backing class publishes, and the type's own name. The last always
 * answers, so the column is never null and no reader needs a fallback. Which tier answered rides
 * along, because a diagnostic about colliding ids has to say where each came from.
 *
 * <p>A {@code @node(resolvable: false)} stub is a node like any other here, its id resolved on the
 * same tiers, and carries {@code resolvable} false so the readers that fetch by id pass it by.
 *
 * <p>The id and the key columns are independent axes and are resolved separately for that reason.
 * An author may declare the id and leave the columns to the catalog, or the reverse, so a single
 * declared-versus-inferred flag over the node would be wrong and neither relation carries one. The
 * columns are {@link NodeKeyColumns}, which runs after this and keys into what it writes.
 *
 * <p>Runs as a stage of the graphitron gatherer, after the table binding it depends on: the catalog
 * crawler is a declared dependency and has flushed, the {@code @node} decode is the gatherer's own,
 * and the binding is the stage before. Stated here rather than inside the gatherer so the seeding
 * harness makes the same call.
 *
 * <p>The rule is {@code nodes/graphitron_node_rule.sql}; this class stages it.
 */
public final class Nodes {

    private Nodes() {}

    /** Stages the graph's nodes; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var node = GRAPHITRON_NODE;
        var key = node.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(node.GRAPH_NAME, node.TYPE_NAME, node.TYPE_ID, node.TYPE_ID_ORIGIN,
            node.RESOLVABLE);
        RuleText.stage(dsl, node, key, columns, noCondition(), "graphitron", "nodes", "graphitron_node_rule",
            graphName);
    }
}

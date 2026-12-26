package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_CONSTRUCTED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_OVER_TABLE;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_node}: which of a graph's types are nodes,
 * from every source that can make one, and the wire type id each answers to.
 *
 * <p>A type is a node because it carries {@code @node}, or because it implements the Relay
 * {@code Node} interface over a table whose generated class publishes node metadata the catalog
 * could use, and it needs a backing: a table it is bound to, or a {@code @construct} that builds its
 * value. A table-bound node is {@code nodes/graphitron_node_rule.sql}'s, reading
 * {@code graphitron_tabletype}; a type carrying {@code @node} and no {@code @table} that a construct
 * returns is {@code nodes/graphitron_node_constructed_rule.sql}'s, reading
 * {@code graphitron_constructed_type}, which this stage states first from captured rows. A
 * {@code @node} on a type with neither stays in {@code graphql_directive_application} and does not
 * reach here; the anti-join between the two is where an author is told. Each backing has a subtype,
 * {@code graphitron_node_over_table} and {@code graphitron_node_constructed}, carrying the reference
 * its source needs, projected from the staged nodes.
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
 * <p>The rules are files under {@code nodes/}; this class stages them.
 */
public final class Nodes {

    private Nodes() {}

    /** Stages the graph's constructed types, then its nodes and their backings; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        var ct = GRAPHITRON_CONSTRUCTED_TYPE;
        var ctKey = ct.getPrimaryKey().getFields();
        RuleText.stage(dsl, ct, ctKey, ctKey, noCondition(), "graphitron", "nodes",
            "graphitron_constructed_type_rule", graphName);
        var node = GRAPHITRON_NODE;
        var key = node.getPrimaryKey().getFields();
        List<Field<?>> columns = List.of(node.GRAPH_NAME, node.TYPE_NAME, node.TYPE_ID, node.TYPE_ID_ORIGIN,
            node.RESOLVABLE, node.BACKING);
        RuleText.fill(dsl, node, key, columns, "graphitron", "nodes",
            List.of("graphitron_node_rule", "graphitron_node_constructed_rule"),
            List.of(new Object[] {graphName}, new Object[] {graphName}));
        var table = GRAPHITRON_NODE_OVER_TABLE;
        var tableKey = table.getPrimaryKey().getFields();
        List<Field<?>> tableColumns = List.of(table.GRAPH_NAME, table.TYPE_NAME, table.BACKING);
        RuleText.fill(dsl, table, tableKey, tableColumns, dsl
            .select(at(node.GRAPH_NAME), at(node.TYPE_NAME), at(node.BACKING))
            .from(RuleText.staged(node).as("s"))
            .where(field(name("s", node.BACKING.getName()), String.class).eq("TABLE")));
        var built = GRAPHITRON_NODE_CONSTRUCTED;
        var builtKey = built.getPrimaryKey().getFields();
        List<Field<?>> builtColumns = List.of(built.GRAPH_NAME, built.TYPE_NAME, built.BACKING);
        RuleText.fill(dsl, built, builtKey, builtColumns, dsl
            .select(at(node.GRAPH_NAME), at(node.TYPE_NAME), at(node.BACKING))
            .from(RuleText.staged(node).as("s"))
            .where(field(name("s", node.BACKING.getName()), String.class).eq("CONSTRUCTED")));
        // Pruned leaf to root, merged root to leaf. A node whose backing changed is deleted and
        // inserted again, the identity holding the backing, its subtype row with it.
        List<Field<?>> identity = List.of(node.GRAPH_NAME, node.TYPE_NAME, node.BACKING);
        RuleText.prune(dsl, built, builtKey, noCondition(), graphName);
        RuleText.prune(dsl, table, tableKey, noCondition(), graphName);
        RuleText.prune(dsl, node, identity, noCondition(), graphName);
        RuleText.merge(dsl, node, key, identity, columns, graphName);
        RuleText.merge(dsl, table, tableKey, tableKey, tableColumns, graphName);
        RuleText.merge(dsl, built, builtKey, builtKey, builtColumns, graphName);
    }

    private static Field<?> at(Field<?> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}

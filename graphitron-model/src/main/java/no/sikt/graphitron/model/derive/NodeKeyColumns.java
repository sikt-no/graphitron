package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_WRITTEN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_WRITTEN_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_IS_PRIMARY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEY_TIER;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;


/**
 * The capture-cadence writer of {@code graphitron_node_keycolumn}: which catalog columns carry a
 * node type's identity, in the order an id is built from them.
 *
 * <p>Three populations answer and they are tried in a fixed order: the columns an author pinned on
 * {@code @node(keyColumns:)}, the ones the bound table's generated class publishes, and the bound
 * table's own primary key. Only one answers for a given type. The order is the author's contract
 * first, because a pinned key is a published wire format that whatever the generator emits does not
 * move, and the catalog's own key last, because it is the default rather than a statement anyone
 * made.
 *
 * <p>A tier that applies and fails to resolve yields nothing rather than falling through, which is
 * the one rule here worth stating twice. An author who pinned columns and misspelled one has made
 * an error, and quietly encoding ids against the primary key instead would publish a wire format
 * they never asked for and would do it silently. The written entries are stated first,
 * {@code graphitron_node_key_written}, with the column each one over a table resolves to,
 * {@code graphitron_node_key_written_column}; an entry with none is where that author is told,
 * {@code NODE_KEY_COLUMN_UNRESOLVED}. The same all-or-nothing
 * applies within a tier: a key list with a hole would decode values into the wrong positions, so a
 * single unresolved position drops the whole tuple.
 *
 * <p>Both of the first two tiers carry authored spellings meeting a catalog name, so both fold to
 * resolve, against the column's SQL name and against its generated field name alike. The third
 * needs no fold, reading catalog rows on both sides.
 *
 * <p>A node a {@code @construct} builds has no table: its key is the slots its
 * {@code @node(keyColumns:)} names, {@code graphitron_node_key_slot}, as written. Both are subtypes of
 * {@code graphitron_node_key}, the key's positions whatever backs the node, projected from them.
 *
 * <p>Which tier answers is decided once, first, in {@code graphitron_node_key_tier}, and each tier's
 * rule joins the verdict naming it rather than restating the tiers before it.
 *
 * <p>Then, from the key columns just written, {@code graphitron_node_key_is_primary}: the nodes whose
 * key is exactly their table's primary key, from its own rule; and last the stage's defects, a pinned
 * key the table's class publishes otherwise under the same type id.
 *
 * <p>Runs as a stage of the graphitron gatherer after {@link Nodes}, whose rows every tier here
 * stands on. Stated here rather than inside the gatherer so the seeding harness makes the same call.
 */
public final class NodeKeyColumns {

    private NodeKeyColumns() {}

    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME,
        GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME, GRAPHITRON_NODE_KEYCOLUMN.POSITION,
        GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_ORIGIN,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME, GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME, GRAPHITRON_NODE_KEYCOLUMN.SOURCE);

    /**
     * The key and the column a position names, which a node id's key column holds it to: a position
     * whose column changed is deleted, what hangs off it with it, and inserted again.
     */
    private static final List<Field<?>> IDENTITY = List.of(GRAPHITRON_NODE_KEYCOLUMN.GRAPH_NAME,
        GRAPHITRON_NODE_KEYCOLUMN.TYPE_NAME, GRAPHITRON_NODE_KEYCOLUMN.POSITION,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_SOURCE_NAME, GRAPHITRON_NODE_KEYCOLUMN.TABLE_SCHEMA,
        GRAPHITRON_NODE_KEYCOLUMN.TABLE_NAME, GRAPHITRON_NODE_KEYCOLUMN.COLUMN_NAME);

    /**
     * Stages which tier answers each node, then the graph's node key columns, one rule per tier, each
     * joining the verdict naming it, then the nodes keyed by their table's primary key; see the class
     * javadoc.
     */
    public static void derive(DSLContext dsl, String graphName) {
        // The written entries first, then the columns those over a table resolve to: the tier, the
        // pinned rule, the key slots and NODE_KEY_COLUMN_UNRESOLVED all read the one resolution. Each
        // is merged before what reads it, an entry whose backing changed deleted and inserted again,
        // its resolution and slot with it.
        var ke = GRAPHITRON_NODE_KEY_WRITTEN;
        var entryKey = ke.getPrimaryKey().getFields();
        List<Field<?>> entryColumns = List.of(ke.GRAPH_NAME, ke.TYPE_NAME, ke.POSITION, ke.SPELLING, ke.BACKING);
        RuleText.fill(dsl, ke, entryKey, entryColumns, "graphitron", "node-key-columns",
            "graphitron_node_key_written_rule", graphName);
        RuleText.prune(dsl, ke, List.of(ke.GRAPH_NAME, ke.TYPE_NAME, ke.POSITION, ke.BACKING), noCondition(),
            graphName);
        RuleText.merge(dsl, ke, entryKey, List.of(ke.GRAPH_NAME, ke.TYPE_NAME, ke.POSITION, ke.BACKING),
            entryColumns, graphName);
        var ec = GRAPHITRON_NODE_KEY_WRITTEN_COLUMN;
        var resolvedKey = ec.getPrimaryKey().getFields();
        List<Field<?>> resolvedColumns = List.of(ec.GRAPH_NAME, ec.TYPE_NAME, ec.POSITION, ec.BACKING,
            ec.TABLE_SOURCE_NAME, ec.TABLE_SCHEMA, ec.TABLE_NAME, ec.COLUMN_NAME);
        RuleText.stage(dsl, ec, resolvedKey, resolvedColumns, noCondition(), "graphitron", "node-key-columns",
            "graphitron_node_key_written_column_rule", graphName);
        var t = GRAPHITRON_NODE_KEY_TIER;
        var tierKey = t.getPrimaryKey().getFields();
        var tierColumns = List.of(t.GRAPH_NAME, t.TYPE_NAME, t.COLUMN_ORIGIN);
        // The tier is merged before the key columns' rules read it. A tier that changed is deleted
        // rather than updated, the key columns referencing it with it, and inserted again.
        RuleText.fill(dsl, t, tierKey, tierColumns, "graphitron", "node-key-columns",
            "graphitron_node_key_tier_rule", graphName);
        RuleText.prune(dsl, t, tierColumns, noCondition(), graphName);
        RuleText.merge(dsl, t, tierKey, tierColumns, tierColumns, graphName);
        var k = GRAPHITRON_NODE_KEYCOLUMN;
        var key = k.getPrimaryKey().getFields();
        RuleText.fill(dsl, k, key, COLUMNS, "graphitron", "node-key-columns",
            List.of("graphitron_node_keycolumn_pinned_rule", "graphitron_node_keycolumn_published_rule",
                "graphitron_node_keycolumn_primary_key_rule"),
            List.of(new Object[] {graphName}, new Object[] {graphName}, new Object[] {graphName}));
        // A constructed node's key: the slots its keyColumns name.
        var ks = GRAPHITRON_NODE_KEY_SLOT;
        var slotKey = ks.getPrimaryKey().getFields();
        List<Field<?>> slotColumns = List.of(ks.GRAPH_NAME, ks.TYPE_NAME, ks.POSITION, ks.SOURCE);
        RuleText.fill(dsl, ks, slotKey, slotColumns, "graphitron", "node-key-columns",
            "graphitron_node_key_slot_rule", graphName);
        // The key's positions whatever backs the node, a projection of the two staged subtypes.
        var nk = GRAPHITRON_NODE_KEY;
        var nodeKey = nk.getPrimaryKey().getFields();
        List<Field<?>> nodeKeyColumns = List.of(nk.GRAPH_NAME, nk.TYPE_NAME, nk.POSITION, nk.SOURCE);
        List<Field<?>> fromColumns = List.of(at("c", k.GRAPH_NAME), at("c", k.TYPE_NAME), at("c", k.POSITION),
            at("c", k.SOURCE));
        List<Field<?>> fromSlots = List.of(at("s", ks.GRAPH_NAME), at("s", ks.TYPE_NAME), at("s", ks.POSITION),
            at("s", ks.SOURCE));
        RuleText.fill(dsl, nk, nodeKey, nodeKeyColumns, dsl
            .select(fromColumns)
            .from(RuleText.staged(k).as("c"))
            .unionAll(dsl.select(fromSlots).from(RuleText.staged(ks).as("s"))));
        // Pruned leaf to root, merged root to leaf; a position whose source changed is deleted and
        // inserted again, its subtype row with it.
        RuleText.prune(dsl, k, IDENTITY, noCondition(), graphName);
        RuleText.prune(dsl, ks, slotColumns, noCondition(), graphName);
        RuleText.prune(dsl, nk, nodeKeyColumns, noCondition(), graphName);
        RuleText.merge(dsl, nk, nodeKey, nodeKeyColumns, nodeKeyColumns, graphName);
        RuleText.merge(dsl, k, key, IDENTITY, COLUMNS, graphName);
        RuleText.merge(dsl, ks, slotKey, slotColumns, slotColumns, graphName);
        var p = GRAPHITRON_NODE_KEY_IS_PRIMARY;
        RuleText.stage(dsl, p, p.getPrimaryKey().getFields(), List.of(p.GRAPH_NAME, p.TYPE_NAME),
            noCondition(), "graphitron", "node-key-columns", "graphitron_node_key_is_primary_rule",
            graphName);
        EntryDefects.derive(dsl, graphName, EntryDefects.NODE_KEY_COLUMN_PARTS,
            EntryDefects.NODE_KEY_COLUMNS_UNRESOLVED, EntryDefects.NODE_CONSTRUCTED_KEYS, EntryDefects.NODE_KEY_COLUMN_ARRAYS);
    }

    private static Field<?> at(String alias, Field<?> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }
}

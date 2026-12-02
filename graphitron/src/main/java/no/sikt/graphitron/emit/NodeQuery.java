package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.List;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_SERVED_BY_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The node lookup's query: one row per node this subgraph serves by its id, which is what
 * {@code Query.node} and {@code Query.nodes} judge an id against and read its row by. An id whose type
 * id is one of these nodes' is decoded against that node's key; any other type id names nothing this
 * subgraph serves.
 *
 * <p>Driven by {@code graphitron_node_served_by_id}, the relation stating the population, so this query
 * restates no part of it. Each row carries what {@link QueryNodeEmitter} reads the node's row through:
 * the table's generated class, its field in the schema's {@code Tables} class and that class, null
 * where the schema publishes none; the key columns in key order ({@code graphitron_node_keycolumn});
 * and the tenant position, the place among those key columns of the column
 * {@code graphitron_tenant_column} names for the node's table, null where the key leaves it out. Each node
 * is judged through its {@code decode<TypeName>} helper, which {@link NodeIdEncoderQuery} has the
 * encoder emit for every node whose schema publishes a {@code Tables} class.
 */
public final class NodeQuery {

    /**
     * One node served by id.
     *
     * @param typeName       the node type
     * @param typeId         the wire type id its ids carry
     * @param tableClass     the table's generated class
     * @param tableField     the table's field in the schema's {@code Tables} class
     * @param tablesClass    the schema's {@code Tables} class, null where the schema publishes none
     * @param keyColumns     the key columns, in key order
     * @param tenantPosition the tenant column's place among {@code keyColumns}, null where none of them is
     *                       the table's tenant column, either because the table has none or because the
     *                       author keyed the node without it; either way a decoded id names no tenant and
     *                       the node is read on the connection key with no parts
     */
    public record Node(String typeName, String typeId, String tableClass, String tableField, String tablesClass,
                       List<ColumnRef> keyColumns, Integer tenantPosition) {
        public Node {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(typeId, "typeId");
            Objects.requireNonNull(tableClass, "tableClass");
            Objects.requireNonNull(tableField, "tableField");
            keyColumns = List.copyOf(keyColumns);
            if (tenantPosition != null && (tenantPosition < 0 || tenantPosition >= keyColumns.size())) {
                throw new IllegalArgumentException("Node '" + typeName + "' reads its tenant at key position "
                    + tenantPosition + " of " + keyColumns.size());
            }
        }
    }

    /** One key column with whether it is its table's tenant column. */
    private record KeyColumn(ColumnRef column, boolean tenant) {}

    private NodeQuery() {}

    /** The graph's nodes served by id, in type name order. */
    public static List<Node> read(StoreHandle store) {
        var s = GRAPHITRON_NODE_SERVED_BY_ID;
        var n = GRAPHITRON_NODE;
        var t = SQL_TABLE;
        var sc = SQL_SCHEMA;
        var nk = GRAPHITRON_NODE_KEYCOLUMN;
        var c = SQL_COLUMN;
        var tc = GRAPHITRON_TENANT_COLUMN;
        var isTenant = field(exists(selectOne().from(tc)
            .where(tc.GRAPH_NAME.eq(nk.GRAPH_NAME), tc.SOURCE_NAME.eq(nk.TABLE_SOURCE_NAME),
                tc.TABLE_SCHEMA.eq(nk.TABLE_SCHEMA), tc.TABLE_NAME.eq(nk.TABLE_NAME),
                tc.COLUMN_NAME.eq(nk.COLUMN_NAME))));
        var keyColumns = multiset(
            select(nk.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE, isTenant)
                .from(nk)
                .join(c).on(c.SOURCE_NAME.eq(nk.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(nk.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(nk.TABLE_NAME), c.COLUMN_NAME.eq(nk.COLUMN_NAME))
                .where(nk.GRAPH_NAME.eq(s.GRAPH_NAME), nk.TYPE_NAME.eq(s.TYPE_NAME))
                .orderBy(nk.POSITION))
            .convertFrom(r -> r.map(k -> new KeyColumn(new ColumnRef(k.value1(), k.value2(), k.value3(), k.value4()),
                Boolean.TRUE.equals(k.value5()))));
        return store.dsl()
            .select(s.TYPE_NAME, n.TYPE_ID, t.CLASS_FQN, t.JOOQ_NAME, sc.TABLES_CLASS_FQN, keyColumns)
            .from(s)
            .join(n).on(n.GRAPH_NAME.eq(s.GRAPH_NAME), n.TYPE_NAME.eq(s.TYPE_NAME))
            .join(t).on(t.SOURCE_NAME.eq(s.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(s.TABLE_SCHEMA),
                t.TABLE_NAME.eq(s.TABLE_NAME))
            .join(sc).on(sc.SOURCE_NAME.eq(t.SOURCE_NAME), sc.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .orderBy(s.TYPE_NAME)
            .fetch(r -> node(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6()));
    }

    private static Node node(String typeName, String typeId, String tableClass, String tableField,
                             String tablesClass, List<KeyColumn> key) {
        Integer tenantPosition = null;
        for (int i = 0; i < key.size(); i++) {
            if (key.get(i).tenant()) {
                tenantPosition = i;
            }
        }
        return new Node(typeName, typeId, tableClass, tableField, tablesClass,
            key.stream().map(KeyColumn::column).toList(), tenantPosition);
    }
}

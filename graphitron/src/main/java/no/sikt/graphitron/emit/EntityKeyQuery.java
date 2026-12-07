package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Records;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_KEY_FIELD_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_KEYCOLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The entity dispatch's query: each entity a graph resolves by selecting its row from its table, with
 * the key alternatives a representation of it may carry, in the order the dispatch tries them. One row
 * per table-bound object type an entity key states ({@code graphitron_entity_key}), authored or minted,
 * and no other: what is an entity is the entity key facts alone, never which nodes {@code Query.node}
 * serves, the two being resolved apart.
 *
 * <p>The alternatives are the type's {@code @key} applications that bind in full
 * ({@code graphitron_entity_key}) in ordinal order, so the authored keys come first and a minted one
 * after them; a key that does not, which the store refuses where it is resolvable, is one this
 * subgraph never looks a row up by and is no alternative. A key whose fields bind columns of the
 * type's own table ({@code graphitron_key_field_binding}, kind {@code COLUMN}) is {@link Alternative.Direct}, each
 * field's column read off {@code graphitron_occurrence_column}; a key whose one field binds the node's
 * own id ({@code NODE_ID}) is {@link Alternative.NodeId}, decoded with the node's type id and key
 * columns. A voucher is no key: an accepting entity is reached by its keys as any other, and what it
 * accepts is {@link EntityAcceptQuery}'s, attached to the entity. The key federation mints for a
 * resolvable node is no different: it is a key whose field binds as the node's {@code id} does, the node id, or the column where the {@code id} carries
 * {@code @field}. A node id key decodes with the node's type id over its key columns as
 * {@code graphitron_node} states them, whether or not this subgraph serves the node by its id, so a
 * federation stub keyed by an authored resolvable {@code @key(fields: "id")} is resolved here with its own
 * type id. A key the store refuses never reaches here, since a refused graph is not generated.
 *
 * <p>Each alternative carries its {@link Identity}, the {@code @key} application's ordinal or the
 * node id alternative, which an entity has at most one of; a reader pairing a fact with an alternative
 * pairs it by identity, never by place in the list.
 *
 * <p>Rows are in store terms: table and column names as the catalog spells them, and the generated
 * classes the catalog states for the table, its class, its field in the schema's {@code Tables} class
 * and that class, which is null where the schema publishes none.
 */
public final class EntityKeyQuery {

    private EntityKeyQuery() {}

    /** Which alternative of an entity this is: its {@code @key} application's ordinal, or the node id. */
    public sealed interface Identity {
        /** An alternative a key over columns states, by its {@code @key} application's ordinal. */
        record Key(int ordinal) implements Identity {}

        /** The node id alternative, of which an entity has at most one. */
        record NodeId() implements Identity {}
    }

    /** A column of the entity's table, as the catalog spells it. */
    public record Column(String columnName, String javaName, String bindingType, String databaseType) {
        public Column {
            Objects.requireNonNull(columnName, "columnName");
        }
    }

    /** One field of a direct key: the field the representation carries and the column it matches. */
    public record KeyField(String fieldName, Column column) {}

    /** One key alternative of an entity, and whether this subgraph resolves the entity by it. */
    public sealed interface Alternative {
        Identity identity();

        boolean resolvable();

        /** A key whose fields each carry the value of one column of the entity's table. */
        record Direct(int ordinal, List<KeyField> fields, boolean resolvable) implements Alternative {
            public Direct {
                fields = List.copyOf(fields);
            }

            @Override
            public Identity identity() {
                return new Identity.Key(ordinal);
            }
        }

        /** A key whose one field is the node's own id, decoded into the node's key columns. */
        record NodeId(String typeId, List<Column> keyColumns, boolean resolvable) implements Alternative {
            public NodeId {
                keyColumns = List.copyOf(keyColumns);
            }

            @Override
            public Identity identity() {
                return new Identity.NodeId();
            }
        }
    }

    /**
     * One entity: the type, its table and the generated classes that name it, its key alternatives
     * in the order the dispatch tries them, and what it accepts where an {@code @accept} marks it, null
     * otherwise.
     */
    public record Entity(String typeName, String tableSchema, String tableName, String tableClass,
                         String tableField, String tablesClass, List<Alternative> alternatives,
                         EntityAcceptQuery.Accept accepting) {
        public Entity {
            alternatives = List.copyOf(alternatives);
        }

        /** An entity no {@code @accept} marks. */
        public Entity(String typeName, String tableSchema, String tableName, String tableClass,
                      String tableField, String tablesClass, List<Alternative> alternatives) {
            this(typeName, tableSchema, tableName, tableClass, tableField, tablesClass, alternatives, null);
        }

        /** What the entity accepts, where an {@code @accept} marks it. */
        public Optional<EntityAcceptQuery.Accept> accept() {
            return Optional.ofNullable(accepting);
        }

        /** Whether {@code @requiresVoucher} marks the entity, so its row is read with the voucher's access. */
        public boolean typeGuarded() {
            return accepting != null && accepting.typeGuarded();
        }

        /** Whether this subgraph resolves the entity by any of its keys. */
        public boolean resolvable() {
            return alternatives.stream().anyMatch(Alternative::resolvable);
        }
    }

    /** A key field: its name, how it binds, and the column it reads where it binds one. */
    private record RawField(String fieldName, String kind, Column column) {}

    private record RawKey(int ordinal, boolean resolvable, List<RawField> fields) {}

    private record RawNode(String typeId, List<Column> keyColumns) {}

    /** The graph's entities, in type name order. */
    public static List<Entity> read(StoreHandle store) {
        var tt = GRAPHITRON_TABLETYPE;
        var n = GRAPHITRON_NODE;
        var nk = GRAPHITRON_NODE_KEYCOLUMN;
        var ek = GRAPHITRON_ENTITY_KEY;
        var k = GRAPHITRON_KEY_FIELD_BINDING;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var nc = SQL_COLUMN.as("nc");
        var t = SQL_TABLE;
        var sc = SQL_SCHEMA;

        // A key's fields in position order, each COLUMN field with the column it reads.
        var fields = multiset(
            select(k.FIELD_NAME, k.KIND, oc.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(k)
                .leftJoin(oc).on(oc.GRAPH_NAME.eq(k.GRAPH_NAME), oc.COORDINATE.eq(k.COORDINATE),
                    oc.BOUND.eq(k.BOUND))
                .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .where(k.GRAPH_NAME.eq(ek.GRAPH_NAME), k.TYPE_NAME.eq(ek.TYPE_NAME),
                    k.DIRECTIVE_NAME.eq(ek.DIRECTIVE_NAME), k.ORDINAL.eq(ek.ORDINAL))
                .orderBy(k.POSITION))
            .convertFrom(r -> r.map(f -> new RawField(f.value1(), f.value2(),
                f.value3() == null ? null : new Column(f.value3(), f.value4(), f.value5(), f.value6()))));
        // The type's keys that bind in full, each with its resolvable as the store resolves it.
        var keys = multiset(
            select(ek.ORDINAL, ek.RESOLVABLE, fields)
                .from(ek)
                .where(ek.GRAPH_NAME.eq(tt.GRAPH_NAME), ek.TYPE_NAME.eq(tt.TYPE_NAME), ek.BINDS_IN_FULL.isTrue())
                .orderBy(ek.ORDINAL))
            .convertFrom(r -> r.map(Records.mapping(RawKey::new)));
        // The type as a node, with its type id and its key columns in key order.
        var node = multiset(
            select(n.TYPE_ID, multiset(
                    select(nk.COLUMN_NAME, nc.JOOQ_NAME, nc.BINDING_TYPE, nc.DATABASE_TYPE)
                        .from(nk)
                        .join(nc).on(nc.SOURCE_NAME.eq(nk.TABLE_SOURCE_NAME), nc.TABLE_SCHEMA.eq(nk.TABLE_SCHEMA),
                            nc.TABLE_NAME.eq(nk.TABLE_NAME), nc.COLUMN_NAME.eq(nk.COLUMN_NAME))
                        .where(nk.GRAPH_NAME.eq(n.GRAPH_NAME), nk.TYPE_NAME.eq(n.TYPE_NAME))
                        .orderBy(nk.POSITION))
                    .convertFrom(r -> r.map(Records.mapping(Column::new))))
                .from(n)
                .where(n.GRAPH_NAME.eq(tt.GRAPH_NAME), n.TYPE_NAME.eq(tt.TYPE_NAME)))
            .convertFrom(r -> r.map(Records.mapping(RawNode::new)));

        var accepts = EntityAcceptQuery.read(store);
        // An entity is a type an entity key states.
        var stated = GRAPHITRON_ENTITY_KEY.as("stated");
        var out = new ArrayList<Entity>();
        store.dsl()
            .select(tt.TYPE_NAME, tt.TABLE_SCHEMA, tt.TABLE_NAME, t.CLASS_FQN, t.JOOQ_NAME, sc.TABLES_CLASS_FQN,
                node, keys)
            .from(tt)
            .join(t).on(t.SOURCE_NAME.eq(tt.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA),
                t.TABLE_NAME.eq(tt.TABLE_NAME))
            .join(sc).on(sc.SOURCE_NAME.eq(t.SOURCE_NAME), sc.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(tt.GRAPH_NAME.eq(store.graphName()), tt.NAMED_TYPE_KIND.eq("OBJECT"))
            .and(exists(selectOne().from(stated).where(stated.GRAPH_NAME.eq(tt.GRAPH_NAME),
                stated.TYPE_NAME.eq(tt.TYPE_NAME))))
            .orderBy(tt.TYPE_NAME)
            .forEach(r -> out.add(entity(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(),
                r.value7().isEmpty() ? null : r.value7().getFirst(), r.value8(),
                accepts.get(r.value1()))));
        return List.copyOf(out);
    }

    /** The entity a type's keys make, a node id key decoding with the type's node. */
    private static Entity entity(String typeName, String schema, String table,
                                                     String tableClass, String tableField, String tablesClass,
                                                     RawNode node, List<RawKey> keys,
                                                     EntityAcceptQuery.Accept accept) {
        var alternatives = new ArrayList<Alternative>();
        for (var key : keys) {
            boolean nodeId = key.fields().size() == 1 && "NODE_ID".equals(key.fields().getFirst().kind());
            if (nodeId) {
                if (node == null) {
                    throw new IllegalStateException("Entity '" + typeName + "' carries a key over its node id,"
                        + " but graphitron_node states no node for it; the store binds a key field as the node id"
                        + " only for a node, so it should have refused this graph");
                }
                alternatives.add(new Alternative.NodeId(node.typeId(), node.keyColumns(), key.resolvable()));
            } else {
                alternatives.add(new Alternative.Direct(key.ordinal(), key.fields().stream()
                    .map(f -> new KeyField(f.fieldName(), f.column()))
                    .toList(), key.resolvable()));
            }
        }
        return new Entity(typeName, schema, table, tableClass, tableField, tablesClass, alternatives, accept);
    }
}

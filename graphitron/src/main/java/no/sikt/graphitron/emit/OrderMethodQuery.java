package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;

import no.sikt.graphitron.model.tables.GraphitronOrder;
import no.sikt.graphitron.model.tables.GraphitronOrderSortKey;
import no.sikt.graphitron.model.tables.GraphitronOrderSortKeyHop;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_HOP;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

/**
 * {@link OrderMethodEmitter}'s query: every order the store states, read against the table it is read
 * against, with its written keys in order and the row-key columns completing it. Its own reads, shared
 * with no other emitter's query.
 *
 * <p>An order whose keys the store does not state whole, a column no name reaches or a path landing
 * on no column, is refused by its defects and has no method, so it is not here.
 */
public final class OrderMethodQuery {

    private OrderMethodQuery() {}

    /**
     * One order: its kind and name as {@code graphitron_order} keys it, the table it is read against,
     * its written keys, the row-key columns completing it and their direction, and whether a request's
     * {@code direction:} reverses it as a whole: a client's choice whose keys all ascend.
     */
    public record Order(String kind, String choice, TableRef table, List<Key> keys, List<ColumnRef> completion,
                        String completionDirection, boolean requestDirected) {
        public Order {
            keys = List.copyOf(keys);
            completion = List.copyOf(completion);
        }
    }

    /**
     * One written key: the column it sorts by, of the order's table or where its path lands, whether it
     * may be {@code NULL}, a path's always may, its direction, its collation, and the hops of its path,
     * empty for a column of the order's own table.
     */
    public record Key(ColumnRef column, boolean nullable, String direction, String collation, List<Hop> path) {
        public Key {
            path = List.copyOf(path);
        }
    }

    /** One to-one hop of a key's path, from the table it leaves to the one it reaches. */
    public record Hop(TableRef origin, TableRef target, List<Pair> pairs) {
        public Hop {
            pairs = List.copyOf(pairs);
        }
    }

    /** A column of the table a hop leaves, equal to a column of the one it reaches. */
    public record Pair(ColumnRef from, ColumnRef to) {}

    /**
     * Every order of the store's graph, in a stable order: by table, then kind and name. One statement
     * at the grain of {@code graphitron_order}, one row per order and table it is read against, its keys,
     * each key's hops, each hop's column pairs and its completion nested beneath it on their own keys.
     */
    public static List<Order> read(StoreHandle store) {
        var o = GRAPHITRON_ORDER;
        var out = new ArrayList<Order>();
        store.dsl()
            .select(o.ORDER_KIND, o.CHOICE, o.APPLICATION_DIRECTIVE,
                table(o.READ_SOURCE_NAME, o.READ_SCHEMA, o.READ_TABLE, "rt"), keys(o), completion(o))
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()))
            .orderBy(o.READ_SOURCE_NAME, o.READ_SCHEMA, o.READ_TABLE, o.ORDER_KIND, o.CHOICE)
            .forEach(row -> {
                var table = row.value4();
                var stated = row.value5();
                // An order whose every key the store states whole, a column or a path landing on one.
                boolean whole = stated.stream().allMatch(StatedKey::resolved);
                if (!whole || table == null || stated.isEmpty()) {
                    return;
                }
                var written = stated.stream().map(StatedKey::key).toList();
                var completion = row.value6();
                boolean chosen = "order".equals(row.value3()) || "index".equals(row.value3());
                boolean ascending = written.stream().allMatch(key -> "ASC".equals(key.direction()));
                out.add(new Order(row.value1(), row.value2(), table, written,
                    completion.stream().map(Completing::column).toList(),
                    completion.isEmpty() ? null : completion.getLast().direction(), chosen && ascending));
            });
        return out;
    }

    /**
     * One key as the store states it: its kind, direction and collation, the column it reads,
     * {@code null} where no name reaches one, whether that column may be {@code NULL}, and the to-one
     * hops of its path.
     */
    private record StatedKey(String kind, String direction, String collation, ColumnRef column, boolean nullable,
                             List<Hop> hops) {

        /** A column of the order's table, or a path whose hops land on a column. */
        boolean resolved() {
            return column != null && ("COLUMN".equals(kind) || !hops.isEmpty());
        }

        /** The written key; a path key may always be {@code NULL}, a row with no related row sorting on it. */
        Key key() {
            var path = "PATH".equals(kind) ? hops : List.<Hop>of();
            return new Key(column, !path.isEmpty() || nullable, direction, collation, path);
        }
    }

    /** One completing row-key column and its direction. */
    private record Completing(String direction, ColumnRef column) {}

    /** The order's keys in position order, each with the column it reads and its path's hops. */
    private static Field<List<StatedKey>> keys(GraphitronOrder o) {
        var k = GRAPHITRON_ORDER_SORT_KEY;
        var kc = GRAPHITRON_ORDER_SORT_KEY_COLUMN;
        var c = SQL_COLUMN.as("key_column");
        return multiset(
            select(k.KIND, k.DIRECTION, k.COLLATION, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                    c.NULLABLE, hops(k))
                .from(k)
                .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.ORDER_KIND.eq(k.ORDER_KIND), kc.CHOICE.eq(k.CHOICE),
                    kc.READ_SOURCE_NAME.eq(k.READ_SOURCE_NAME), kc.READ_SCHEMA.eq(k.READ_SCHEMA),
                    kc.READ_TABLE.eq(k.READ_TABLE), kc.POSITION.eq(k.POSITION))
                .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .where(k.GRAPH_NAME.eq(o.GRAPH_NAME), k.ORDER_KIND.eq(o.ORDER_KIND), k.CHOICE.eq(o.CHOICE),
                    k.READ_SOURCE_NAME.eq(o.READ_SOURCE_NAME), k.READ_SCHEMA.eq(o.READ_SCHEMA),
                    k.READ_TABLE.eq(o.READ_TABLE))
                .orderBy(k.POSITION))
            .convertFrom(rs -> rs.map(r -> new StatedKey(r.value1(), r.value2(), r.value3(),
                r.value4() == null ? null : new ColumnRef(r.value4(), r.value5(), r.value6(), r.value7()),
                Boolean.TRUE.equals(r.value8()), r.value9())));
    }

    /**
     * A key's to-one hops in hop order, each with the tables it leaves and reaches and the column pairs
     * it joins on, from the side it leaves to the side it reaches.
     */
    private static Field<List<Hop>> hops(GraphitronOrderSortKey k) {
        var h = GRAPHITRON_ORDER_SORT_KEY_HOP;
        return multiset(
            select(h.DIRECTION, table(h.FROM_SOURCE_NAME, h.FROM_SCHEMA, h.FROM_TABLE, "hop_from"),
                    table(h.TO_SOURCE_NAME, h.TO_SCHEMA, h.TO_TABLE, "hop_to"), pairs(h))
                .from(h)
                .where(h.GRAPH_NAME.eq(k.GRAPH_NAME), h.ORDER_KIND.eq(k.ORDER_KIND), h.CHOICE.eq(k.CHOICE),
                    h.READ_SOURCE_NAME.eq(k.READ_SOURCE_NAME), h.READ_SCHEMA.eq(k.READ_SCHEMA),
                    h.READ_TABLE.eq(k.READ_TABLE), h.POSITION.eq(k.POSITION), h.TO_ONE.isTrue())
                .orderBy(h.HOP))
            .convertFrom(rs -> rs.map(r -> {
                boolean forward = "FORWARD".equals(r.value1());
                var pairs = r.value4().stream()
                    .map(pair -> forward ? pair : new Pair(pair.to(), pair.from()))
                    .toList();
                return new Hop(r.value2(), r.value3(), pairs);
            }));
    }

    /**
     * The hop's foreign key's column pairs in key order, each the holding table's column beside the
     * referenced one's.
     */
    private static Field<List<Pair>> pairs(GraphitronOrderSortKeyHop h) {
        var rcc = SQL_REFERENTIAL_CONSTRAINT_COLUMN;
        var hc = SQL_CONSTRAINT_COLUMN.as("hc");
        var rfc = SQL_CONSTRAINT_COLUMN.as("rfc");
        var hcol = SQL_COLUMN.as("hcol");
        var rcol = SQL_COLUMN.as("rcol");
        return multiset(
            select(hcol.COLUMN_NAME, hcol.JOOQ_NAME, hcol.BINDING_TYPE, hcol.DATABASE_TYPE,
                    rcol.COLUMN_NAME, rcol.JOOQ_NAME, rcol.BINDING_TYPE, rcol.DATABASE_TYPE)
                .from(rcc)
                .join(hc).on(hc.SOURCE_NAME.eq(rcc.SOURCE_NAME), hc.TABLE_SCHEMA.eq(rcc.TABLE_SCHEMA),
                    hc.TABLE_NAME.eq(rcc.TABLE_NAME), hc.CONSTRAINT_NAME.eq(rcc.CONSTRAINT_NAME),
                    hc.POSITION.eq(rcc.POSITION))
                .join(rfc).on(rfc.SOURCE_NAME.eq(rcc.REFERENCED_SOURCE_NAME), rfc.TABLE_SCHEMA.eq(rcc.REFERENCED_SCHEMA),
                    rfc.TABLE_NAME.eq(rcc.REFERENCED_TABLE), rfc.CONSTRAINT_NAME.eq(rcc.REFERENCED_CONSTRAINT_NAME),
                    rfc.POSITION.eq(rcc.REFERENCED_POSITION))
                .join(hcol).on(hcol.SOURCE_NAME.eq(hc.SOURCE_NAME), hcol.TABLE_SCHEMA.eq(hc.TABLE_SCHEMA),
                    hcol.TABLE_NAME.eq(hc.TABLE_NAME), hcol.COLUMN_NAME.eq(hc.COLUMN_NAME))
                .join(rcol).on(rcol.SOURCE_NAME.eq(rfc.SOURCE_NAME), rcol.TABLE_SCHEMA.eq(rfc.TABLE_SCHEMA),
                    rcol.TABLE_NAME.eq(rfc.TABLE_NAME), rcol.COLUMN_NAME.eq(rfc.COLUMN_NAME))
                .where(rcc.SOURCE_NAME.eq(h.CONSTRAINT_SOURCE_NAME), rcc.TABLE_SCHEMA.eq(h.CONSTRAINT_SCHEMA),
                    rcc.TABLE_NAME.eq(h.CONSTRAINT_TABLE), rcc.CONSTRAINT_NAME.eq(h.CONSTRAINT_NAME))
                .orderBy(rcc.POSITION))
            .convertFrom(rs -> rs.map(r -> new Pair(new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8()))));
    }

    /** The row-key columns completing the order, in row-key order, each with its direction. */
    private static Field<List<Completing>> completion(GraphitronOrder o) {
        var sc = GRAPHITRON_ORDER_COMPLETION;
        var c = SQL_COLUMN.as("completion_column");
        return multiset(
            select(sc.DIRECTION, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(sc)
                .join(c).on(c.SOURCE_NAME.eq(sc.READ_SOURCE_NAME), c.TABLE_SCHEMA.eq(sc.READ_SCHEMA),
                    c.TABLE_NAME.eq(sc.READ_TABLE), c.COLUMN_NAME.eq(sc.COLUMN_NAME))
                .where(sc.GRAPH_NAME.eq(o.GRAPH_NAME), sc.ORDER_KIND.eq(o.ORDER_KIND), sc.CHOICE.eq(o.CHOICE),
                    sc.READ_SOURCE_NAME.eq(o.READ_SOURCE_NAME), sc.READ_SCHEMA.eq(o.READ_SCHEMA),
                    sc.READ_TABLE.eq(o.READ_TABLE))
                .orderBy(sc.POSITION))
            .convertFrom(rs -> rs.map(r -> new Completing(r.value1(),
                new ColumnRef(r.value2(), r.value3(), r.value4(), r.value5()))));
    }

    /**
     * The catalog's table, its generated classes, its primary key in key order and its columns in
     * declaration order, {@code null} where its schema publishes no {@code Tables} class. At most one
     * row, the table's key; {@code alias} keeps each place it is read apart.
     */
    private static Field<TableRef> table(Field<String> source, Field<String> schema, Field<String> name,
                                         String alias) {
        var t = SQL_TABLE.as(alias + "_table");
        var s = SQL_SCHEMA.as(alias + "_schema");
        var pk = SQL_PRIMARY_KEY.as(alias + "_pk");
        var cc = SQL_CONSTRAINT_COLUMN.as(alias + "_pk_column");
        var kc = SQL_COLUMN.as(alias + "_key");
        var c = SQL_COLUMN.as(alias + "_column");
        var keys = multiset(
            select(kc.COLUMN_NAME, kc.JOOQ_NAME, kc.BINDING_TYPE, kc.DATABASE_TYPE)
                .from(pk)
                .join(cc).on(cc.SOURCE_NAME.eq(pk.SOURCE_NAME), cc.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                    cc.TABLE_NAME.eq(pk.TABLE_NAME), cc.CONSTRAINT_NAME.eq(pk.CONSTRAINT_NAME))
                .join(kc).on(kc.SOURCE_NAME.eq(cc.SOURCE_NAME), kc.TABLE_SCHEMA.eq(cc.TABLE_SCHEMA),
                    kc.TABLE_NAME.eq(cc.TABLE_NAME), kc.COLUMN_NAME.eq(cc.COLUMN_NAME))
                .where(pk.SOURCE_NAME.eq(t.SOURCE_NAME), pk.TABLE_SCHEMA.eq(t.TABLE_SCHEMA),
                    pk.TABLE_NAME.eq(t.TABLE_NAME))
                .orderBy(cc.POSITION))
            .convertFrom(rs -> rs.map(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4())));
        var columns = multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(c)
                .where(c.SOURCE_NAME.eq(t.SOURCE_NAME), c.TABLE_SCHEMA.eq(t.TABLE_SCHEMA), c.TABLE_NAME.eq(t.TABLE_NAME))
                .orderBy(c.ORDINAL))
            .convertFrom(rs -> rs.map(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4())));
        return multiset(
            select(t.TABLE_NAME, t.JOOQ_NAME, t.CLASS_FQN, t.RECORD_CLASS_FQN, s.TABLES_CLASS_FQN, keys, columns)
                .from(t)
                .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
                .where(t.SOURCE_NAME.eq(source), t.TABLE_SCHEMA.eq(schema), t.TABLE_NAME.eq(name),
                    s.TABLES_CLASS_FQN.isNotNull()))
            .convertFrom(rs -> rs.isEmpty() ? null : rs.map(r -> new TableRef(r.value1(), r.value2(), r.value3(),
                r.value4(), r.value5(), r.value6(), r.value7())).getFirst());
    }
}

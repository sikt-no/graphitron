package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.TableRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    /** Every order of the store's graph, in a stable order: by table, then kind and name. */
    public static List<Order> read(StoreHandle store) {
        var o = GRAPHITRON_ORDER;
        var k = GRAPHITRON_ORDER_SORT_KEY;
        var kc = GRAPHITRON_ORDER_SORT_KEY_COLUMN;
        var c = SQL_COLUMN;
        var tables = new LinkedHashMap<List<String>, TableRef>();
        var hops = hops(store, tables);
        var heads = new LinkedHashMap<List<String>, OrderHead>();
        var keys = new LinkedHashMap<List<String>, List<Key>>();
        var whole = new LinkedHashMap<List<String>, Boolean>();
        store.dsl()
            .select(o.ORDER_KIND, o.CHOICE, o.READ_SOURCE_NAME, o.READ_SCHEMA, o.READ_TABLE, o.APPLICATION_DIRECTIVE,
                k.POSITION, k.KIND, k.DIRECTION, k.COLLATION, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE,
                c.DATABASE_TYPE, c.NULLABLE)
            .from(o)
            .join(k).on(k.GRAPH_NAME.eq(o.GRAPH_NAME), k.ORDER_KIND.eq(o.ORDER_KIND), k.CHOICE.eq(o.CHOICE),
                k.READ_SOURCE_NAME.eq(o.READ_SOURCE_NAME), k.READ_SCHEMA.eq(o.READ_SCHEMA),
                k.READ_TABLE.eq(o.READ_TABLE))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.ORDER_KIND.eq(k.ORDER_KIND), kc.CHOICE.eq(k.CHOICE),
                kc.READ_SOURCE_NAME.eq(k.READ_SOURCE_NAME), kc.READ_SCHEMA.eq(k.READ_SCHEMA),
                kc.READ_TABLE.eq(k.READ_TABLE), kc.POSITION.eq(k.POSITION))
            .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()))
            .orderBy(o.READ_SOURCE_NAME, o.READ_SCHEMA, o.READ_TABLE, o.ORDER_KIND, o.CHOICE, k.POSITION)
            .forEach(row -> {
                var at = List.of(row.value1(), row.value2(), row.value3(), row.value4(), row.value5());
                heads.putIfAbsent(at, new OrderHead(row.value1(), row.value2(),
                    table(store, tables, row.value3(), row.value4(), row.value5()),
                    "order".equals(row.value6()) || "index".equals(row.value6())));
                var path = "PATH".equals(row.value8())
                    ? hops.getOrDefault(List.of(row.value1(), row.value2(), row.value3(), row.value4(),
                        row.value5(), String.valueOf(row.value7())), List.of())
                    : List.<Hop>of();
                boolean resolved = row.value11() != null && ("COLUMN".equals(row.value8()) || !path.isEmpty());
                whole.merge(at, resolved, Boolean::logicalAnd);
                if (resolved) {
                    keys.computeIfAbsent(at, x -> new ArrayList<>()).add(new Key(
                        new ColumnRef(row.value11(), row.value12(), row.value13(), row.value14()),
                        !path.isEmpty() || Boolean.TRUE.equals(row.value15()), row.value9(), row.value10(), path));
                }
            });

        var sc = GRAPHITRON_ORDER_COMPLETION;
        var completion = new LinkedHashMap<List<String>, List<ColumnRef>>();
        var completionDirection = new LinkedHashMap<List<String>, String>();
        store.dsl()
            .select(sc.ORDER_KIND, sc.CHOICE, sc.READ_SOURCE_NAME, sc.READ_SCHEMA, sc.READ_TABLE, sc.DIRECTION,
                c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
            .from(sc)
            .join(c).on(c.SOURCE_NAME.eq(sc.READ_SOURCE_NAME), c.TABLE_SCHEMA.eq(sc.READ_SCHEMA),
                c.TABLE_NAME.eq(sc.READ_TABLE), c.COLUMN_NAME.eq(sc.COLUMN_NAME))
            .where(sc.GRAPH_NAME.eq(store.graphName()))
            .orderBy(sc.READ_SOURCE_NAME, sc.READ_SCHEMA, sc.READ_TABLE, sc.ORDER_KIND, sc.CHOICE, sc.POSITION)
            .forEach(row -> {
                var at = List.of(row.value1(), row.value2(), row.value3(), row.value4(), row.value5());
                completion.computeIfAbsent(at, x -> new ArrayList<>())
                    .add(new ColumnRef(row.value7(), row.value8(), row.value9(), row.value10()));
                completionDirection.put(at, row.value6());
            });

        var out = new ArrayList<Order>();
        heads.forEach((at, head) -> {
            var written = keys.getOrDefault(at, List.of());
            if (!whole.getOrDefault(at, false) || head.table() == null || written.isEmpty()) {
                return;
            }
            boolean ascending = written.stream().allMatch(key -> "ASC".equals(key.direction()));
            out.add(new Order(head.kind(), head.choice(), head.table(), written,
                completion.getOrDefault(at, List.of()), completionDirection.get(at), head.chosen() && ascending));
        });
        return out;
    }

    /** An order's kind, name and table, and whether it is a client's choice. */
    private record OrderHead(String kind, String choice, TableRef table, boolean chosen) {}

    /**
     * Each path key's hops, by the order's key and the key's position, in hop order, with the column
     * pairs each hop joins on from the side it leaves to the side it reaches.
     */
    private static Map<List<String>, List<Hop>> hops(StoreHandle store, Map<List<String>, TableRef> tables) {
        var h = GRAPHITRON_ORDER_SORT_KEY_HOP;
        var rcc = SQL_REFERENTIAL_CONSTRAINT_COLUMN;
        var hc = SQL_CONSTRAINT_COLUMN.as("hc");
        var rfc = SQL_CONSTRAINT_COLUMN.as("rfc");
        var hcol = SQL_COLUMN.as("hcol");
        var rcol = SQL_COLUMN.as("rcol");
        var out = new LinkedHashMap<List<String>, List<Hop>>();
        var rows = store.dsl()
            .select(h.ORDER_KIND, h.CHOICE, h.READ_SOURCE_NAME, h.READ_SCHEMA, h.READ_TABLE, h.POSITION, h.DIRECTION,
                h.FROM_SOURCE_NAME, h.FROM_SCHEMA, h.FROM_TABLE, h.TO_SOURCE_NAME, h.TO_SCHEMA, h.TO_TABLE,
                h.CONSTRAINT_SOURCE_NAME, h.CONSTRAINT_SCHEMA, h.CONSTRAINT_TABLE, h.CONSTRAINT_NAME)
            .from(h)
            .where(h.GRAPH_NAME.eq(store.graphName()), h.TO_ONE.isTrue())
            .orderBy(h.READ_SOURCE_NAME, h.READ_SCHEMA, h.READ_TABLE, h.ORDER_KIND, h.CHOICE, h.POSITION, h.HOP)
            .fetch();
        for (var row : rows) {
            boolean forward = "FORWARD".equals(row.value7());
            var pairs = store.dsl()
                .select(hcol.COLUMN_NAME, hcol.JOOQ_NAME, hcol.BINDING_TYPE, hcol.DATABASE_TYPE,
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
                .where(rcc.SOURCE_NAME.eq(row.value14()), rcc.TABLE_SCHEMA.eq(row.value15()),
                    rcc.TABLE_NAME.eq(row.value16()), rcc.CONSTRAINT_NAME.eq(row.value17()))
                .orderBy(rcc.POSITION)
                .fetch(r -> {
                    var holding = new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4());
                    var referenced = new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8());
                    return forward ? new Pair(holding, referenced) : new Pair(referenced, holding);
                });
            var hop = new Hop(table(store, tables, row.value8(), row.value9(), row.value10()),
                table(store, tables, row.value11(), row.value12(), row.value13()), pairs);
            out.computeIfAbsent(List.of(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(),
                String.valueOf(row.value6())), x -> new ArrayList<>()).add(hop);
        }
        return out;
    }

    /** The catalog's table, its generated classes and its columns, read once per table. */
    private static TableRef table(StoreHandle store, Map<List<String>, TableRef> tables, String source,
                                  String schema, String name) {
        var at = List.of(source, schema, name);
        if (tables.containsKey(at)) {
            return tables.get(at);
        }
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var c = SQL_COLUMN;
        var pk = SQL_PRIMARY_KEY;
        var cc = SQL_CONSTRAINT_COLUMN;
        var row = store.dsl()
            .select(t.TABLE_NAME, t.JOOQ_NAME, t.CLASS_FQN, t.RECORD_CLASS_FQN, s.TABLES_CLASS_FQN)
            .from(t)
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(t.SOURCE_NAME.eq(source), t.TABLE_SCHEMA.eq(schema), t.TABLE_NAME.eq(name))
            .fetchOne();
        TableRef table = null;
        if (row != null && row.value5() != null) {
            var keys = store.dsl()
                .select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(pk)
                .join(cc).on(cc.SOURCE_NAME.eq(pk.SOURCE_NAME), cc.TABLE_SCHEMA.eq(pk.TABLE_SCHEMA),
                    cc.TABLE_NAME.eq(pk.TABLE_NAME), cc.CONSTRAINT_NAME.eq(pk.CONSTRAINT_NAME))
                .join(c).on(c.SOURCE_NAME.eq(cc.SOURCE_NAME), c.TABLE_SCHEMA.eq(cc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(cc.TABLE_NAME), c.COLUMN_NAME.eq(cc.COLUMN_NAME))
                .where(pk.SOURCE_NAME.eq(source), pk.TABLE_SCHEMA.eq(schema), pk.TABLE_NAME.eq(name))
                .orderBy(cc.POSITION)
                .fetch(k -> new ColumnRef(k.value1(), k.value2(), k.value3(), k.value4()));
            var columns = store.dsl()
                .select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(c)
                .where(c.SOURCE_NAME.eq(source), c.TABLE_SCHEMA.eq(schema), c.TABLE_NAME.eq(name))
                .orderBy(c.ORDINAL)
                .fetch(k -> new ColumnRef(k.value1(), k.value2(), k.value3(), k.value4()));
            table = new TableRef(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(), keys, columns);
        }
        tables.put(at, table);
        return table;
    }
}

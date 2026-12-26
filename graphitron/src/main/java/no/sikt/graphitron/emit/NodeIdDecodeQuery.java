package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;

/**
 * The node id decode emitter's query: how the node id at an argument or input field occurrence is
 * decoded into a jOOQ record of a given class. The record's columns the key loads into, in the node
 * key's order, are traced back through the occurrence's join path where it has one from the record's
 * table to the node's: each key column through each step's column pairs, last step first, to the
 * column of the record that carries it, so a written path of any length decodes where identity
 * passes along it. With no such path, a record of the node's own table loads the key itself.
 *
 * <p>Read once per graph: each occurrence's node id binding with the node's type id and key columns,
 * the table each record class is a row of, each occurrence's join paths with their column pairs, and
 * each column's generated name. One decode at a time: the id's binding on one node table, an id of
 * several node types being decoded once per table it binds. A decode the store cannot state is
 * refused with the reason: a table the id does not bind, a class that is no table's record, a record
 * of another table with no path from it to the node's, and a key column the path does not carry back
 * to the record. A column carrying a converter decodes as any other, the generated decode parsing its
 * text as the column says.
 */
public final class NodeIdDecodeQuery {

    /**
     * A node id decoded into a jOOQ record: the node type as a refused id's message names it, the type
     * id the id must carry, the table the record is a row of as the generated code names it, and the
     * record's columns the key values load into, in key order.
     */
    public record Decode(String nodeTypeName, String typeId, String tablesClass, String tableField,
                         String recordClass, List<String> columnJavaNames) {
        public Decode {
            columnJavaNames = List.copyOf(columnJavaNames);
        }
    }

    /** A decode, or why the node id cannot be decoded into the record. */
    public sealed interface Resolution {
        record Resolved(Decode decode) implements Resolution {}
        record Refused(String reason) implements Resolution {}
    }

    /** A table as the generated code names it. */
    private record Table(String source, String schema, String name, String tablesClass, String tableField) {}

    /**
     * One node id binding: the node's table, by its bound name and its parts, its type and type id,
     * and the key columns in key order. One per node type the id may be, two node types on one table
     * each a binding of its own.
     */
    private record Binding(String bound, String source, String schema, String table, String nodeTypeName,
                           String typeId, List<String> columns) {}

    /** One column's generated name. */
    private record Column(String javaName) {}

    /** One column pair of a step: the column on the side the step leaves and on the side it reaches. */
    private record Pair(String from, String to) {}

    /** One step of a join path: the tables it leaves and reaches, and its column pairs. */
    private record Step(String from, String to, List<Pair> pairs) {}

    private final Map<String, List<Binding>> bindings;
    private final Map<String, Table> tables;
    private final Map<String, List<List<Step>>> paths;
    private final Map<String, Column> columns;
    private final Map<String, String> containers;

    private NodeIdDecodeQuery(Map<String, List<Binding>> bindings, Map<String, Table> tables,
                              Map<String, List<List<Step>>> paths, Map<String, Column> columns,
                              Map<String, String> containers) {
        this.bindings = bindings;
        this.tables = tables;
        this.paths = paths;
        this.columns = columns;
        this.containers = containers;
    }

    /** The graph's node id bindings and the catalog facts a decode reads. */
    public static NodeIdDecodeQuery read(StoreHandle store) {
        var n = GRAPHITRON_OCCURRENCE_NODE_ID;
        var gn = GRAPHITRON_NODE;
        var bindingRows = new LinkedHashMap<String, LinkedHashMap<String, Binding>>();
        store.dsl().select(n.COORDINATE, n.TABLE_SOURCE_NAME, n.TABLE_SCHEMA, n.TABLE_NAME,
                coalesce(gn.TYPE_ID, n.NODE_TYPE_NAME), n.COLUMN_NAME, n.NODE_TYPE_NAME)
            .from(n)
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(n.GRAPH_NAME), gn.TYPE_NAME.eq(n.NODE_TYPE_NAME))
            .where(n.GRAPH_NAME.eq(store.graphName()))
            .orderBy(n.COORDINATE, n.NODE_TYPE_NAME, n.POSITION)
            .forEach(r -> bindingRows.computeIfAbsent(r.value1(), k -> new LinkedHashMap<>())
                .computeIfAbsent(r.value7(),
                    k -> new Binding(r.value3() + "." + r.value4(), r.value2(), r.value3(), r.value4(), r.value7(),
                        r.value5(), new ArrayList<>()))
                .columns().add(r.value6()));
        var bindings = new HashMap<String, List<Binding>>();
        bindingRows.forEach((coordinate, byType) -> bindings.put(coordinate, byType.values().stream()
            .sorted(java.util.Comparator.comparing(Binding::nodeTypeName)).toList()));

        var t = SQL_TABLE;
        var sc = SQL_SCHEMA;
        var tables = new HashMap<String, Table>();
        store.dsl().select(t.RECORD_CLASS_FQN, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME,
                sc.TABLES_CLASS_FQN, t.JOOQ_NAME)
            .from(t)
            .join(sc).on(sc.SOURCE_NAME.eq(t.SOURCE_NAME), sc.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(store.reads(t.SOURCE_NAME))
            .forEach(r -> tables.putIfAbsent(r.value1(),
                new Table(r.value2(), r.value3(), r.value4(), r.value5(), r.value6())));

        // Each met join path of an occurrence carrying a node id, its steps in order with their pairs.
        var j = GRAPHITRON_JOIN_PATH;
        var st = GRAPHITRON_JOIN_PATH_STEP;
        var sc2 = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var stepsByPath = new TreeMap<String, TreeMap<Integer, Step>>();
        store.dsl().select(st.COORDINATE, st.TARGET_TYPE, st.POSITION, st.FROM_SOURCE_NAME, st.FROM_SCHEMA,
                st.FROM_TABLE, st.TO_SOURCE_NAME, st.TO_SCHEMA, st.TO_TABLE, sc2.FROM_COLUMN, sc2.TO_COLUMN)
            .from(st)
            .join(j).on(j.GRAPH_NAME.eq(st.GRAPH_NAME), j.COORDINATE.eq(st.COORDINATE),
                j.TARGET_TYPE.eq(st.TARGET_TYPE))
            .leftJoin(sc2).on(sc2.GRAPH_NAME.eq(st.GRAPH_NAME), sc2.COORDINATE.eq(st.COORDINATE),
                sc2.TARGET_TYPE.eq(st.TARGET_TYPE), sc2.POSITION.eq(st.POSITION))
            .where(st.GRAPH_NAME.eq(store.graphName()), st.COORDINATE.in(bindings.keySet()))
            .orderBy(st.COORDINATE, st.TARGET_TYPE, st.POSITION, sc2.ORDINAL)
            .forEach(r -> {
                var step = stepsByPath.computeIfAbsent(r.value1() + " " + r.value2(), k -> new TreeMap<>())
                    .computeIfAbsent(r.value3(), k -> new Step(key(r.value4(), r.value5(), r.value6()),
                        key(r.value7(), r.value8(), r.value9()), new ArrayList<>()));
                if (r.value10() != null) {
                    step.pairs().add(new Pair(r.value10(), r.value11()));
                }
            });
        var paths = new HashMap<String, List<List<Step>>>();
        stepsByPath.forEach((path, steps) -> paths
            .computeIfAbsent(path.substring(0, path.indexOf(' ')), k -> new ArrayList<>())
            .add(List.copyOf(steps.values())));

        var c = SQL_COLUMN;
        var columns = new HashMap<String, Column>();
        store.dsl().select(c.SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(c)
            .forEach(r -> columns.put(key(r.value1(), r.value2(), r.value3()) + "." + r.value4(),
                new Column(r.value5())));
        // The interface or union each id named for one is judged against, by the occurrence carrying it.
        var o = GRAPHITRON_OCCURRENCE;
        var k = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        var cl = GRAPHITRON_BINDING_CLAIM;
        var containers = new HashMap<String, String>();
        store.dsl().selectDistinct(o.COORDINATE, cl.NAMED)
            .from(o)
            .join(k).on(k.GRAPH_NAME.eq(o.GRAPH_NAME), k.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(cl).on(cl.GRAPH_NAME.eq(k.GRAPH_NAME), cl.COORDINATE.eq(k.COORDINATE), cl.KIND.eq(k.KIND),
                cl.CLAIMER.eq(k.CLAIMER))
            .where(o.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> containers.put(r.value1(), r.value2()));
        return new NodeIdDecodeQuery(bindings, tables, paths, columns, containers);
    }

    /**
     * The interface or union the id at {@code coordinate} is named for, whose
     * {@code memberOf<Container>} judgement says which member an id is; empty for an id of one node
     * type.
     */
    public Optional<String> container(String coordinate) {
        return Optional.ofNullable(containers.get(coordinate));
    }

    private static String key(String source, String schema, String table) {
        return source + "/" + schema + "." + table;
    }

    /**
     * The node tables the id at {@code coordinate} binds, by their bound names, in node type name
     * order: one for an id of one node type, one per member node for an id of several.
     */
    public List<String> bounds(String coordinate) {
        return bindings.getOrDefault(coordinate, List.of()).stream().map(Binding::bound).toList();
    }

    /**
     * The decode of the node id at {@code coordinate}, as the node on table {@code bound}'s, into a
     * record of {@code recordClass}, or of that node's own table where none is given.
     */
    public Resolution resolve(String coordinate, String bound, Optional<String> recordClass) {
        return resolve(coordinate, bound, recordClass, true);
    }

    /**
     * The decode of the node id at {@code coordinate}, as the node on table {@code bound}'s, into a
     * record of that node's own table, its key loaded as itself: what an id compares at the table a
     * path lands on, whatever the id's paths carry back to the table they leave.
     */
    public Resolution resolveOnNode(String coordinate, String bound) {
        return resolve(coordinate, bound, Optional.empty(), false);
    }

    /**
     * The decode of the node id at {@code coordinate}, as node type {@code nodeTypeName}'s, into a
     * record of {@code recordClass}: what tells apart two node types an id may be on one table.
     */
    public Resolution resolveNode(String coordinate, String nodeTypeName, Optional<String> recordClass) {
        var binding = bindings.getOrDefault(coordinate, List.of()).stream()
            .filter(b -> b.nodeTypeName().equals(nodeTypeName)).findFirst().orElse(null);
        if (binding == null) {
            return new Resolution.Refused("the id is no " + nodeTypeName + " id");
        }
        return resolve(coordinate, binding, recordClass, true);
    }

    private Resolution resolve(String coordinate, String bound, Optional<String> recordClass, boolean followPaths) {
        var binding = bindings.getOrDefault(coordinate, List.of()).stream()
            .filter(b -> b.bound().equals(bound)).findFirst().orElse(null);
        if (binding == null) {
            return new Resolution.Refused("the id binds no node on " + bound);
        }
        return resolve(coordinate, binding, recordClass, followPaths);
    }

    private Resolution resolve(String coordinate, Binding binding, Optional<String> recordClass,
                               boolean followPaths) {
        var nodeKey = key(binding.source(), binding.schema(), binding.table());
        var className = recordClass.or(() -> tables.entrySet().stream()
            .filter(e -> key(e.getValue().source(), e.getValue().schema(), e.getValue().name()).equals(nodeKey))
            .map(Map.Entry::getKey).findFirst());
        if (className.isEmpty()) {
            return new Resolution.Refused("the node type's table " + binding.table() + " has no record class");
        }
        var target = tables.get(className.get());
        if (target == null) {
            return new Resolution.Refused(
                "member type " + className.get() + " is not a jOOQ record a node id can decode into");
        }
        var targetKey = key(target.source(), target.schema(), target.name());
        var path = paths.getOrDefault(coordinate, List.<List<Step>>of()).stream()
            .filter(steps -> followPaths)
            .filter(steps -> steps.getFirst().from().equals(targetKey) && steps.getLast().to().equals(nodeKey))
            .findFirst();
        List<String> targetColumns;
        if (path.isPresent()) {
            targetColumns = new ArrayList<>();
            for (var keyColumn : binding.columns()) {
                var carried = carriedBack(path.get(), keyColumn);
                if (carried == null) {
                    return new Resolution.Refused("the path from " + target.name() + " to " + binding.table()
                        + " does not carry key column " + keyColumn + " back to a column of " + target.name());
                }
                targetColumns.add(carried);
            }
        } else if (targetKey.equals(nodeKey)) {
            targetColumns = binding.columns();
        } else {
            return new Resolution.Refused("no path from " + target.name() + " to " + binding.table()
                + " is stated at the id, so nothing says which columns it fills");
        }
        var javaNames = new ArrayList<String>();
        for (var column : targetColumns) {
            var known = columns.get(targetKey + "." + column);
            if (known == null && path.isEmpty()) {
                // The node's own table: the column is the node id row's, which its foreign key into
                // graphitron_node_keycolumn ties to a key column the catalog holds.
                throw new IllegalStateException("Graphitron generator bug (node id decode): " + coordinate
                    + " unpacks column " + column + " of " + target.name() + ", which the catalog does not hold");
            }
            if (known == null) {
                return new Resolution.Refused("column " + column + " of " + target.name() + " is not in the catalog");
            }
            javaNames.add(known.javaName());
        }
        return new Resolution.Resolved(
            new Decode(binding.nodeTypeName(), binding.typeId(), target.tablesClass(), target.tableField(),
                className.get(), javaNames));
    }

    /**
     * The column of the path's first table that carries {@code keyColumn} of its last, each step's
     * pairs followed from the side it reaches to the side it leaves, last step first; null where a
     * step has no pair reaching the column.
     */
    private static String carriedBack(List<Step> steps, String keyColumn) {
        var column = keyColumn;
        for (int position = steps.size() - 1; position >= 0; position--) {
            var reached = column;
            var pair = steps.get(position).pairs().stream().filter(p -> p.to().equals(reached)).findFirst();
            if (pair.isEmpty()) {
                return null;
            }
            column = pair.get().from();
        }
        return column;
    }
}

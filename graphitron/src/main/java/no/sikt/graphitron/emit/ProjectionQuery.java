package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;
import org.jooq.Records;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ARGUMENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENTITY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ENUM_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FETCHER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_SORT_KEY_HOP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_COMPLETION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INPUT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_RESULT_PIVOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.when;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The projection unit emitter's query: each table-bound type with the occurrences its fields
 * start, and what the store states about each, which {@link ProjectionEmitter} renders as the
 * type's {@code $project} or names the reason it cannot yet.
 *
 * <p>A type's unit is the chains its fields start: an occurrence's chain restarts at a table-bound
 * type, so the occurrences a type's unit holds are those with no parent whose field the type
 * declares and, beneath each, the occurrences of the chain it starts. Each occurrence carries the
 * facts the store holds about it and decides nothing: the columns it binds and the tables they are
 * on, the key columns its node id packs, the origin of each path meeting one of its needs, how its
 * field is fetched, how it is read where it is reached, and the target its field returns.
 */
public final class ProjectionQuery {

    private ProjectionQuery() {}

    /** A table, by its catalog partition, schema and name. */
    public record TableKey(String source, String schema, String name) {}

    /** One column an occurrence binds: the table it is on, its SQL name and the generated field it is read through. */
    public record Column(TableKey table, String sqlName, String javaName) {
        public Column {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(sqlName, "sqlName");
            Objects.requireNonNull(javaName, "javaName");
        }
    }

    /**
     * A column pair a step joins on, each by the generated field it is read through and the Java type
     * jOOQ binds it to, which a converter on one side can make differ.
     */
    public record Pair(String fromJavaName, String toJavaName, String fromType, String toType) {}

    /**
     * One step of a join path, in path order: the table it steps from, the table it reaches with
     * the constants class and field that reach it, and the column pairs it joins on, none for a
     * step joining otherwise.
     */
    public record Step(int position, TableKey from, TableKey to, String constantsClassName, String javaFieldName,
                       List<Pair> pairs) {
        public Step {
            pairs = List.copyOf(pairs);
        }
    }

    /**
     * One key an order sorts by, in its order's sequence: the column it reads where it reads one, null
     * for a path that does not resolve, what it reads as the store kinds it, {@code COLUMN} or
     * {@code PATH}, with whether its value can be null, the key's
     * direction and its collation, null where none is written, and the hops a {@code PATH} key reads
     * its column through, from the list's row, empty for any other.
     */
    public record SortKey(Column column, String kind, boolean nullable, String direction, String collation,
                          List<Step> hops) {
        public SortKey {
            hops = List.copyOf(hops);
        }
    }

    /**
     * One order a list can be read in, its keys in sequence: the default, its value null, or one a
     * client picks by the name of its sort enum's value.
     */
    public record Order(String value, List<SortKey> keys) {
        public Order {
            keys = List.copyOf(keys);
        }

        /** Every key ascending, so a client's direction reverses the order as a whole. */
        public boolean uniformAscending() {
            return keys.stream().allMatch(k -> "ASC".equals(k.direction()));
        }
    }

    /**
     * The argument a client picks a list's order through, one value of it: its name, the fields of its
     * input object naming the sort enum's value and the direction, and the order each value picks.
     */
    public record Choice(String argument, String sortField, String directionField, List<Order> orders) {
        public Choice {
            orders = List.copyOf(orders);
        }
    }

    /**
     * What a list states about reading it: the tables it reads, its default order where it has one,
     * the argument a client picks one through where it has one, and whether anything else narrows it, an
     * argument other than that one or a {@code @condition}.
     */
    public record ListRead(List<String> bounds, Order defaultOrder, Choice choice, boolean narrowed) {
        public ListRead {
            bounds = List.copyOf(bounds);
        }
    }

    /** One key a single child is looked up by: the argument the caller passes it in, and the column it matches. */
    public record LookupColumn(String argument, Column column) {}

    /**
     * What a single child states about reading it: the column keys it is looked up by, in key order,
     * empty where it is none; whether a key is one the multiset does not render yet, a node id or a
     * field of an input object; and whether anything else narrows it, an argument that is no key or a
     * {@code @condition}.
     */
    public record SingleRead(List<LookupColumn> keys, boolean otherKeys, boolean narrowed) {
        public SingleRead {
            keys = List.copyOf(keys);
        }
    }

    /**
     * When a nesting occurrence is absent, as the store states it: {@code ANY} where it is absent
     * when any of its non-null column-mapped fields is, {@code ALL} where only when all of them are;
     * and the parent-row columns whose null makes each of its column-mapped fields absent, by the
     * field's occurrence, any of a field's columns null making it so. A nesting field of its own is
     * column-mapped where its own arm states an absence.
     */
    public record Absence(String mode, Map<String, List<Column>> columns) {
        public Absence {
            Objects.requireNonNull(mode, "mode");
            var copied = new LinkedHashMap<String, List<Column>>();
            columns.forEach((coordinate, of) -> copied.put(coordinate, List.copyOf(of)));
            columns = java.util.Collections.unmodifiableMap(copied);
        }

        /** Whether any one of the fields taking part being absent makes the object so, rather than all of them. */
        public boolean any() {
            return "ANY".equals(mode);
        }
    }

    /**
     * One occurrence of the unit: its coordinate, the field's name at each step from the unit's
     * type down to it, whether the field is non-null and how many lists wrap it, the columns it
     * binds, the key columns its node id packs in key order, the origin of each path that meets
     * one of its needs, the side its field is fetched on with the producer's kind or the reader's
     * way of reading, the type it returns and whether that type is table-bound or a pivot's result,
     * whether it is a nesting field, its fields read off its parent's row, its join path's steps
     * in order, the type owning the name a projection writes for it where that is not shared
     * (an interface a discriminated participant's field is declared by, else the participant), what
     * it states about reading it as a list, null where it states no order, what it states about
     * reading it as a single child, the occurrences nested beneath it in the order their fields
     * are declared, and, for a nesting field that can be absent, when it is, null where it never is.
     */
    public record Arm(String coordinate, List<String> chain, boolean nonNull, int listDepth,
                      List<Column> columns, List<Column> nodeKeys, List<String> pathOrigins, String side,
                      String producerKind, String reads, String targetType, boolean targetTable,
                      boolean pivot, boolean nesting, List<Step> steps, String aliasOwner, List<Column> liftColumns,
                      ListRead list, SingleRead single, List<Arm> nested, Absence absence) {
        public Arm {
            Objects.requireNonNull(coordinate, "coordinate");
            chain = List.copyOf(chain);
            columns = List.copyOf(columns);
            nodeKeys = List.copyOf(nodeKeys);
            pathOrigins = List.copyOf(pathOrigins);
            steps = List.copyOf(steps);
            liftColumns = List.copyOf(liftColumns);
            nested = List.copyOf(nested);
        }

        /** The field's name, the last step of its chain. */
        public String field() {
            return chain.get(chain.size() - 1);
        }
    }

    /** One table-bound type's unit: the type, the table its rows are, and its own fields' occurrences. */
    public record Unit(String type, LiftQuery.Table table, TableKey key, List<Arm> arms) {
        public Unit {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(key, "key");
            arms = List.copyOf(arms);
        }
    }

    /** The graph's table-bound types' units, by type name. */
    public static Map<String, Unit> read(StoreHandle store) {
        var tt = GRAPHITRON_TABLETYPE;
        var t = SQL_TABLE;
        var s = SQL_SCHEMA;
        var tables = new LinkedHashMap<String, LiftQuery.Table>();
        var tableKeys = new LinkedHashMap<String, TableKey>();
        store.dsl()
            .select(tt.TYPE_NAME, t.TABLE_NAME, t.CLASS_FQN, s.TABLES_CLASS_FQN, t.JOOQ_NAME, t.RECORD_CLASS_FQN,
                t.SOURCE_NAME, t.TABLE_SCHEMA)
            .from(tt)
            .join(t).on(t.SOURCE_NAME.eq(tt.TABLE_SOURCE_NAME), t.TABLE_SCHEMA.eq(tt.TABLE_SCHEMA),
                t.TABLE_NAME.eq(tt.TABLE_NAME))
            .join(s).on(s.SOURCE_NAME.eq(t.SOURCE_NAME), s.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(tt.GRAPH_NAME.eq(store.graphName()))
            .orderBy(tt.TYPE_NAME)
            .forEach(r -> {
                tables.put(r.value1(), new LiftQuery.Table(r.value2(), r.value3(), r.value4(), r.value5(), r.value6()));
                tableKeys.put(r.value1(), new TableKey(r.value7(), r.value8(), r.value2()));
            });

        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var fe = GRAPHITRON_FETCHER;
        var pr = GRAPHITRON_PRODUCER;
        var rd = GRAPHITRON_OCCURRENCE_READER;
        var target = GRAPHITRON_TABLETYPE.as("target");
        var pv = GRAPHITRON_RESULT_PIVOT;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var on = GRAPHITRON_OCCURRENCE_NODE_ID;
        var fk = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        var ns = GRAPHITRON_OCCURRENCE_NESTING;
        var p = GRAPHITRON_PATH;
        var c = SQL_COLUMN;
        var facts = new LinkedHashMap<String, Fact>();
        store.dsl()
            .select(o.COORDINATE, o.PARENT_COORDINATE, o.NAME, f.TYPE_NAME, f.NON_NULL, f.LIST_DEPTH, f.ORDINAL,
                multiset(select(oc.TABLE_SOURCE_NAME, oc.TABLE_SCHEMA, oc.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
                    .from(oc)
                    .join(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                        c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                    .where(oc.GRAPH_NAME.eq(o.GRAPH_NAME), oc.COORDINATE.eq(o.COORDINATE)))
                    .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column))),
                multiset(select(on.TABLE_SOURCE_NAME, on.TABLE_SCHEMA, on.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
                    .from(on)
                    .join(c).on(c.SOURCE_NAME.eq(on.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(on.TABLE_SCHEMA),
                        c.TABLE_NAME.eq(on.TABLE_NAME), c.COLUMN_NAME.eq(on.COLUMN_NAME))
                    .where(on.GRAPH_NAME.eq(o.GRAPH_NAME), on.COORDINATE.eq(o.COORDINATE))
                    .orderBy(on.POSITION))
                    .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column))),
                multiset(select(p.ORIGIN).from(p)
                    .where(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE))
                    .orderBy(p.TARGET_TYPE))
                    .convertFrom(rs -> rs.map(rec -> rec.value1())),
                fe.SIDE, pr.KIND, rd.READS, ft.TARGET_TYPE_NAME, target.TYPE_NAME,
                exists(selectOne().from(pv).where(pv.GRAPH_NAME.eq(f.GRAPH_NAME),
                    pv.PIVOT_TYPE_NAME.eq(f.TYPE_NAME), pv.PIVOT_FIELD_NAME.eq(f.FIELD_NAME))),
                exists(selectOne().from(ns).where(ns.GRAPH_NAME.eq(o.GRAPH_NAME), ns.COORDINATE.eq(o.COORDINATE))),
                steps(o.GRAPH_NAME, o.COORDINATE),
                aliasOwner(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME),
                liftColumns(o.GRAPH_NAME, o.COORDINATE),
                // Another subgraph's node id packs its key columns as a node's does, off the same row.
                multiset(select(fk.TABLE_SOURCE_NAME, fk.TABLE_SCHEMA, fk.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
                    .from(fk)
                    .join(c).on(c.SOURCE_NAME.eq(fk.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(fk.TABLE_SCHEMA),
                        c.TABLE_NAME.eq(fk.TABLE_NAME), c.COLUMN_NAME.eq(fk.COLUMN_NAME))
                    .where(fk.GRAPH_NAME.eq(o.GRAPH_NAME), fk.COORDINATE.eq(o.COORDINATE))
                    .orderBy(fk.POSITION))
                    .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column))))
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .leftJoin(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(target).on(target.GRAPH_NAME.eq(ft.GRAPH_NAME), target.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
            .leftJoin(fe).on(fe.GRAPH_NAME.eq(f.GRAPH_NAME), fe.TYPE_NAME.eq(f.TYPE_NAME),
                fe.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(pr).on(pr.GRAPH_NAME.eq(f.GRAPH_NAME), pr.TYPE_NAME.eq(f.TYPE_NAME),
                pr.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(rd).on(rd.GRAPH_NAME.eq(o.GRAPH_NAME), rd.COORDINATE.eq(o.COORDINATE))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"))
            .forEach(r -> facts.put(r.value1(), new Fact(r.value1(), r.value2(), r.value3(), r.value4(),
                Boolean.TRUE.equals(r.value5()), r.value6() == null ? 0 : r.value6(),
                r.value7() == null ? 0 : r.value7(), r.value8(),
                r.value9().isEmpty() ? r.value21() : r.value9(), r.value10(), r.value11(),
                r.value12(), r.value13(), r.value14(), r.value15() != null, Boolean.TRUE.equals(r.value16()),
                Boolean.TRUE.equals(r.value17()), r.value18(), r.value19(), r.value20())));

        var lists = lists(store);
        var singles = singles(store);
        var absences = absences(store);

        // A chain starts at an occurrence with no parent; the type declaring its field is the unit
        // it belongs to.
        var children = new LinkedHashMap<String, List<Fact>>();
        var starts = new LinkedHashMap<String, List<Fact>>();
        for (var fact : facts.values()) {
            if (fact.parent() != null) {
                children.computeIfAbsent(fact.parent(), k -> new ArrayList<>()).add(fact);
            } else {
                starts.computeIfAbsent(fact.declaringType(), k -> new ArrayList<>()).add(fact);
            }
        }
        var units = new LinkedHashMap<String, Unit>();
        for (var entry : tables.entrySet()) {
            String type = entry.getKey();
            units.put(type, new Unit(type, entry.getValue(), tableKeys.get(type),
                arms(starts.getOrDefault(type, List.of()), List.of(), children, lists, singles, absences)));
        }
        return units;
    }

    /** What {@link #reaches} names the entity dispatch by, which selects a federated entity's rows by its key. */
    public static final String ENTITY_DISPATCH = "_entities";

    /**
     * What hands each table-bound type's rows to its {@code $project}, by the type: every occurrence
     * of a field returning the type, itself or as a member of a union or interface the field returns,
     * by its coordinate, and, for a type federation resolves by a key, {@link #ENTITY_DISPATCH}. A type
     * nothing reaches has no entry.
     */
    public static Map<String, List<String>> reaches(StoreHandle store) {
        var tableTypes = Set.copyOf(store.dsl().select(GRAPHITRON_TABLETYPE.TYPE_NAME).from(GRAPHITRON_TABLETYPE)
            .where(GRAPHITRON_TABLETYPE.GRAPH_NAME.eq(store.graphName())).fetch(GRAPHITRON_TABLETYPE.TYPE_NAME));
        // Each type the containers admitting it, an interface implementing another admitting its members too.
        var containers = new LinkedHashMap<String, Set<String>>();
        var tm = GRAPHITRON_TYPE_MEMBER;
        store.dsl().select(tm.MEMBER_TYPE_NAME, tm.CONTAINER_NAME).from(tm)
            .where(tm.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> containers.computeIfAbsent(r.value1(), k -> new LinkedHashSet<>()).add(r.value2()));
        var reachedAs = new LinkedHashMap<String, Set<String>>();
        for (String type : tableTypes) {
            var seen = new LinkedHashSet<String>();
            var pending = new java.util.ArrayDeque<String>(List.of(type));
            while (!pending.isEmpty()) {
                String next = pending.poll();
                if (seen.add(next)) pending.addAll(containers.getOrDefault(next, Set.of()));
            }
            seen.forEach(as -> reachedAs.computeIfAbsent(as, k -> new LinkedHashSet<>()).add(type));
        }
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var reaches = new java.util.TreeMap<String, List<String>>();
        store.dsl().select(o.COORDINATE, ft.TARGET_TYPE_NAME)
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"))
            .orderBy(o.COORDINATE)
            .forEach(r -> reachedAs.getOrDefault(r.value2(), Set.of())
                .forEach(type -> reaches.computeIfAbsent(type, k -> new ArrayList<>()).add(r.value1())));
        var ek = GRAPHITRON_ENTITY_KEY;
        store.dsl().selectDistinct(ek.TYPE_NAME).from(ek)
            .where(ek.GRAPH_NAME.eq(store.graphName()), ek.RESOLVABLE.isTrue())
            .forEach(r -> reaches.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(ENTITY_DISPATCH));
        return reaches;
    }

    /** The arms of {@code facts}, siblings in declaration order, each with its nested arms beneath. */
    private static List<Arm> arms(List<Fact> facts, List<String> above, Map<String, List<Fact>> children,
                                  Map<String, ListRead> lists, Map<String, SingleRead> singles,
                                  Map<String, Absence> absences) {
        return facts.stream()
            .sorted(Comparator.comparingInt(Fact::ordinal).thenComparing(Fact::coordinate))
            .map(fact -> {
                var chain = new ArrayList<>(above);
                chain.add(fact.name());
                return new Arm(fact.coordinate(), chain, fact.nonNull(), fact.listDepth(), fact.columns(),
                    fact.nodeKeys(), fact.pathOrigins(), fact.side(), fact.producerKind(), fact.reads(),
                    fact.targetType(), fact.targetTable(), fact.pivot(), fact.nesting(), fact.steps(), fact.aliasOwner(),
                    fact.liftColumns(), lists.get(fact.coordinate()),
                    singles.getOrDefault(fact.coordinate(), NOT_NARROWED),
                    arms(children.getOrDefault(fact.coordinate(), List.of()), chain, children, lists, singles,
                        absences),
                    absences.get(fact.coordinate()));
            })
            .toList();
    }

    /**
     * Each list occurrence's orders, each order's keys in sequence followed by the row-key columns
     * completing it, the choices by the argument picking them, and whether an argument besides that one
     * or a {@code @condition} narrows it.
     */
    private static Map<String, ListRead> lists(StoreHandle store) {
        var r = GRAPHITRON_OCCURRENCE_ORDER;
        var k = GRAPHITRON_ORDER_SORT_KEY;
        var kc = GRAPHITRON_ORDER_SORT_KEY_COLUMN;
        var c = SQL_COLUMN;
        var ev = GRAPHITRON_ENUM_VALUE;
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var ga = GRAPHITRON_ARGUMENT;
        var oi = GRAPHITRON_ORDER_INPUT;
        var hops = hops(store);
        var bounds = new LinkedHashMap<String, Set<String>>();
        var defaults = new LinkedHashMap<String, List<SortKey>>();
        var arguments = new LinkedHashMap<String, Choice>();
        var picks = new LinkedHashMap<String, Map<String, List<SortKey>>>();
        store.dsl()
            .select(r.COORDINATE, r.BOUND, r.KIND, ev.VALUE_NAME, ao.NAME, oi.SORT_FIELD_NAME,
                oi.DIRECTION_FIELD_NAME, k.DIRECTION, k.COLLATION, kc.TABLE_SOURCE_NAME, kc.TABLE_SCHEMA,
                kc.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.NULLABLE, r.CHOICE, k.POSITION, k.KIND)
            .from(r)
            .join(k).on(k.GRAPH_NAME.eq(r.GRAPH_NAME), k.ORDER_KIND.eq(r.ORDER_KIND), k.CHOICE.eq(r.ORDER_CHOICE), k.READ_SOURCE_NAME.eq(r.READ_SOURCE_NAME), k.READ_SCHEMA.eq(r.READ_SCHEMA), k.READ_TABLE.eq(r.READ_TABLE))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(k.GRAPH_NAME), kc.ORDER_KIND.eq(k.ORDER_KIND), kc.CHOICE.eq(k.CHOICE), kc.READ_SOURCE_NAME.eq(k.READ_SOURCE_NAME), kc.READ_SCHEMA.eq(k.READ_SCHEMA), kc.READ_TABLE.eq(k.READ_TABLE), kc.POSITION.eq(k.POSITION))
            .leftJoin(c).on(c.SOURCE_NAME.eq(kc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
            .leftJoin(ev).on(ev.GRAPH_NAME.eq(r.GRAPH_NAME), ev.COORDINATE.eq(r.CHOICE), r.KIND.eq("CHOICE"))
            .leftJoin(ao).on(ao.GRAPH_NAME.eq(r.GRAPH_NAME), ao.COORDINATE.eq(r.ARGUMENT_COORDINATE))
            .leftJoin(ga).on(ga.GRAPH_NAME.eq(ao.GRAPH_NAME), ga.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .leftJoin(oi).on(oi.GRAPH_NAME.eq(ga.GRAPH_NAME), oi.TYPE_NAME.eq(ga.NAMED_TYPE))
            .where(r.GRAPH_NAME.eq(store.graphName()))
            .orderBy(r.COORDINATE, r.BOUND, r.KIND, ev.ORDINAL, k.POSITION)
            .forEach(row -> {
                String coordinate = row.value1();
                bounds.computeIfAbsent(coordinate, x -> new LinkedHashSet<>()).add(row.value2());
                var column = row.value13() == null ? null
                    : column(row.value10(), row.value11(), row.value12(), row.value13(), row.value14());
                var path = hops.getOrDefault(java.util.Arrays.asList(coordinate, row.value16(), row.value17()),
                    List.of());
                // A path's value is null where a hop reaches no row, so it sorts its nulls last whatever the
                // column admits, as the walk's path key does.
                var key = new SortKey(column, row.value18(), !path.isEmpty() || Boolean.TRUE.equals(row.value15()),
                    row.value8(), row.value9(), path);
                if ("DEFAULT".equals(row.value3())) {
                    defaults.computeIfAbsent(coordinate, x -> new ArrayList<>()).add(key);
                } else {
                    arguments.putIfAbsent(coordinate, new Choice(row.value5(), row.value6(), row.value7(),
                        List.of()));
                    picks.computeIfAbsent(coordinate, x -> new LinkedHashMap<>())
                        .computeIfAbsent(row.value4(), x -> new ArrayList<>()).add(key);
                }
            });

        // The row-key columns completing an order, after its written keys: they identify the row, so
        // none sorts its nulls apart. A choice's are keyed by its value, the default's by null.
        var sc = GRAPHITRON_ORDER_COMPLETION;
        var other = GRAPHITRON_OCCURRENCE_ORDER.as("other_bound");
        var completions = new LinkedHashMap<List<String>, List<SortKey>>();
        store.dsl()
            .select(r.COORDINATE, ev.VALUE_NAME, sc.DIRECTION, sc.READ_SOURCE_NAME, sc.READ_SCHEMA,
                sc.READ_TABLE, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(r)
            .join(sc).on(sc.GRAPH_NAME.eq(r.GRAPH_NAME), sc.ORDER_KIND.eq(r.ORDER_KIND), sc.CHOICE.eq(r.ORDER_CHOICE),
                sc.READ_SOURCE_NAME.eq(r.READ_SOURCE_NAME), sc.READ_SCHEMA.eq(r.READ_SCHEMA),
                sc.READ_TABLE.eq(r.READ_TABLE))
            .join(c).on(c.SOURCE_NAME.eq(sc.READ_SOURCE_NAME), c.TABLE_SCHEMA.eq(sc.READ_SCHEMA),
                c.TABLE_NAME.eq(sc.READ_TABLE), c.COLUMN_NAME.eq(sc.COLUMN_NAME))
            .leftJoin(ev).on(ev.GRAPH_NAME.eq(r.GRAPH_NAME), ev.COORDINATE.eq(r.CHOICE), r.KIND.eq("CHOICE"))
            // A read over several tables appends each participant's whole primary key instead.
            .where(r.GRAPH_NAME.eq(store.graphName()), org.jooq.impl.DSL.notExists(org.jooq.impl.DSL.selectOne()
                .from(other).where(other.GRAPH_NAME.eq(r.GRAPH_NAME), other.COORDINATE.eq(r.COORDINATE),
                    other.BOUND.ne(r.BOUND))))
            .orderBy(r.COORDINATE, r.CHOICE, sc.POSITION)
            .forEach(row -> completions.computeIfAbsent(java.util.Arrays.asList(row.value1(), row.value2()),
                    x -> new ArrayList<>())
                .add(new SortKey(column(row.value4(), row.value5(), row.value6(), row.value7(), row.value8()),
                    "COLUMN", false, row.value3(), null, List.of())));

        // An argument besides the one picking the order, or a @condition at the occurrence, narrows it.
        var o = GRAPHITRON_OCCURRENCE;
        var cond = GRAPHITRON_OCCURRENCE_CONDITION;
        var narrowed = new HashSet<String>();
        store.dsl()
            .select(o.PARENT_COORDINATE)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD_ARGUMENT"))
            .and(notExists(selectOne().from(r).where(r.GRAPH_NAME.eq(o.GRAPH_NAME),
                r.COORDINATE.eq(o.PARENT_COORDINATE), r.ARGUMENT_COORDINATE.eq(o.COORDINATE))))
            .union(select(cond.COORDINATE).from(cond).where(cond.GRAPH_NAME.eq(store.graphName())))
            .forEach(row -> narrowed.add(row.value1()));

        var lists = new LinkedHashMap<String, ListRead>();
        bounds.forEach((coordinate, bound) -> {
            var defaultKeys = defaults.get(coordinate);
            var argument = arguments.get(coordinate);
            Choice choice = null;
            if (argument != null) {
                var orders = new ArrayList<Order>();
                picks.get(coordinate).forEach((value, keys) -> orders.add(new Order(value,
                    completed(keys, completions.get(java.util.Arrays.asList(coordinate, value))))));
                choice = new Choice(argument.argument(), argument.sortField(), argument.directionField(), orders);
            }
            lists.put(coordinate, new ListRead(List.copyOf(bound),
                defaultKeys == null ? null
                    : new Order(null, completed(defaultKeys, completions.get(java.util.Arrays.asList(coordinate, null)))),
                choice, narrowed.contains(coordinate)));
        });
        return lists;
    }

    /**
     * Each nesting occurrence that can be absent, by its coordinate: its mode, and the parent-row
     * columns of each of its fields that has any, in the columns' catalog order.
     */
    private static Map<String, Absence> absences(StoreHandle store) {
        var ac = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        var c = SQL_COLUMN;
        var columns = new LinkedHashMap<String, Map<String, List<Column>>>();
        store.dsl()
            .select(ac.NESTING_COORDINATE, ac.COORDINATE, ac.TABLE_SOURCE_NAME, ac.TABLE_SCHEMA, ac.TABLE_NAME,
                c.COLUMN_NAME, c.JOOQ_NAME)
            .from(ac)
            .join(c).on(c.SOURCE_NAME.eq(ac.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ac.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ac.TABLE_NAME), c.COLUMN_NAME.eq(ac.COLUMN_NAME))
            .where(ac.GRAPH_NAME.eq(store.graphName()))
            .orderBy(ac.NESTING_COORDINATE, ac.COORDINATE, c.ORDINAL)
            .forEach(row -> columns.computeIfAbsent(row.value1(), x -> new LinkedHashMap<>())
                .computeIfAbsent(row.value2(), x -> new ArrayList<>())
                .add(column(row.value3(), row.value4(), row.value5(), row.value6(), row.value7())));
        var na = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        var absences = new LinkedHashMap<String, Absence>();
        store.dsl()
            .select(na.COORDINATE, na.MODE)
            .from(na)
            .where(na.GRAPH_NAME.eq(store.graphName()))
            .orderBy(na.COORDINATE)
            .forEach(row -> absences.put(row.value1(),
                new Absence(row.value2(), columns.getOrDefault(row.value1(), Map.of()))));
        return absences;
    }

    /** A single child nothing looks up or narrows. */
    private static final SingleRead NOT_NARROWED = new SingleRead(List.of(), false, false);

    /**
     * Each occurrence's lookup keys, a column bound by an argument of its own taken whole, and
     * whether it carries others, or an argument that is no key or a {@code @condition} narrowing it.
     * Read for every occurrence; the emitter reads it only for a single child.
     */
    private static Map<String, SingleRead> singles(StoreHandle store) {
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var ko = GRAPHITRON_OCCURRENCE.as("ko");
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var c = SQL_COLUMN;
        var keys = new LinkedHashMap<String, List<LookupColumn>>();
        var other = new HashSet<String>();
        store.dsl()
            .select(lk.COORDINATE, lk.KEY_KIND, lk.FIELD_ORDINAL, ko.NAME, oc.TABLE_SOURCE_NAME, oc.TABLE_SCHEMA,
                oc.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(lk)
            .join(ko).on(ko.GRAPH_NAME.eq(lk.GRAPH_NAME), ko.COORDINATE.eq(lk.KEY_COORDINATE))
            .leftJoin(oc).on(oc.GRAPH_NAME.eq(lk.GRAPH_NAME), oc.COORDINATE.eq(lk.KEY_COORDINATE),
                oc.BOUND.eq(lk.KEY_BOUND), lk.KEY_KIND.eq("COLUMN"))
            .leftJoin(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .where(lk.GRAPH_NAME.eq(store.graphName()))
            .orderBy(lk.COORDINATE, lk.ARGUMENT_ORDINAL, lk.FIELD_ORDINAL)
            .forEach(row -> {
                if ("COLUMN".equals(row.value2()) && row.value3() == -1 && row.value8() != null) {
                    keys.computeIfAbsent(row.value1(), x -> new ArrayList<>()).add(new LookupColumn(row.value4(),
                        column(row.value5(), row.value6(), row.value7(), row.value8(), row.value9())));
                } else {
                    other.add(row.value1());
                }
            });

        // An argument that is no key's, or a @condition at the occurrence, narrows it.
        var o = GRAPHITRON_OCCURRENCE;
        var cond = GRAPHITRON_OCCURRENCE_CONDITION;
        var l = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var narrowed = new HashSet<String>();
        store.dsl()
            .select(o.PARENT_COORDINATE)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD_ARGUMENT"))
            .and(notExists(selectOne().from(l).where(l.GRAPH_NAME.eq(o.GRAPH_NAME),
                l.COORDINATE.eq(o.PARENT_COORDINATE), l.KEY_COORDINATE.eq(o.COORDINATE)
                    .or(l.KEY_COORDINATE.like(o.COORDINATE.concat(".%"))))))
            .union(select(cond.COORDINATE).from(cond).where(cond.GRAPH_NAME.eq(store.graphName())))
            .forEach(row -> narrowed.add(row.value1()));

        var singles = new LinkedHashMap<String, SingleRead>();
        var coordinates = new LinkedHashSet<String>();
        coordinates.addAll(keys.keySet());
        coordinates.addAll(other);
        coordinates.addAll(narrowed);
        for (var coordinate : coordinates) {
            singles.put(coordinate, new SingleRead(keys.getOrDefault(coordinate, List.of()), other.contains(coordinate),
                narrowed.contains(coordinate)));
        }
        return singles;
    }

    /**
     * Each path sort key's hops, by its occurrence, order and position, in hop order: the table each
     * reaches and the column pairs it joins on, from the side it leaves to the side it reaches.
     */
    private static Map<List<Object>, List<Step>> hops(StoreHandle store) {
        var h = GRAPHITRON_ORDER_SORT_KEY_HOP;
        var od = GRAPHITRON_OCCURRENCE_ORDER;
        var t = SQL_TABLE;
        var sch = SQL_SCHEMA;
        var rcc = SQL_REFERENTIAL_CONSTRAINT_COLUMN;
        var hc = SQL_CONSTRAINT_COLUMN.as("hc");
        var rfc = SQL_CONSTRAINT_COLUMN.as("rfc");
        var hcol = SQL_COLUMN.as("hcol");
        var rcol = SQL_COLUMN.as("rcol");
        // The key's columns in its order, the holding table's beside the referenced one's.
        var pairs = multiset(select(hcol.JOOQ_NAME, rcol.JOOQ_NAME, hcol.BINDING_TYPE, rcol.BINDING_TYPE)
            .from(rcc)
            .join(hc).on(hc.SOURCE_NAME.eq(rcc.SOURCE_NAME), hc.TABLE_SCHEMA.eq(rcc.TABLE_SCHEMA),
                hc.TABLE_NAME.eq(rcc.TABLE_NAME), hc.CONSTRAINT_NAME.eq(rcc.CONSTRAINT_NAME), hc.POSITION.eq(rcc.POSITION))
            .join(rfc).on(rfc.SOURCE_NAME.eq(rcc.REFERENCED_SOURCE_NAME), rfc.TABLE_SCHEMA.eq(rcc.REFERENCED_SCHEMA),
                rfc.TABLE_NAME.eq(rcc.REFERENCED_TABLE), rfc.CONSTRAINT_NAME.eq(rcc.REFERENCED_CONSTRAINT_NAME),
                rfc.POSITION.eq(rcc.REFERENCED_POSITION))
            .join(hcol).on(hcol.SOURCE_NAME.eq(hc.SOURCE_NAME), hcol.TABLE_SCHEMA.eq(hc.TABLE_SCHEMA),
                hcol.TABLE_NAME.eq(hc.TABLE_NAME), hcol.COLUMN_NAME.eq(hc.COLUMN_NAME))
            .join(rcol).on(rcol.SOURCE_NAME.eq(rfc.SOURCE_NAME), rcol.TABLE_SCHEMA.eq(rfc.TABLE_SCHEMA),
                rcol.TABLE_NAME.eq(rfc.TABLE_NAME), rcol.COLUMN_NAME.eq(rfc.COLUMN_NAME))
            .where(rcc.SOURCE_NAME.eq(h.CONSTRAINT_SOURCE_NAME), rcc.TABLE_SCHEMA.eq(h.CONSTRAINT_SCHEMA),
                rcc.TABLE_NAME.eq(h.CONSTRAINT_TABLE), rcc.CONSTRAINT_NAME.eq(h.CONSTRAINT_NAME))
            .orderBy(rcc.POSITION));
        var hops = new LinkedHashMap<List<Object>, List<Step>>();
        store.dsl()
            .select(od.COORDINATE, h.CHOICE, h.POSITION, h.HOP, h.DIRECTION, h.FROM_SOURCE_NAME, h.FROM_SCHEMA,
                h.FROM_TABLE, h.TO_SOURCE_NAME, h.TO_SCHEMA, h.TO_TABLE, sch.TABLES_CLASS_FQN, t.JOOQ_NAME, pairs)
            .from(h)
            // The occurrences reading the order the hop belongs to.
            .join(od).on(od.GRAPH_NAME.eq(h.GRAPH_NAME), od.ORDER_KIND.eq(h.ORDER_KIND), od.ORDER_CHOICE.eq(h.CHOICE), od.READ_SOURCE_NAME.eq(h.READ_SOURCE_NAME), od.READ_SCHEMA.eq(h.READ_SCHEMA), od.READ_TABLE.eq(h.READ_TABLE))
            .join(t).on(t.SOURCE_NAME.eq(h.TO_SOURCE_NAME), t.TABLE_SCHEMA.eq(h.TO_SCHEMA), t.TABLE_NAME.eq(h.TO_TABLE))
            .join(sch).on(sch.SOURCE_NAME.eq(t.SOURCE_NAME), sch.TABLE_SCHEMA.eq(t.TABLE_SCHEMA))
            .where(h.GRAPH_NAME.eq(store.graphName()))
            .orderBy(od.COORDINATE, h.CHOICE, h.POSITION, h.HOP)
            .forEach(row -> {
                boolean forward = "FORWARD".equals(row.value5());
                var joined = row.value14().map(pair -> forward
                    ? new Pair(pair.value1(), pair.value2(), pair.value3(), pair.value4())
                    : new Pair(pair.value2(), pair.value1(), pair.value4(), pair.value3()));
                hops.computeIfAbsent(java.util.Arrays.asList(row.value1(), row.value2(), row.value3()),
                        x -> new ArrayList<>())
                    .add(new Step(row.value4(), new TableKey(row.value6(), row.value7(), row.value8()),
                        new TableKey(row.value9(), row.value10(), row.value11()), row.value12(), row.value13(), joined));
            });
        return hops;
    }

    /** An order's written keys followed by the row-key columns completing it, where any do. */
    private static List<SortKey> completed(List<SortKey> written, List<SortKey> completion) {
        if (completion == null) return written;
        var keys = new ArrayList<>(written);
        keys.addAll(completion);
        return keys;
    }

    /** The occurrence's join path steps in path order, each with the column pairs it joins on. */
    private static Field<List<Step>> steps(Field<String> graph, Field<String> coordinate) {
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var st = SQL_TABLE;
        var ss = SQL_SCHEMA;
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        return multiset(
            select(js.POSITION, js.FROM_SOURCE_NAME, js.FROM_SCHEMA, js.FROM_TABLE, js.TO_SOURCE_NAME, js.TO_SCHEMA,
                    js.TO_TABLE, ss.TABLES_CLASS_FQN, st.JOOQ_NAME,
                    multiset(select(fc.JOOQ_NAME, tc.JOOQ_NAME, fc.BINDING_TYPE, tc.BINDING_TYPE)
                        .from(sc)
                        .join(fc).on(fc.SOURCE_NAME.eq(sc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(sc.FROM_SCHEMA),
                            fc.TABLE_NAME.eq(sc.FROM_TABLE), fc.COLUMN_NAME.eq(sc.FROM_COLUMN))
                        .join(tc).on(tc.SOURCE_NAME.eq(sc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(sc.TO_SCHEMA),
                            tc.TABLE_NAME.eq(sc.TO_TABLE), tc.COLUMN_NAME.eq(sc.TO_COLUMN))
                        .where(sc.GRAPH_NAME.eq(js.GRAPH_NAME), sc.COORDINATE.eq(js.COORDINATE),
                            sc.TARGET_TYPE.eq(js.TARGET_TYPE), sc.POSITION.eq(js.POSITION))
                        .orderBy(sc.ORDINAL))
                        .convertFrom(rs -> rs.map(Records.mapping(Pair::new))))
                .from(js)
                .join(st).on(st.SOURCE_NAME.eq(js.TO_SOURCE_NAME), st.TABLE_SCHEMA.eq(js.TO_SCHEMA),
                    st.TABLE_NAME.eq(js.TO_TABLE))
                .join(ss).on(ss.SOURCE_NAME.eq(st.SOURCE_NAME), ss.TABLE_SCHEMA.eq(st.TABLE_SCHEMA))
                .where(js.GRAPH_NAME.eq(graph), js.COORDINATE.eq(coordinate))
                .orderBy(js.POSITION))
            .convertFrom(rs -> rs.map(r -> new Step(r.value1(),
                new TableKey(r.value2(), r.value3(), r.value4()), new TableKey(r.value5(), r.value6(), r.value7()),
                r.value8(), r.value9(), r.value10())));
    }

    /**
     * The type owning the name a projection writes for the field, null where it is shared: for a
     * participant a discriminated interface tells apart by a column, the interface declaring the
     * field where one does, else the participant itself, so participants selected into one row
     * write an interface's field under one name and their own under names of their own.
     */
    private static Field<String> aliasOwner(Field<String> graph, Field<String> type, Field<String> field) {
        var pa = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var po = GRAPHITRON_OCCURRENCE.as("po");
        var pf = GRAPHITRON_FIELD.as("pf");
        var pft = GRAPHITRON_FIELD_TARGET.as("pft");
        var declared = GRAPHITRON_FIELD.as("declared");
        var discriminated = exists(selectOne().from(pa)
            .where(pa.GRAPH_NAME.eq(graph), pa.PARTICIPANT_TYPE.eq(type), pa.RECOGNIZED_BY.eq("DISCRIMINATOR")));
        var declaringInterface = select(min(pft.TARGET_TYPE_NAME))
            .from(pa)
            .join(po).on(po.GRAPH_NAME.eq(pa.GRAPH_NAME), po.COORDINATE.eq(pa.COORDINATE))
            .join(pf).on(pf.GRAPH_NAME.eq(po.GRAPH_NAME), pf.COORDINATE.eq(po.ELEMENT_COORDINATE))
            .join(pft).on(pft.GRAPH_NAME.eq(pf.GRAPH_NAME), pft.TYPE_NAME.eq(pf.TYPE_NAME),
                pft.FIELD_NAME.eq(pf.FIELD_NAME))
            .join(declared).on(declared.GRAPH_NAME.eq(pft.GRAPH_NAME), declared.TYPE_NAME.eq(pft.TARGET_TYPE_NAME),
                declared.FIELD_NAME.eq(field))
            .where(pa.GRAPH_NAME.eq(graph), pa.PARTICIPANT_TYPE.eq(type), pa.RECOGNIZED_BY.eq("DISCRIMINATOR"));
        return when(discriminated, coalesce(field(declaringInterface), type));
    }

    /**
     * The columns of the parent's row a child producer's lift is keyed on, in key order: where the
     * path's one condition-free hop arrives at a key column, the source column it leaves from, the
     * source's row holding the values the target's key is matched by; otherwise the key column
     * itself, the key being the source's own, whatever table the producer's result is of.
     */
    private static Field<List<Column>> liftColumns(Field<String> graph, Field<String> coordinate) {
        var l = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var kc = SQL_CONSTRAINT_COLUMN;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var s1 = GRAPHITRON_JOIN_PATH_STEP.as("s1");
        var sm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        var col = SQL_COLUMN;
        // A key column the path's one condition-free hop arrives at is the target's, matched by the
        // source column the hop leaves from; any other is a column of the source's row itself.
        Field<String> table = coalesce(sc.FROM_TABLE, kc.TABLE_NAME);
        Field<String> schema = coalesce(sc.FROM_SCHEMA, kc.TABLE_SCHEMA);
        Field<String> source = coalesce(sc.FROM_SOURCE_NAME, kc.SOURCE_NAME);
        Field<String> column = coalesce(sc.FROM_COLUMN, kc.COLUMN_NAME);
        return multiset(
            select(col.SOURCE_NAME, col.TABLE_SCHEMA, col.TABLE_NAME, col.COLUMN_NAME, col.JOOQ_NAME)
                .from(l)
                .join(kc).on(kc.SOURCE_NAME.eq(l.KEY_SOURCE_NAME), kc.TABLE_SCHEMA.eq(l.KEY_SCHEMA),
                    kc.TABLE_NAME.eq(l.KEY_TABLE), kc.CONSTRAINT_NAME.eq(l.KEY_CONSTRAINT))
                .leftJoin(sc).on(sc.GRAPH_NAME.eq(l.GRAPH_NAME), sc.COORDINATE.eq(l.COORDINATE), sc.POSITION.eq(0),
                    sc.TO_TABLE.eq(kc.TABLE_NAME), sc.TO_SCHEMA.eq(kc.TABLE_SCHEMA), sc.TO_COLUMN.eq(kc.COLUMN_NAME),
                    notExists(selectOne().from(s1).where(s1.GRAPH_NAME.eq(sc.GRAPH_NAME),
                        s1.COORDINATE.eq(sc.COORDINATE), s1.TARGET_TYPE.eq(sc.TARGET_TYPE), s1.POSITION.gt(0))),
                    notExists(selectOne().from(sm).where(sm.GRAPH_NAME.eq(sc.GRAPH_NAME),
                        sm.COORDINATE.eq(sc.COORDINATE), sm.TARGET_TYPE.eq(sc.TARGET_TYPE), sm.POSITION.eq(0))))
                .join(col).on(col.SOURCE_NAME.eq(source), col.TABLE_SCHEMA.eq(schema), col.TABLE_NAME.eq(table),
                    col.COLUMN_NAME.eq(column))
                .where(l.GRAPH_NAME.eq(graph), l.COORDINATE.eq(coordinate), l.READ.eq("COLUMNS"))
                .orderBy(kc.POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column)));
    }

    private static Column column(String source, String schema, String table, String column, String javaName) {
        return new Column(new TableKey(source, schema, table), column, javaName);
    }

    /** One occurrence's facts as read, before the unit's tree is built. */
    private record Fact(String coordinate, String parent, String name, String declaringType, boolean nonNull,
                        int listDepth, int ordinal, List<Column> columns, List<Column> nodeKeys,
                        List<String> pathOrigins, String side, String producerKind, String reads,
                        String targetType, boolean targetTable, boolean pivot, boolean nesting,
                        List<Step> steps, String aliasOwner, List<Column> liftColumns) {}
}

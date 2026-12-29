package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.SelectField;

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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CALL_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_EXPRESSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM_CONTAINER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCTED_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NODE_ID;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ORDER_INPUT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_POSITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_COMPONENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_ELEMENT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.when;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.row;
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
 * field is fetched, how it is read where it is reached, the method an {@code @externalField} is
 * computed by, and the target its field returns.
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
     * The condition method a step calls, by its declaring class and name: it takes the step's two
     * tables, the one stepped from and the one reached, and no other parameter.
     */
    public record StepMethod(String className, String methodName) {}

    /**
     * One step of a join path, in path order: the table it steps from, the table it reaches with
     * the constants class and field that reach it and the table class an alias of it is declared as,
     * the column pairs it joins on, none for a step
     * joining otherwise, and the condition method that joins it or, beside its pairs, filters it,
     * null where none is stated.
     */
    public record Step(int position, TableKey from, TableKey to, String constantsClassName, String javaFieldName,
                       String tableClassName, List<Pair> pairs, StepMethod method) {
        public Step {
            pairs = List.copyOf(pairs);
        }
    }

    /**
     * What a list states about reading it: the tables it reads, the dispatch it picks its order by where
     * it is read in one ({@link OrderDispatchQuery}), and whether anything else narrows it, an argument
     * other than the one picking its order or a {@code @condition}.
     */
    public record ListRead(List<String> bounds, OrderDispatchQuery.Dispatch dispatch, boolean narrowed) {
        public ListRead {
            bounds = List.copyOf(bounds);
        }
    }

    /**
     * An {@code @externalField}'s expression at one table its values are rows of: the table the
     * method takes, spelled {@code schema.table} as its binding spells it, and the method's class
     * and name.
     */
    public record Expression(String bound, String className, String methodName) {
        public Expression {
            Objects.requireNonNull(bound, "bound");
            Objects.requireNonNull(className, "className");
            Objects.requireNonNull(methodName, "methodName");
        }
    }

    /**
     * One key a single child is looked up by, landing on its table as
     * {@code graphitron_occurrence_lookup_key_landing} states: the argument the caller passes it in,
     * and the field of the input object that argument takes, null where the argument is the key itself.
     */
    public sealed interface LookupKey {
        String argument();

        String field();

        /**
         * A key matching one column of the child's table: the column, its Java binding type, and how
         * the caller's value becomes the column's, as {@code graphitron_occurrence_column_conversion}
         * states it.
         */
        record ColumnKey(String argument, String field, Column column, String bindingType, String conversion)
                implements LookupKey {
            public ColumnKey {
                Objects.requireNonNull(argument, "argument");
                Objects.requireNonNull(column, "column");
                Objects.requireNonNull(conversion, "conversion");
            }
        }

        /**
         * A node id key: how the id decodes into a record of its node's own table, and per key position
         * the column of the child's table the decoded value lands on, the node's own key column or the
         * one a foreign key carries it back to. {@code container} names the interface or union the id is
         * named for, whose judgement says which member an id is; an id of another member keys no row.
         */
        record NodeIdKey(String argument, String field, NodeIdDecodeQuery.Decode decode, List<Column> landings,
                         java.util.Optional<String> container) implements LookupKey {
            public NodeIdKey {
                Objects.requireNonNull(argument, "argument");
                Objects.requireNonNull(decode, "decode");
                landings = List.copyOf(landings);
                Objects.requireNonNull(container, "container");
            }
        }
    }

    /**
     * What a single child states about reading it: the keys it is looked up by, in key order, empty
     * where it is none, and whether anything else narrows it, an argument that is no key or a
     * {@code @condition}.
     */
    public record SingleRead(List<LookupKey> keys, boolean narrowed) {
        public SingleRead {
            keys = List.copyOf(keys);
        }
    }

    /**
     * When a nesting occurrence is absent, as the store states it: {@code ANY} where it is absent
     * when any of its non-null provable members is, {@code ALL} where only when all of them are; and
     * the members that take part, by the field's occurrence: under {@code ANY} its non-null provable
     * members, under {@code ALL} every provable one.
     */
    public record Absence(String mode, Map<String, Member> members) {
        public Absence {
            Objects.requireNonNull(mode, "mode");
            members = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(members));
        }

        /** Whether any one of the members taking part being absent makes the object so, rather than all of them. */
        public boolean any() {
            return "ANY".equals(mode);
        }
    }

    /**
     * A member taking part in its nesting occurrence's absence, and how it is proved: {@code COLUMNS}
     * absent where any of {@code columns}, parent-row columns in catalog order, is null;
     * {@code NESTING} an inner nesting field, absent by its own arm's absence, with no columns.
     */
    public record Member(String proof, List<Column> columns) {
        public Member {
            Objects.requireNonNull(proof, "proof");
            columns = List.copyOf(columns);
        }

        /** Whether it is an inner nesting field, absent by its own absence. */
        public boolean nesting() {
            return "NESTING".equals(proof);
        }
    }

    /**
     * One value a construct occurrence's record holds, and the column of the parent's row filling it
     * there: the slot, its place in the record, its Java type and the column.
     */
    public record Slot(String slot, int position, String javaType, Column column) {
        public Slot {
            Objects.requireNonNull(slot, "slot");
            Objects.requireNonNull(javaType, "javaType");
            Objects.requireNonNull(column, "column");
        }
    }

    /**
     * One occurrence of the unit: its coordinate, the field's name at each step from the unit's
     * type down to it, whether the field is non-null and how many lists wrap it, the columns it
     * binds, the key columns its node id packs in key order, the origin of each path that meets
     * one of its needs, the side its field is fetched on with the producer's kind or the reader's
     * way of reading, the type it returns and whether that type is table-bound, whether the field
     * carries {@code @pivot} and what the store states it reads, null where it states nothing,
     * whether it is a nesting field, its fields read off its parent's row, its join path's steps
     * in order, the type owning the name a projection writes for it where that is not shared
     * (an interface a discriminated participant's field is declared by, else the participant),
     * whether that owner is the participant itself, so no other participant's projection writes the
     * name and the read is the participant's alone, what
     * it states about reading it as a list, null where it states no order, what it states about
     * reading it as a single child, the occurrences nested beneath it in the order their fields
     * are declared, for a nesting field that can be absent, when it is, null where it never is, and
     * the expressions an {@code @externalField} is computed by, one per table its values are rows of,
     * and for a {@code @construct} occurrence the values its record holds, in the record's order,
     * empty for every other.
     */
    public record Arm(String coordinate, List<String> chain, boolean nonNull, int listDepth,
                      List<Column> columns, List<Column> nodeKeys, List<String> pathOrigins, String side,
                      String producerKind, String reads, String targetType, boolean targetTable,
                      boolean pivoted, PivotQuery.Pivot pivot, boolean nesting, List<Step> steps, String aliasOwner,
                      boolean participantOwned, List<Column> liftColumns,
                      ListRead list, SingleRead single, List<Arm> nested, Absence absence,
                      List<Expression> expressions, List<Slot> slots) {
        public Arm {
            Objects.requireNonNull(coordinate, "coordinate");
            chain = List.copyOf(chain);
            columns = List.copyOf(columns);
            nodeKeys = List.copyOf(nodeKeys);
            pathOrigins = List.copyOf(pathOrigins);
            steps = List.copyOf(steps);
            liftColumns = List.copyOf(liftColumns);
            nested = List.copyOf(nested);
            expressions = List.copyOf(expressions);
            slots = List.copyOf(slots);
        }

        /** Whether it reaches a type a {@code @construct} builds, so its fetcher builds the type's record of its slots. */
        public boolean construct() {
            return !slots.isEmpty();
        }

        /** The field's name, the last step of its chain. */
        public String field() {
            return chain.get(chain.size() - 1);
        }
    }

    /** One table-bound type's unit: the type, the table its rows are, and its own fields' occurrences. */
    public record Unit(String type, KeyedTables.Table table, TableKey key, List<Arm> arms) {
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
        var tables = new LinkedHashMap<String, KeyedTables.Table>();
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
                tables.put(r.value1(), new KeyedTables.Table(r.value2(), r.value3(), r.value4(), r.value5(), r.value6()));
                tableKeys.put(r.value1(), new TableKey(r.value7(), r.value8(), r.value2()));
            });

        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var fe = GRAPHITRON_FETCHER;
        var pr = GRAPHITRON_PRODUCER;
        var rd = GRAPHITRON_OCCURRENCE_READER;
        var target = GRAPHITRON_TABLETYPE.as("target");
        var pv = GRAPHQL_DIRECTIVE_APPLICATION;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var on = GRAPHITRON_OCCURRENCE_NODE_ID;
        var fk = GRAPHITRON_OCCURRENCE_FOREIGN_NODE_ID_COLUMN;
        var sf = GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
        var ci = GRAPHITRON_CONSTRUCTED_NODE_ID;
        var ns = GRAPHITRON_OCCURRENCE_NESTING;
        var p = GRAPHITRON_PATH;
        var c = SQL_COLUMN;
        var ex = GRAPHITRON_OCCURRENCE_EXPRESSION;
        var cm = GRAPHITRON_OCCURRENCE_CALL_METHOD;
        // A constructed node's own id packs its key slots' columns as a foreign id does, each the column
        // of the parent's row filling the slot, by occurrence.
        var constructedKeys = new LinkedHashMap<String, List<Column>>();
        store.dsl()
            .select(sf.COORDINATE, sf.TABLE_SOURCE_NAME, sf.TABLE_SCHEMA, sf.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(sf)
            .join(o).on(o.GRAPH_NAME.eq(sf.GRAPH_NAME), o.COORDINATE.eq(sf.COORDINATE))
            .join(ci).on(ci.GRAPH_NAME.eq(o.GRAPH_NAME), ci.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(c).on(c.SOURCE_NAME.eq(sf.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(sf.TABLE_SCHEMA),
                c.TABLE_NAME.eq(sf.TABLE_NAME), c.COLUMN_NAME.eq(sf.COLUMN_NAME))
            .where(sf.GRAPH_NAME.eq(store.graphName()))
            .orderBy(sf.COORDINATE, sf.POSITION)
            .forEach(r -> constructedKeys.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(column(r.value2(), r.value3(), r.value4(), r.value5(), r.value6())));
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
                    pv.COORDINATE.eq(f.COORDINATE), pv.DIRECTIVE_NAME.eq("pivot"))),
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
                    .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column))),
                // An @externalField's method under its call at each table its values are rows of.
                multiset(select(ex.BOUND, cm.METHOD_CLASS_NAME, cm.METHOD_NAME)
                    .from(ex)
                    .join(cm).on(cm.GRAPH_NAME.eq(ex.GRAPH_NAME), cm.COORDINATE.eq(ex.COORDINATE), cm.CALL.eq(ex.CALL))
                    .where(ex.GRAPH_NAME.eq(o.GRAPH_NAME), ex.COORDINATE.eq(o.COORDINATE))
                    .orderBy(ex.BOUND))
                    .convertFrom(rs -> rs.map(Records.mapping(Expression::new))))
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
                !r.value9().isEmpty() ? r.value9() : !r.value21().isEmpty() ? r.value21()
                    : constructedKeys.getOrDefault(r.value1(), List.of()), r.value10(), r.value11(),
                r.value12(), r.value13(), r.value14(), r.value15() != null, Boolean.TRUE.equals(r.value16()),
                Boolean.TRUE.equals(r.value17()), r.value18(), r.value19().name(), r.value19().participant(),
                r.value20(), r.value22())));

        var lists = lists(store);
        var singles = singles(store);
        var absences = absences(store);
        var slots = slots(store);
        var pivots = PivotQuery.read(store);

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
                arms(starts.getOrDefault(type, List.of()), List.of(), children, lists, singles, absences, slots, pivots)));
        }
        return units;
    }

    /** What {@link #reaches} names the entity dispatch by, which selects a federated entity's rows by its key. */
    public static final String ENTITY_DISPATCH = "_entities";

    /**
     * What hands each table-bound type's rows to its {@code $project}, by the type: every occurrence
     * of a field returning the type, itself or as a member of a union or interface the field returns,
     * by its coordinate, a connection's node level by the connection's, whose read hands it its rows
     * ({@code graphitron_field_position}), and, for a type federation resolves by a key, {@link #ENTITY_DISPATCH}. A type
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
        // A connection's node level is handed its rows by the read of the connection: a nodes field
        // hangs under the connection, an edge's node under the edges field under it.
        var fp = GRAPHITRON_FIELD_POSITION;
        var edges = GRAPHITRON_OCCURRENCE.as("edges");
        var reader = when(fp.POSITION.eq("NODES"), o.PARENT_COORDINATE)
            .when(fp.POSITION.eq("NODE"), edges.PARENT_COORDINATE)
            .otherwise(o.COORDINATE).as("reader");
        store.dsl().selectDistinct(reader, ft.TARGET_TYPE_NAME)
            .from(o)
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .leftJoin(fp).on(fp.GRAPH_NAME.eq(f.GRAPH_NAME), fp.TYPE_NAME.eq(f.TYPE_NAME), fp.FIELD_NAME.eq(f.FIELD_NAME),
                fp.POSITION.in("NODE", "NODES"))
            .leftJoin(edges).on(edges.GRAPH_NAME.eq(o.GRAPH_NAME), edges.COORDINATE.eq(o.PARENT_COORDINATE))
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD"))
            .orderBy(field(name("reader")))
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
                                  Map<String, Absence> absences, Map<String, List<Slot>> slots,
                                  Map<String, PivotQuery.Pivot> pivots) {
        return facts.stream()
            .sorted(Comparator.comparingInt(Fact::ordinal).thenComparing(Fact::coordinate))
            .map(fact -> {
                var chain = new ArrayList<>(above);
                chain.add(fact.name());
                return new Arm(fact.coordinate(), chain, fact.nonNull(), fact.listDepth(), fact.columns(),
                    fact.nodeKeys(), fact.pathOrigins(), fact.side(), fact.producerKind(), fact.reads(),
                    fact.targetType(), fact.targetTable(), fact.pivoted(), pivots.get(fact.coordinate()),
                    fact.nesting(), fact.steps(), fact.aliasOwner(),
                    fact.participantOwned(), fact.liftColumns(), lists.get(fact.coordinate()),
                    singles.getOrDefault(fact.coordinate(), NOT_NARROWED),
                    arms(children.getOrDefault(fact.coordinate(), List.of()), chain, children, lists, singles,
                        absences, slots, pivots),
                    absences.get(fact.coordinate()), fact.expressions(),
                    slots.getOrDefault(fact.coordinate(), List.of()));
            })
            .toList();
    }

    /**
     * Each list occurrence's read: the tables it binds, the dispatch it picks its order by
     * ({@link OrderDispatchQuery}), and whether an argument besides the one picking it or a
     * {@code @condition} narrows it. A list read inline takes no choice, which
     * ORDER_CHOICE_ON_INLINE_LIST refuses.
     */
    private static Map<String, ListRead> lists(StoreHandle store) {
        var ch = GRAPHITRON_OCCURRENCE_ORDERING_CHOICE;
        var og = GRAPHITRON_OCCURRENCE_ORDERING;
        var bt = GRAPHITRON_OCCURRENCE_BINDING_TABLE;
        var bounds = new LinkedHashMap<String, Set<String>>();
        store.dsl()
            .selectDistinct(ch.COORDINATE, bt.BOUND)
            .from(ch)
            .join(og).on(og.GRAPH_NAME.eq(ch.GRAPH_NAME), og.COORDINATE.eq(ch.COORDINATE))
            .join(bt).on(bt.GRAPH_NAME.eq(ch.GRAPH_NAME), bt.COORDINATE.eq(ch.COORDINATE))
            .where(ch.GRAPH_NAME.eq(store.graphName()))
            .orderBy(ch.COORDINATE, bt.BOUND)
            .forEach(row -> bounds.computeIfAbsent(row.value1(), x -> new LinkedHashSet<>()).add(row.value2()));
        var dispatches = OrderDispatchQuery.read(store);

        // An argument besides the one picking the order, or a @condition at the occurrence, narrows it.
        var o = GRAPHITRON_OCCURRENCE;
        var cond = GRAPHITRON_OCCURRENCE_CONDITION;
        var narrowed = new HashSet<String>();
        store.dsl()
            .select(o.PARENT_COORDINATE)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD_ARGUMENT"))
            .and(notExists(selectOne().from(ch).join(og).on(og.GRAPH_NAME.eq(ch.GRAPH_NAME),
                    og.COORDINATE.eq(ch.COORDINATE))
                .where(ch.GRAPH_NAME.eq(o.GRAPH_NAME), ch.COORDINATE.eq(o.PARENT_COORDINATE),
                    ch.KIND.eq("ENUM_VALUE"), og.ARGUMENT_COORDINATE.eq(o.COORDINATE))))
            .union(select(cond.COORDINATE).from(cond).where(cond.GRAPH_NAME.eq(store.graphName())))
            .forEach(row -> narrowed.add(row.value1()));

        var lists = new LinkedHashMap<String, ListRead>();
        bounds.forEach((coordinate, bound) -> lists.put(coordinate,
            new ListRead(List.copyOf(bound), dispatches.get(coordinate), narrowed.contains(coordinate))));
        return lists;
    }

    /**
     * Each nesting occurrence that can be absent, by its coordinate: its mode, and the members taking
     * part, each with its proof and, a {@code COLUMNS} member, its parent-row columns in their catalog
     * order.
     */
    private static Map<String, Absence> absences(StoreHandle store) {
        var ac = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        var c = SQL_COLUMN;
        var columns = new LinkedHashMap<String, List<Column>>();
        store.dsl()
            .select(ac.COORDINATE, ac.TABLE_SOURCE_NAME, ac.TABLE_SCHEMA, ac.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(ac)
            .join(c).on(c.SOURCE_NAME.eq(ac.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(ac.TABLE_SCHEMA),
                c.TABLE_NAME.eq(ac.TABLE_NAME), c.COLUMN_NAME.eq(ac.COLUMN_NAME))
            .where(ac.GRAPH_NAME.eq(store.graphName()))
            .orderBy(ac.COORDINATE, c.ORDINAL)
            .forEach(row -> columns.computeIfAbsent(row.value1(), x -> new ArrayList<>())
                .add(column(row.value2(), row.value3(), row.value4(), row.value5(), row.value6())));
        var pm = GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var na = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        var members = new LinkedHashMap<String, Map<String, Member>>();
        store.dsl()
            .select(pm.NESTING_COORDINATE, pm.COORDINATE, pm.PROOF)
            .from(pm)
            .join(na).on(na.GRAPH_NAME.eq(pm.GRAPH_NAME), na.COORDINATE.eq(pm.NESTING_COORDINATE))
            .join(o).on(o.GRAPH_NAME.eq(pm.GRAPH_NAME), o.COORDINATE.eq(pm.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            // A VALUES proof is a member of a construct under a service's object, which reads accessors
            // rather than parent-row columns; ConstructEmission reads those.
            .where(pm.GRAPH_NAME.eq(store.graphName()), pm.PROOF.in("COLUMNS", "NESTING"),
                na.MODE.eq("ALL").or(f.NON_NULL))
            .orderBy(pm.NESTING_COORDINATE, pm.COORDINATE)
            .forEach(row -> members.computeIfAbsent(row.value1(), x -> new LinkedHashMap<>())
                .put(row.value2(), new Member(row.value3(), columns.getOrDefault(row.value2(), List.of()))));
        var absences = new LinkedHashMap<String, Absence>();
        store.dsl()
            .select(na.COORDINATE, na.MODE)
            .from(na)
            .where(na.GRAPH_NAME.eq(store.graphName()))
            .orderBy(na.COORDINATE)
            .forEach(row -> absences.put(row.value1(),
                new Absence(row.value2(), members.getOrDefault(row.value1(), Map.of()))));
        return absences;
    }

    /** A single child nothing looks up or narrows. */
    private static final SingleRead NOT_NARROWED = new SingleRead(List.of(), false);

    /**
     * Each occurrence's lookup keys, landing where {@code graphitron_occurrence_lookup_key_landing}
     * states, and whether an argument that is no key or a {@code @condition} narrows it. Read for every
     * occurrence; the emitter reads it only for a single child.
     */
    private static Map<String, SingleRead> singles(StoreHandle store) {
        var lk = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var la = GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
        var ko = GRAPHITRON_OCCURRENCE.as("ko");
        var ao = GRAPHITRON_OCCURRENCE.as("ao");
        var a = GRAPHITRON_ARGUMENT;
        var c = SQL_COLUMN;
        var cv = GRAPHITRON_OCCURRENCE_COLUMN_CONVERSION;
        var ni = GRAPHITRON_OCCURRENCE_NODE_ID;
        var nc = SQL_COLUMN.as("nc");
        var gn = GRAPHITRON_NODE;
        var nt = SQL_TABLE.as("nt");
        var ns = SQL_SCHEMA.as("ns");
        var kc = GRAPHITRON_BINDING_CLAIM_CONTAINER;
        var cl = GRAPHITRON_BINDING_CLAIM;
        // One row per key position, in key order: the landing column, and for a node id the key column
        // it decodes from on its node's own table.
        record Position(String coordinate, String keyCoordinate, String kind, String argument, String field,
                        Column landing, String bindingType, String conversion, String nodeType, String typeId,
                        String tablesClass, String tableField, String recordClass, String keyJavaName,
                        String container) {}
        var positions = new ArrayList<Position>();
        store.dsl()
            .select(la.COORDINATE, la.KEY_COORDINATE, la.KEY_KIND, a.ARGUMENT_NAME,
                when(lk.FIELD_ORDINAL.ge(0), ko.NAME), la.TABLE_SOURCE_NAME, la.TABLE_SCHEMA, la.TABLE_NAME,
                c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, cv.CONVERSION, la.NODE_TYPE_NAME,
                coalesce(gn.TYPE_ID, la.NODE_TYPE_NAME), ns.TABLES_CLASS_FQN, nt.JOOQ_NAME, nt.RECORD_CLASS_FQN,
                nc.JOOQ_NAME, cl.NAMED)
            .from(la)
            .join(lk).on(lk.GRAPH_NAME.eq(la.GRAPH_NAME), lk.COORDINATE.eq(la.COORDINATE), lk.BOUND.eq(la.BOUND),
                lk.KEY_COORDINATE.eq(la.KEY_COORDINATE))
            .join(ko).on(ko.GRAPH_NAME.eq(la.GRAPH_NAME), ko.COORDINATE.eq(la.KEY_COORDINATE))
            .join(ao).on(ao.GRAPH_NAME.eq(ko.GRAPH_NAME), ao.COORDINATE.eq(ko.ARGUMENT_COORDINATE))
            .join(a).on(a.GRAPH_NAME.eq(ao.GRAPH_NAME), a.COORDINATE.eq(ao.ELEMENT_COORDINATE))
            .join(c).on(c.SOURCE_NAME.eq(la.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(la.TABLE_SCHEMA),
                c.TABLE_NAME.eq(la.TABLE_NAME), c.COLUMN_NAME.eq(la.COLUMN_NAME))
            .leftJoin(cv).on(cv.GRAPH_NAME.eq(la.GRAPH_NAME), cv.COORDINATE.eq(la.KEY_COORDINATE),
                cv.BOUND.eq(la.KEY_BOUND), la.KEY_KIND.eq("COLUMN"))
            .leftJoin(ni).on(ni.GRAPH_NAME.eq(la.GRAPH_NAME), ni.COORDINATE.eq(la.KEY_COORDINATE),
                ni.NODE_TYPE_NAME.eq(la.NODE_TYPE_NAME), ni.BOUND.eq(la.KEY_BOUND), ni.POSITION.eq(la.POSITION))
            .leftJoin(nc).on(nc.SOURCE_NAME.eq(ni.TABLE_SOURCE_NAME), nc.TABLE_SCHEMA.eq(ni.TABLE_SCHEMA),
                nc.TABLE_NAME.eq(ni.TABLE_NAME), nc.COLUMN_NAME.eq(ni.COLUMN_NAME))
            .leftJoin(nt).on(nt.SOURCE_NAME.eq(ni.TABLE_SOURCE_NAME), nt.TABLE_SCHEMA.eq(ni.TABLE_SCHEMA),
                nt.TABLE_NAME.eq(ni.TABLE_NAME))
            .leftJoin(ns).on(ns.SOURCE_NAME.eq(nt.SOURCE_NAME), ns.TABLE_SCHEMA.eq(nt.TABLE_SCHEMA))
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(la.GRAPH_NAME), gn.TYPE_NAME.eq(la.NODE_TYPE_NAME))
            .leftJoin(kc).on(kc.GRAPH_NAME.eq(ko.GRAPH_NAME), kc.COORDINATE.eq(ko.ELEMENT_COORDINATE))
            .leftJoin(cl).on(cl.GRAPH_NAME.eq(kc.GRAPH_NAME), cl.COORDINATE.eq(kc.COORDINATE), cl.KIND.eq(kc.KIND),
                cl.CLAIMER.eq(kc.CLAIMER))
            .where(la.GRAPH_NAME.eq(store.graphName()))
            .orderBy(la.COORDINATE, lk.ARGUMENT_ORDINAL, lk.FIELD_ORDINAL, la.POSITION)
            .forEach(r -> positions.add(new Position(r.value1(), r.value2(), r.value3(), r.value4(), r.value5(),
                column(r.value6(), r.value7(), r.value8(), r.value9(), r.value10()), r.value11(), r.value12(),
                r.value13(), r.value14(), r.value15(), r.value16(), r.value17(), r.value18(), r.value19())));
        var keys = new LinkedHashMap<String, List<LookupKey>>();
        for (int i = 0; i < positions.size(); ) {
            var first = positions.get(i);
            int j = i;
            while (j < positions.size() && positions.get(j).coordinate().equals(first.coordinate())
                    && positions.get(j).keyCoordinate().equals(first.keyCoordinate())) {
                j++;
            }
            var key = positions.subList(i, j);
            LookupKey read;
            if ("COLUMN".equals(first.kind())) {
                if (first.conversion() == null) {
                    throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                        + first.keyCoordinate() + " a column key of " + first.coordinate() + " and no conversion of"
                        + " its value onto the column");
                }
                read = new LookupKey.ColumnKey(first.argument(), first.field(), first.landing(), first.bindingType(),
                    first.conversion());
            } else {
                if (first.recordClass() == null || key.stream().anyMatch(p -> p.keyJavaName() == null)) {
                    throw new IllegalStateException("Graphitron generator bug (lookup key): the store states "
                        + first.keyCoordinate() + " a node id key of " + first.coordinate() + " on a node whose"
                        + " table has no generated record or key column");
                }
                read = new LookupKey.NodeIdKey(first.argument(), first.field(),
                    new NodeIdDecodeQuery.Decode(first.nodeType(), first.typeId(), first.tablesClass(),
                        first.tableField(), first.recordClass(), key.stream().map(Position::keyJavaName).toList()),
                    key.stream().map(Position::landing).toList(), java.util.Optional.ofNullable(first.container()));
            }
            keys.computeIfAbsent(first.coordinate(), x -> new ArrayList<>()).add(read);
            i = j;
        }

        // An argument that is no key's, itself or by a field of the input object it takes, or a
        // @condition at the occurrence, narrows it.
        var o = GRAPHITRON_OCCURRENCE;
        var cond = GRAPHITRON_OCCURRENCE_CONDITION;
        var l = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var lo = GRAPHITRON_OCCURRENCE.as("lo");
        var narrowed = new HashSet<String>();
        store.dsl()
            .select(o.PARENT_COORDINATE)
            .from(o)
            .where(o.GRAPH_NAME.eq(store.graphName()), o.KIND.eq("FIELD_ARGUMENT"))
            .and(notExists(selectOne().from(l)
                .join(lo).on(lo.GRAPH_NAME.eq(l.GRAPH_NAME), lo.COORDINATE.eq(l.KEY_COORDINATE))
                .where(l.GRAPH_NAME.eq(o.GRAPH_NAME), l.COORDINATE.eq(o.PARENT_COORDINATE),
                    lo.ARGUMENT_COORDINATE.eq(o.COORDINATE))))
            .union(select(cond.COORDINATE).from(cond).where(cond.GRAPH_NAME.eq(store.graphName())))
            .forEach(row -> narrowed.add(row.value1()));

        var singles = new LinkedHashMap<String, SingleRead>();
        var coordinates = new LinkedHashSet<String>();
        coordinates.addAll(keys.keySet());
        coordinates.addAll(narrowed);
        for (var coordinate : coordinates) {
            singles.put(coordinate, new SingleRead(keys.getOrDefault(coordinate, List.of()),
                narrowed.contains(coordinate)));
        }
        return singles;
    }

    /**
     * The occurrence's join path steps in path order, each with the column pairs it joins on and
     * the condition method stated for it, the one overload taking the step's two tables.
     */
    private static Field<List<Step>> steps(Field<String> graph, Field<String> coordinate) {
        var js = GRAPHITRON_JOIN_PATH_STEP;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var st = SQL_TABLE;
        var ss = SQL_SCHEMA;
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        var sm = GRAPHITRON_JOIN_PATH_STEP_METHOD;
        return multiset(
            select(js.POSITION, js.FROM_SOURCE_NAME, js.FROM_SCHEMA, js.FROM_TABLE, js.TO_SOURCE_NAME, js.TO_SCHEMA,
                    js.TO_TABLE, ss.TABLES_CLASS_FQN, st.JOOQ_NAME, st.CLASS_FQN,
                    multiset(select(fc.JOOQ_NAME, tc.JOOQ_NAME, fc.BINDING_TYPE, tc.BINDING_TYPE)
                        .from(sc)
                        .join(fc).on(fc.SOURCE_NAME.eq(sc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(sc.FROM_SCHEMA),
                            fc.TABLE_NAME.eq(sc.FROM_TABLE), fc.COLUMN_NAME.eq(sc.FROM_COLUMN))
                        .join(tc).on(tc.SOURCE_NAME.eq(sc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(sc.TO_SCHEMA),
                            tc.TABLE_NAME.eq(sc.TO_TABLE), tc.COLUMN_NAME.eq(sc.TO_COLUMN))
                        .where(sc.GRAPH_NAME.eq(js.GRAPH_NAME), sc.COORDINATE.eq(js.COORDINATE),
                            sc.TARGET_TYPE.eq(js.TARGET_TYPE), sc.POSITION.eq(js.POSITION))
                        .orderBy(sc.ORDINAL))
                        .convertFrom(rs -> rs.map(Records.mapping(Pair::new))),
                    multiset(select(sm.METHOD_CLASS_NAME, sm.METHOD_NAME).from(sm)
                        .where(sm.GRAPH_NAME.eq(js.GRAPH_NAME), sm.COORDINATE.eq(js.COORDINATE),
                            sm.TARGET_TYPE.eq(js.TARGET_TYPE), sm.POSITION.eq(js.POSITION)))
                        .convertFrom(rs -> rs.map(Records.mapping(StepMethod::new))))
                .from(js)
                .join(st).on(st.SOURCE_NAME.eq(js.TO_SOURCE_NAME), st.TABLE_SCHEMA.eq(js.TO_SCHEMA),
                    st.TABLE_NAME.eq(js.TO_TABLE))
                .join(ss).on(ss.SOURCE_NAME.eq(st.SOURCE_NAME), ss.TABLE_SCHEMA.eq(st.TABLE_SCHEMA))
                .where(js.GRAPH_NAME.eq(graph), js.COORDINATE.eq(coordinate))
                .orderBy(js.POSITION))
            .convertFrom(rs -> rs.map(r -> new Step(r.value1(),
                new TableKey(r.value2(), r.value3(), r.value4()), new TableKey(r.value5(), r.value6(), r.value7()),
                r.value8(), r.value9(), r.value10(), r.value11(), method(r.value12()))));
    }

    /**
     * The one condition method stated for a step, or null where none is: the store states at most one
     * overload per step, the one taking the step's two tables.
     */
    private static StepMethod method(List<StepMethod> methods) {
        if (methods.size() > 1) {
            throw new IllegalStateException("Graphitron model bug (projection): a join path step states "
                + methods.size() + " condition methods, " + methods);
        }
        return methods.isEmpty() ? null : methods.get(0);
    }

    /**
     * The type owning the name a projection writes for a field, null where it is shared, and whether
     * that type is the participant declaring the field: one row, so the two cannot disagree.
     */
    private record Owner(String name, boolean participant) {}

    /**
     * The type owning the name a projection writes for the field, null where it is shared: for a
     * participant a discriminated interface tells apart by a column, the interface declaring the
     * field where one does, else the participant itself, so participants selected into one row
     * write an interface's field under one name and their own under names of their own. Beside it,
     * whether the owner is the participant itself: true exactly where no interface declares the
     * field, so no other participant's projection writes its name.
     */
    private static SelectField<Owner> aliasOwner(Field<String> graph, Field<String> type, Field<String> field) {
        Field<String> byInterface = field(declaringInterface(graph, type, field));
        return row(when(foldedParticipant(graph, type), coalesce(byInterface, type)),
                field(foldedParticipant(graph, type).and(byInterface.isNull())))
            .mapping((name, participant) -> new Owner(name, Boolean.TRUE.equals(participant)));
    }

    /**
     * The type owning the name a projection writes for {@code type.field}, null where it is shared, as
     * {@link #aliasOwner} states it: the same answer, for a reader that writes or reads one such name
     * beside the projection.
     */
    static Field<String> aliasOwnerName(Field<String> graph, Field<String> type, Field<String> field) {
        return when(foldedParticipant(graph, type), coalesce(field(declaringInterface(graph, type, field)), type));
    }

    /**
     * Whether {@code type} is a participant a discriminated interface tells apart by a column of the
     * table it sits on itself, so its projection is folded into one select list with its siblings'.
     * A participant on a table of its own is read off its own row, which no sibling's projection
     * shares, so it writes the shared names.
     */
    private static org.jooq.Condition foldedParticipant(Field<String> graph, Field<String> type) {
        var pa = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        return exists(selectOne().from(pa)
            .where(pa.GRAPH_NAME.eq(graph), pa.PARTICIPANT_TYPE.eq(type), pa.RECOGNIZED_BY.eq("DISCRIMINATOR"),
                sameTable(pa)));
    }

    /** The participant row's table is the interface's own. */
    private static org.jooq.Condition sameTable(no.sikt.graphitron.model.tables.GraphitronOccurrenceParticipant pa) {
        return pa.TABLE_SOURCE_NAME.eq(pa.BASE_SOURCE_NAME).and(pa.TABLE_SCHEMA.eq(pa.BASE_SCHEMA))
            .and(pa.TABLE_NAME.eq(pa.BASE_NAME));
    }

    /**
     * The first, by name, of the discriminated interfaces folding {@code type} into their select list
     * that declare {@code field}.
     */
    private static org.jooq.Select<? extends org.jooq.Record1<String>> declaringInterface(Field<String> graph,
            Field<String> type, Field<String> field) {
        var pa = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var po = GRAPHITRON_OCCURRENCE.as("po");
        var pf = GRAPHITRON_FIELD.as("pf");
        var pft = GRAPHITRON_FIELD_TARGET.as("pft");
        var declared = GRAPHITRON_FIELD.as("declared");
        return select(min(pft.TARGET_TYPE_NAME))
            .from(pa)
            .join(po).on(po.GRAPH_NAME.eq(pa.GRAPH_NAME), po.COORDINATE.eq(pa.COORDINATE))
            .join(pf).on(pf.GRAPH_NAME.eq(po.GRAPH_NAME), pf.COORDINATE.eq(po.ELEMENT_COORDINATE))
            .join(pft).on(pft.GRAPH_NAME.eq(pf.GRAPH_NAME), pft.TYPE_NAME.eq(pf.TYPE_NAME),
                pft.FIELD_NAME.eq(pf.FIELD_NAME))
            .join(declared).on(declared.GRAPH_NAME.eq(pft.GRAPH_NAME), declared.TYPE_NAME.eq(pft.TARGET_TYPE_NAME),
                declared.FIELD_NAME.eq(field))
            .where(pa.GRAPH_NAME.eq(graph), pa.PARTICIPANT_TYPE.eq(type), pa.RECOGNIZED_BY.eq("DISCRIMINATOR"),
                sameTable(pa));
    }

    /**
     * The columns of the parent's row a child producer's lift is keyed on, in key order, as the store
     * states them ({@code graphitron_occurrence_source_key_column}): the column each key value is
     * read off, whatever table the producer's result is of.
     */
    private static Field<List<Column>> liftColumns(Field<String> graph, Field<String> coordinate) {
        var lc = GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
        var col = SQL_COLUMN;
        return multiset(
            select(col.SOURCE_NAME, col.TABLE_SCHEMA, col.TABLE_NAME, col.COLUMN_NAME, col.JOOQ_NAME)
                .from(lc)
                .join(col).on(col.SOURCE_NAME.eq(lc.READ_SOURCE_NAME), col.TABLE_SCHEMA.eq(lc.READ_SCHEMA),
                    col.TABLE_NAME.eq(lc.READ_TABLE), col.COLUMN_NAME.eq(lc.READ_COLUMN))
                .where(lc.GRAPH_NAME.eq(graph), lc.COORDINATE.eq(coordinate))
                .orderBy(lc.KEY_POSITION))
            .convertFrom(rs -> rs.map(Records.mapping(ProjectionQuery::column)));
    }

    /**
     * The slots of each nesting occurrence of a type a construct builds, by the occurrence, a construct's
     * own or a plain nesting field's: the components of the type's record, each with the column of the
     * parent's row its fields' fills name, in the record's order. Several fields reading one slot are
     * filled by one column, so each slot is one row.
     */
    private static Map<String, List<Slot>> slots(StoreHandle store) {
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        var cc = GRAPHITRON_CONSTRUCT_COMPONENT;
        var m = GRAPHITRON_OCCURRENCE.as("slot_occurrence");
        var fc = GRAPHITRON_OCCURRENCE_SLOT_FILL_COLUMN;
        var es = GRAPHITRON_ELEMENT_SLOT;
        var c = SQL_COLUMN;
        var slots = new LinkedHashMap<String, List<Slot>>();
        store.dsl()
            .selectDistinct(n.COORDINATE, cc.SLOT, cc.POSITION, cc.JAVA_TYPE, fc.TABLE_SOURCE_NAME, fc.TABLE_SCHEMA,
                fc.TABLE_NAME, c.COLUMN_NAME, c.JOOQ_NAME)
            .from(n)
            .join(cc).on(cc.GRAPH_NAME.eq(n.GRAPH_NAME), cc.TYPE_NAME.eq(n.TARGET_TYPE))
            .join(m).on(m.GRAPH_NAME.eq(n.GRAPH_NAME), m.PARENT_COORDINATE.eq(n.COORDINATE))
            .join(fc).on(fc.GRAPH_NAME.eq(m.GRAPH_NAME), fc.COORDINATE.eq(m.COORDINATE))
            .join(es).on(es.GRAPH_NAME.eq(m.GRAPH_NAME), es.COORDINATE.eq(m.ELEMENT_COORDINATE),
                es.POSITION.eq(fc.POSITION), es.SPELLING.eq(cc.SLOT))
            .join(c).on(c.SOURCE_NAME.eq(fc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(fc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(fc.TABLE_NAME), c.COLUMN_NAME.eq(fc.COLUMN_NAME))
            .where(n.GRAPH_NAME.eq(store.graphName()))
            .orderBy(n.COORDINATE, cc.POSITION)
            .forEach(r -> slots.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                .add(new Slot(r.value2(), r.value3(), r.value4(),
                    column(r.value5(), r.value6(), r.value7(), r.value8(), r.value9()))));
        return slots;
    }

    private static Column column(String source, String schema, String table, String column, String javaName) {
        return new Column(new TableKey(source, schema, table), column, javaName);
    }

    /** One occurrence's facts as read, before the unit's tree is built. */
    private record Fact(String coordinate, String parent, String name, String declaringType, boolean nonNull,
                        int listDepth, int ordinal, List<Column> columns, List<Column> nodeKeys,
                        List<String> pathOrigins, String side, String producerKind, String reads,
                        String targetType, boolean targetTable, boolean pivoted, boolean nesting,
                        List<Step> steps, String aliasOwner, boolean participantOwned, List<Column> liftColumns,
                        List<Expression> expressions) {}
}

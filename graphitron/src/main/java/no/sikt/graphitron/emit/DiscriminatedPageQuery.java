package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.ForeignKeyRef;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_CROSS_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INTERFACE_SHARED_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOINED_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_STEP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static org.jooq.impl.DSL.or;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

/**
 * The discriminated root page's query: for every query-root read whose rows a column of one table
 * tells apart, what the page reads off that table and what it hands each participant. One base, many
 * views: this is the page's own read of the participant facts, beside the lift's
 * ({@link DiscriminatedQuery}) and the participant lookup's ({@link ParticipantLookupQuery}).
 *
 * <p>Per root it states the discriminating column, each participant on the shared table with its
 * value and the fields it reads one step off that table, each participant on a table of its own with
 * its value, its lookup and the fields the page row answers for it, and the fields of the interface the
 * participants answer under one alias. A participant on a table of its own is looked up after the page
 * by the key its join covers ({@code graphitron_participant_detail_join}); the page row answers two
 * kinds of its fields, which the lookup then leaves out:
 * <ul>
 * <li>a field read off the base row ({@code graphitron_occurrence_page_resident}) whose one column is
 * a column of the base and whose type is a scalar or an enum, under the name its fetcher reads it by,
 * the shared result-key alias or its owner's ({@link ProjectionQuery});
 * <li>a field with no path reading a column of the participant's table that the join's foreign key
 * pairs with a column of the base: the two hold one value wherever the participant row exists, and
 * the base's is there where it does not.
 * </ul>
 * Any other page-resident field is the lookup's to read, off the participant's row through its path.
 *
 * <p>A root none of whose participants a discriminator tells apart is none of these; one mixing the
 * two is {@link RootQuery.Reason#POLYMORPHIC}; and one whose column, a participant's table or a
 * participant's cross column the catalog does not state whole is {@link RootQuery.Reason#NOT_ONE_TABLE}.
 */
public final class DiscriminatedPageQuery {

    private DiscriminatedPageQuery() {}

    /**
     * A participant on a table of its own: its type and value, the lookup it is read by, whose
     * page-resident names are exactly the fields the page row answers, and those fields.
     */
    public record Detail(String typeName, String value, ParticipantLookupQuery.Row lookup, List<PageRead> reads) {
        public Detail {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(lookup, "lookup");
            reads = List.copyOf(reads);
        }
    }

    /** A field of a participant on a table of its own that the page row answers, off one base column. */
    public sealed interface PageRead {
        String fieldName();

        ColumnRef baseColumn();

        /**
         * A field read off the base row through the participant's join, answered under
         * {@code aliasPrefix} and the field's result key, the name its fetcher reads.
         */
        record Resident(String fieldName, ColumnRef baseColumn, String aliasPrefix) implements PageRead {}

        /**
         * A column of the participant's table its join pairs with {@code baseColumn}, answered under the
         * participant table's own column, which its fetcher reads.
         */
        record JoinColumn(String fieldName, ColumnRef baseColumn, ColumnRef column) implements PageRead {}
    }

    /**
     * Whether the page read takes {@code root}: the one admission predicate every site deciding a
     * root reads. A query root over a discriminated table the store states whole, a list, one record
     * or a connection's page, but a lookup, which the store refuses as
     * {@code LOOKUP_DISCRIMINATED_UNSUPPORTED}, and a faceted connection, which the store refuses as
     * {@code FACETED_DISCRIMINATED_ROOT_UNSUPPORTED}.
     */
    public static boolean admits(RootQuery.Emitted root) {
        return root.discriminated() != null && !root.faceted() && root.keys().isEmpty() && root.routine() == null;
    }

    /** A root's participants, or the reason the store does not state them whole. */
    public record Told(RootQuery.Discriminated discriminated, RootQuery.Reason reason) {}

    private record Stated(String coordinate, String type, String recognizedBy, String source, String schema,
                          String table, String base, String column, String value, String target,
                          String baseSource, String baseSchema) {}

    /** Each discriminated query-root read, by coordinate. */
    public static Map<String, Told> read(StoreHandle store) {
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var c = SQL_COLUMN;
        var graph = store.graphName();
        var byCoordinate = new LinkedHashMap<String, List<Stated>>();
        store.dsl()
            .select(x.COORDINATE, x.PARTICIPANT_TYPE, x.RECOGNIZED_BY, x.TABLE_SOURCE_NAME, x.TABLE_SCHEMA,
                x.TABLE_NAME, x.BASE_NAME, x.DISCRIMINATOR_COLUMN, x.DISCRIMINATOR_VALUE, ft.TARGET_TYPE_NAME,
                x.BASE_SOURCE_NAME, x.BASE_SCHEMA)
            .from(x)
            .join(p).on(p.GRAPH_NAME.eq(x.GRAPH_NAME), p.COORDINATE.eq(x.COORDINATE), p.START.eq("ROOT"))
            .join(o).on(o.GRAPH_NAME.eq(p.GRAPH_NAME), o.COORDINATE.eq(p.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .where(x.GRAPH_NAME.eq(graph))
            .orderBy(x.COORDINATE, x.PARTICIPANT_TYPE)
            .forEach(r -> byCoordinate.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(new Stated(r.value1(),
                r.value2(), r.value3(), r.value4(), r.value5(), r.value6(), r.value7(), r.value8(), r.value9(),
                r.value10(), r.value11(), r.value12())));
        var sf = GRAPHITRON_INTERFACE_SHARED_FIELD;
        var shared = new LinkedHashMap<String, List<String>>();
        store.dsl().select(sf.INTERFACE_TYPE, sf.FIELD_NAME).from(sf).where(sf.GRAPH_NAME.eq(graph))
            .orderBy(sf.INTERFACE_TYPE, sf.FIELD_NAME)
            .forEach(r -> shared.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(r.value2()));
        // Each participant's lookup on each base it specialises, read only where a root has one.
        java.util.function.Supplier<Map<String, ParticipantLookupQuery.Row>> lookups = memoized(() -> {
            var out = new LinkedHashMap<String, ParticipantLookupQuery.Row>();
            ParticipantLookupQuery.read(store).forEach(row ->
                out.put(row.participantType() + "@" + row.base().sqlName(), row));
            return out;
        });
        // The types whose projection reads the session.
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        java.util.function.Supplier<java.util.Set<String>> sessionTypes = memoized(() -> java.util.Set.copyOf(
            store.dsl().select(ts.TYPE_NAME).from(ts).where(ts.GRAPH_NAME.eq(graph)).fetch(ts.TYPE_NAME)));
        var out = new LinkedHashMap<String, Told>();
        byCoordinate.forEach((coordinate, stated) -> {
            if (stated.stream().noneMatch(s -> "DISCRIMINATOR".equals(s.recognizedBy()))) {
                return;
            }
            if (stated.stream().anyMatch(s -> !"DISCRIMINATOR".equals(s.recognizedBy()))) {
                out.put(coordinate, new Told(null, RootQuery.Reason.POLYMORPHIC));
                return;
            }
            var first = stated.getFirst();
            var column = store.dsl().select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(c)
                .where(c.SOURCE_NAME.eq(first.baseSource()), c.TABLE_SCHEMA.eq(first.baseSchema()),
                    c.TABLE_NAME.eq(first.base()), c.COLUMN_NAME.equalIgnoreCase(first.column()))
                .fetchOne(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()));
            if (column == null) {
                out.put(coordinate, new Told(null, RootQuery.Reason.NOT_ONE_TABLE));
                return;
            }
            var participants = new ArrayList<RootQuery.Participant>();
            var details = new ArrayList<Detail>();
            for (var s : stated) {
                if (s.table().equals(s.base())) {
                    var crosses = crossColumns(store, s.type());
                    if (crosses == null) {
                        out.put(coordinate, new Told(null, RootQuery.Reason.NOT_ONE_TABLE));
                        return;
                    }
                    participants.add(new RootQuery.Participant(s.type(), s.value(), crosses));
                } else {
                    // A participant with no join is refused as PARTICIPANT_JOIN_UNRESOLVED.
                    var lookup = lookups.get().get(s.type() + "@" + s.base());
                    if (lookup == null || lookup.key().isEmpty()) {
                        out.put(coordinate, new Told(null, RootQuery.Reason.NOT_ONE_TABLE));
                        return;
                    }
                    var reads = reads(store, s);
                    // What the page row answers, the type name among it, its discriminator telling it.
                    var answered = new java.util.TreeSet<String>();
                    reads.forEach(read -> answered.add(read.fieldName()));
                    answered.add(LiftEmitter.TYPENAME);
                    details.add(new Detail(s.type(), s.value(), new ParticipantLookupQuery.Row(lookup.participantType(),
                        lookup.base(), lookup.detail(), lookup.keyConstraint(), lookup.key(),
                        List.copyOf(answered)), reads));
                }
            }
            var types = stated.stream().map(Stated::type).toList();
            out.put(coordinate, new Told(new RootQuery.Discriminated(column, participants, details,
                shared.getOrDefault(first.target(), List.of()),
                sessionTypes.get().stream().filter(types::contains).collect(java.util.stream.Collectors.toSet())), null));
        });
        return out;
    }

    /**
     * The fields of the participant {@code s} states, on a table of its own, that the page row of its
     * base answers: its page-resident scalars read off one column of the base, and its columns the
     * join's foreign key pairs with one of the base's, each in field order.
     */
    private static List<PageRead> reads(StoreHandle store, Stated s) {
        var graph = store.graphName();
        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        var pr = GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var t = GRAPHITRON_TYPE;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var oc1 = GRAPHITRON_OCCURRENCE_COLUMN.as("oc1");
        var c = SQL_COLUMN;
        var scalar = t.KIND.in("SCALAR", "ENUM");
        var out = new ArrayList<PageRead>();
        // A page-resident scalar read off one column of the base.
        store.dsl()
            .select(f.FIELD_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                ProjectionQuery.aliasOwnerName(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME), f.ORDINAL)
            .from(pr)
            .join(o).on(o.GRAPH_NAME.eq(pr.GRAPH_NAME), o.COORDINATE.eq(pr.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(t).on(t.GRAPH_NAME.eq(f.GRAPH_NAME), t.TYPE_NAME.eq(f.NAMED_TYPE))
            .join(oc).on(oc.GRAPH_NAME.eq(pr.GRAPH_NAME), oc.COORDINATE.eq(pr.COORDINATE),
                oc.TABLE_SOURCE_NAME.eq(pr.BASE_SOURCE_NAME), oc.TABLE_SCHEMA.eq(pr.BASE_SCHEMA),
                oc.TABLE_NAME.eq(pr.BASE_TABLE))
            .join(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .where(pr.GRAPH_NAME.eq(graph), pr.PARTICIPANT_TYPE.eq(s.type()),
                pr.BASE_SOURCE_NAME.eq(s.baseSource()), pr.BASE_SCHEMA.eq(s.baseSchema()), pr.BASE_TABLE.eq(s.base()),
                scalar,
                // One column, the base's.
                notExists(selectOne().from(oc1).where(oc1.GRAPH_NAME.eq(oc.GRAPH_NAME),
                    oc1.COORDINATE.eq(oc.COORDINATE), oc1.BOUND.ne(oc.BOUND))))
            .orderBy(f.ORDINAL)
            .forEach(r -> out.add(new PageRead.Resident(r.value1(),
                new ColumnRef(r.value2(), r.value3(), r.value4(), r.value5()), ProjectionEmitter.aliasPrefix(r.value6()))));
        // A column of the participant's own table, read with no path, that the join's foreign key pairs
        // with a column of the base.
        var jp = GRAPHITRON_JOIN_PATH;
        var fc = SQL_CONSTRAINT_COLUMN.as("join_column");
        var rc = SQL_REFERENTIAL_CONSTRAINT_COLUMN;
        var bc = SQL_CONSTRAINT_COLUMN.as("referenced_column");
        var b = SQL_COLUMN.as("base_column");
        store.dsl()
            .select(f.FIELD_NAME, c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                b.COLUMN_NAME, b.JOOQ_NAME, b.BINDING_TYPE, b.DATABASE_TYPE)
            .from(j)
            .join(f).on(f.GRAPH_NAME.eq(j.GRAPH_NAME), f.TYPE_NAME.eq(j.PARTICIPANT_TYPE))
            .join(t).on(t.GRAPH_NAME.eq(f.GRAPH_NAME), t.TYPE_NAME.eq(f.NAMED_TYPE))
            .join(oc).on(oc.GRAPH_NAME.eq(f.GRAPH_NAME), oc.COORDINATE.eq(f.COORDINATE),
                oc.TABLE_SOURCE_NAME.eq(j.DETAIL_SOURCE_NAME), oc.TABLE_SCHEMA.eq(j.DETAIL_SCHEMA),
                oc.TABLE_NAME.eq(j.DETAIL_TABLE))
            .join(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .join(fc).on(fc.SOURCE_NAME.eq(j.CONSTRAINT_SOURCE_NAME), fc.TABLE_SCHEMA.eq(j.CONSTRAINT_SCHEMA),
                fc.TABLE_NAME.eq(j.CONSTRAINT_TABLE), fc.CONSTRAINT_NAME.eq(j.CONSTRAINT_NAME),
                fc.COLUMN_NAME.eq(oc.COLUMN_NAME))
            .join(rc).on(rc.SOURCE_NAME.eq(fc.SOURCE_NAME), rc.TABLE_SCHEMA.eq(fc.TABLE_SCHEMA),
                rc.TABLE_NAME.eq(fc.TABLE_NAME), rc.CONSTRAINT_NAME.eq(fc.CONSTRAINT_NAME),
                rc.POSITION.eq(fc.POSITION))
            .join(bc).on(bc.SOURCE_NAME.eq(rc.REFERENCED_SOURCE_NAME), bc.TABLE_SCHEMA.eq(rc.REFERENCED_SCHEMA),
                bc.TABLE_NAME.eq(rc.REFERENCED_TABLE), bc.CONSTRAINT_NAME.eq(rc.REFERENCED_CONSTRAINT_NAME),
                bc.POSITION.eq(rc.REFERENCED_POSITION))
            .join(b).on(b.SOURCE_NAME.eq(bc.SOURCE_NAME), b.TABLE_SCHEMA.eq(bc.TABLE_SCHEMA),
                b.TABLE_NAME.eq(bc.TABLE_NAME), b.COLUMN_NAME.eq(bc.COLUMN_NAME))
            .where(j.GRAPH_NAME.eq(graph), j.PARTICIPANT_TYPE.eq(s.type()), j.BASE_SOURCE_NAME.eq(s.baseSource()),
                j.BASE_SCHEMA.eq(s.baseSchema()), j.BASE_TABLE.eq(s.base()), scalar,
                // With no path off the participant's own table: its own column.
                notExists(selectOne().from(jp).where(jp.GRAPH_NAME.eq(f.GRAPH_NAME), jp.COORDINATE.eq(f.COORDINATE),
                    or(jp.TARGET_SOURCE_NAME.ne(j.DETAIL_SOURCE_NAME), jp.TARGET_SCHEMA.ne(j.DETAIL_SCHEMA),
                        jp.TARGET_TABLE.ne(j.DETAIL_TABLE)))),
                notExists(selectOne().from(oc1).where(oc1.GRAPH_NAME.eq(oc.GRAPH_NAME),
                    oc1.COORDINATE.eq(oc.COORDINATE), oc1.BOUND.ne(oc.BOUND))))
            .orderBy(f.ORDINAL)
            .forEach(r -> out.add(new PageRead.JoinColumn(r.value1(),
                new ColumnRef(r.value6(), r.value7(), r.value8(), r.value9()),
                new ColumnRef(r.value2(), r.value3(), r.value4(), r.value5()))));
        return out;
    }

    /**
     * A participant type's cross columns, graphitron_field_cross_column's, each with its step's column
     * pairs, the foreign key it rides, written or inferred (graphitron_join_path_step_key), and the
     * column it reads past it; {@code null} where one has no column bound past its step or rides no
     * foreign key.
     */
    static List<RootQuery.Cross> crossColumns(StoreHandle store, String type) {
        var cc = GRAPHITRON_FIELD_CROSS_COLUMN;
        var sc = GRAPHITRON_JOIN_PATH_STEP_COLUMN;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var fc = SQL_COLUMN.as("fc");
        var tc = SQL_COLUMN.as("tc");
        var c = SQL_COLUMN;
        var graph = store.graphName();
        var out = new ArrayList<RootQuery.Cross>();
        for (var field : store.dsl().select(cc.FIELD_NAME).from(cc)
                .where(cc.GRAPH_NAME.eq(graph), cc.TYPE_NAME.eq(type)).orderBy(cc.FIELD_NAME).fetch(cc.FIELD_NAME)) {
            String coordinate = type + "." + field;
            var steps = store.dsl()
                .select(sc.TO_SOURCE_NAME, sc.TO_SCHEMA, sc.TO_TABLE,
                    fc.COLUMN_NAME, fc.JOOQ_NAME, fc.BINDING_TYPE, fc.DATABASE_TYPE,
                    tc.COLUMN_NAME, tc.JOOQ_NAME, tc.BINDING_TYPE, tc.DATABASE_TYPE)
                .from(sc)
                .join(fc).on(fc.SOURCE_NAME.eq(sc.FROM_SOURCE_NAME), fc.TABLE_SCHEMA.eq(sc.FROM_SCHEMA),
                    fc.TABLE_NAME.eq(sc.FROM_TABLE), fc.COLUMN_NAME.eq(sc.FROM_COLUMN))
                .join(tc).on(tc.SOURCE_NAME.eq(sc.TO_SOURCE_NAME), tc.TABLE_SCHEMA.eq(sc.TO_SCHEMA),
                    tc.TABLE_NAME.eq(sc.TO_TABLE), tc.COLUMN_NAME.eq(sc.TO_COLUMN))
                .where(sc.GRAPH_NAME.eq(graph), sc.COORDINATE.eq(coordinate), sc.POSITION.eq(0))
                .orderBy(sc.ORDINAL)
                .fetch();
            if (steps.isEmpty()) {
                return null;
            }
            var head = steps.getFirst();
            var column = store.dsl().select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(oc)
                .join(c).on(c.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), c.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(oc.TABLE_NAME), c.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .where(oc.GRAPH_NAME.eq(graph), oc.COORDINATE.eq(coordinate), oc.TABLE_SOURCE_NAME.eq(head.value1()),
                    oc.TABLE_SCHEMA.eq(head.value2()), oc.TABLE_NAME.eq(head.value3()))
                .fetchOne(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()));
            var target = RootQuery.tableRef(store, head.value1(), head.value2(), head.value3());
            var key = foreignKey(store, coordinate);
            if (column == null || target == null || key == null) {
                return null;
            }
            var pairs = steps.stream().map(r -> new RootQuery.Pair(
                new ColumnRef(r.value4(), r.value5(), r.value6(), r.value7()),
                new ColumnRef(r.value8(), r.value9(), r.value10(), r.value11()))).toList();
            out.add(new RootQuery.Cross(field, column, target, pairs, key));
        }
        return out;
    }

    /**
     * The foreign key the first step of {@code coordinate}'s path rides, written or inferred, as the
     * catalog names it: its SQL name, the schema's Keys class and its constant there.
     */
    private static ForeignKeyRef foreignKey(StoreHandle store, String coordinate) {
        var wk = GRAPHITRON_JOIN_PATH_STEP_KEY;
        var k = SQL_CONSTRAINT;
        var s = SQL_SCHEMA;
        var graph = store.graphName();
        var ridden = store.dsl()
            .select(wk.CONSTRAINT_SOURCE_NAME, wk.CONSTRAINT_SCHEMA, wk.CONSTRAINT_TABLE, wk.CONSTRAINT_NAME)
            .from(wk).where(wk.GRAPH_NAME.eq(graph), wk.COORDINATE.eq(coordinate), wk.POSITION.eq(0))
            .fetch();
        if (ridden.size() != 1) {
            return null;
        }
        var fk = ridden.getFirst();
        return store.dsl()
            .select(k.CONSTRAINT_NAME, s.KEYS_CLASS_FQN, k.JOOQ_NAME)
            .from(k)
            .join(s).on(s.SOURCE_NAME.eq(k.SOURCE_NAME), s.TABLE_SCHEMA.eq(k.TABLE_SCHEMA))
            .where(k.SOURCE_NAME.eq(fk.value1()), k.TABLE_SCHEMA.eq(fk.value2()), k.TABLE_NAME.eq(fk.value3()),
                k.CONSTRAINT_NAME.eq(fk.value4()), s.KEYS_CLASS_FQN.isNotNull())
            .fetchOne(r -> new ForeignKeyRef(r.value1(), r.value2(), r.value3()));
    }

    /**
     * The participants on tables of their own whose every occurrence the page read takes: each type
     * with a join to the base of a joined-table interface it implements, every occurrence of a field
     * returning such an interface being a query root {@link #admits} takes, out of {@code roots}, or the
     * nodes of such a root's connection. The
     * page looks such a participant up by its join's key, so a refusal the schema walk raises at the
     * type for want of a field naming the join is no refusal of what is generated. A participant with
     * no such occurrence, or one the walk reads, is not among them.
     */
    public static java.util.Set<String> pageOnlyParticipants(StoreHandle store, Map<String, RootQuery.Result> roots) {
        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        var tm = GRAPHITRON_TYPE_MEMBER;
        var ji = GRAPHITRON_JOINED_INTERFACE;
        var ft = GRAPHITRON_FIELD_TARGET;
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        var reaching = new java.util.TreeMap<String, List<String>>();
        store.dsl()
            .select(j.PARTICIPANT_TYPE, o.COORDINATE)
            .from(j)
            .join(tm).on(tm.GRAPH_NAME.eq(j.GRAPH_NAME), tm.MEMBER_TYPE_NAME.eq(j.PARTICIPANT_TYPE))
            .join(ji).on(ji.GRAPH_NAME.eq(tm.GRAPH_NAME), ji.TYPE_NAME.eq(tm.CONTAINER_NAME),
                ji.TABLE_SOURCE_NAME.eq(j.BASE_SOURCE_NAME), ji.TABLE_SCHEMA.eq(j.BASE_SCHEMA),
                ji.TABLE_NAME.eq(j.BASE_TABLE))
            .leftJoin(ft).on(ft.GRAPH_NAME.eq(ji.GRAPH_NAME), ft.TARGET_TYPE_NAME.eq(ji.TYPE_NAME))
            .leftJoin(f).on(f.GRAPH_NAME.eq(ft.GRAPH_NAME), f.TYPE_NAME.eq(ft.TYPE_NAME), f.FIELD_NAME.eq(ft.FIELD_NAME))
            .leftJoin(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .where(j.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> reaching.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(r.value2()));
        // A connection's nodes and its edges' node are the connection's own occurrence's to read.
        var pc = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION;
        var connections = new java.util.HashSet<>(store.dsl().select(pc.COORDINATE).from(pc)
            .where(pc.GRAPH_NAME.eq(store.graphName())).fetch(pc.COORDINATE));
        java.util.function.UnaryOperator<String> producer = coordinate -> {
            for (var suffix : List.of(".nodes", ".edges.node")) {
                if (coordinate.endsWith(suffix)) {
                    var connection = coordinate.substring(0, coordinate.length() - suffix.length());
                    if (connections.contains(connection)) {
                        return connection;
                    }
                }
            }
            return coordinate;
        };
        var out = new java.util.TreeSet<String>();
        reaching.forEach((type, coordinates) -> {
            boolean pageOnly = coordinates.stream().allMatch(coordinate -> coordinate != null
                && roots.get(producer.apply(coordinate)) instanceof RootQuery.Emitted root && admits(root));
            if (pageOnly) {
                out.add(type);
            }
        });
        return out;
    }

    /**
     * Each participant on a table of its own of each interface a discriminator tells apart, by the
     * interface and then its discriminator value: what a row of the page names its type by.
     */
    public static Map<String, Map<String, String>> joinedRoutes(StoreHandle store) {
        var x = GRAPHITRON_OCCURRENCE_PARTICIPANT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        var routes = new java.util.TreeMap<String, Map<String, String>>();
        store.dsl()
            .selectDistinct(ft.TARGET_TYPE_NAME, x.DISCRIMINATOR_VALUE, x.PARTICIPANT_TYPE)
            .from(x)
            .join(o).on(o.GRAPH_NAME.eq(x.GRAPH_NAME), o.COORDINATE.eq(x.COORDINATE))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME), ft.FIELD_NAME.eq(f.FIELD_NAME))
            .where(x.GRAPH_NAME.eq(store.graphName()), x.RECOGNIZED_BY.eq("DISCRIMINATOR"),
                x.DISCRIMINATOR_VALUE.isNotNull(), x.TABLE_NAME.ne(x.BASE_NAME))
            .orderBy(ft.TARGET_TYPE_NAME, x.DISCRIMINATOR_VALUE)
            .forEach(r -> routes.computeIfAbsent(r.value1(), k -> new java.util.TreeMap<>()).putIfAbsent(r.value2(), r.value3()));
        return routes;
    }

    private static <T> java.util.function.Supplier<T> memoized(java.util.function.Supplier<T> read) {
        var cell = new Object[1];
        return () -> {
            if (cell[0] == null) {
                cell[0] = read.get();
            }
            @SuppressWarnings("unchecked") T value = (T) cell[0];
            return value;
        };
    }
}

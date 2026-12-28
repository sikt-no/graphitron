package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.jooq.ColumnRef;
import no.sikt.graphitron.model.jooq.ForeignKeyRef;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.model.tables.GraphitronParticipantDetailJoin;
import org.jooq.Field;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_DISCRIMINATOR_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_CROSS_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_INTERFACE_SHARED_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOINED_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOINED_PARTICIPANT;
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
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_MEMBER;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_REFERENTIAL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_SCHEMA;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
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
 * by the key its join covers ({@code graphitron_participant_detail_join}); the page row answers what
 * {@code graphitron_occurrence_page_resident} states it answers, which the lookup then leaves out:
 * <ul>
 * <li>a field read off the base through the participant's join (HOP), under the name its fetcher
 * reads it by, the shared result-key alias or its owner's ({@link ProjectionQuery});
 * <li>a field reading a column of the participant's table that the join's foreign key pairs with a
 * column of the base (JOIN_COLUMN), under that column: the two hold one value wherever the participant
 * row exists, and the base's is there where it does not.
 * </ul>
 * Any other field is the lookup's to read, off the participant's row.
 *
 * <p>A read none of whose participants a discriminator tells apart is none of these. Every read whose
 * participants one is, the store states whole: the participants of one occurrence share its
 * container's recognition, the discriminating column resolves where a participant is stated at all, a
 * cross column is a column pair's step past a column the field reads, and a participant on a table of
 * its own has its join where nothing refuses it ({@code PARTICIPANT_JOIN_UNRESOLVED}). A read that is
 * none of these is a generator bug, thrown as such.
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

        /** A participant's join to one base: the lookup it is read by and what the base's page row answers for it. */
        record Join(ParticipantLookupQuery.Row lookup, List<PageRead> reads) {
            Join {
                reads = List.copyOf(reads);
            }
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
     * Whether the page read takes {@code root}: {@link RootQuery} states a root its participants only
     * where {@link ReadAdmission} admits it, so this reads that one answer. A query root over a
     * discriminated table the store states whole, a list, one record or a connection's page, faceted or
     * not, but a lookup, which the store refuses as {@code LOOKUP_DISCRIMINATED_UNSUPPORTED}.
     */
    public static boolean admits(RootQuery.Emitted root) {
        return root.selection() instanceof PageValues.Participants;
    }

    private record Stated(String coordinate, String type, String recognizedBy, String source, String schema,
                          String table, String base, String column, String value, String target,
                          String baseSource, String baseSchema) {}

    /**
     * Each discriminated read, at a root or under an object, by coordinate. Whether the store loads it
     * is {@link ReadAdmission}'s answer.
     */
    public static Map<String, RootQuery.Discriminated> read(StoreHandle store) {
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
            .join(p).on(p.GRAPH_NAME.eq(x.GRAPH_NAME), p.COORDINATE.eq(x.COORDINATE))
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
        // Each participant's join to each base it specialises, read only where a root has one.
        java.util.function.Supplier<Map<String, Detail.Join>> joins = memoized(() -> joins(store));
        // The types whose projection reads the session.
        var ts = GRAPHITRON_TABLETYPE_SESSION;
        java.util.function.Supplier<java.util.Set<String>> sessionTypes = memoized(() -> java.util.Set.copyOf(
            store.dsl().select(ts.TYPE_NAME).from(ts).where(ts.GRAPH_NAME.eq(graph)).fetch(ts.TYPE_NAME)));
        var out = new LinkedHashMap<String, RootQuery.Discriminated>();
        byCoordinate.forEach((coordinate, stated) -> {
            if (stated.stream().noneMatch(s -> "DISCRIMINATOR".equals(s.recognizedBy()))) {
                return;
            }
            // An occurrence's participants are its container's members, recognised as the container
            // states, so none mixes the two.
            if (stated.stream().anyMatch(s -> !"DISCRIMINATOR".equals(s.recognizedBy()))) {
                throw bug(coordinate, "participants recognised both by a discriminator and by their tables,"
                    + " where one occurrence's participants are one container's");
            }
            var first = stated.getFirst();
            var column = store.dsl().select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE)
                .from(c)
                .where(c.SOURCE_NAME.eq(first.baseSource()), c.TABLE_SCHEMA.eq(first.baseSchema()),
                    c.TABLE_NAME.eq(first.base()), c.COLUMN_NAME.equalIgnoreCase(first.column()))
                .fetchOne(r -> new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()));
            // A participant is stated only where its container's column resolves.
            if (column == null) {
                throw bug(coordinate, "a discriminating column " + first.column() + " the catalog does not hold,"
                    + " where a participant is stated only over a column that resolves");
            }
            var participants = new ArrayList<RootQuery.Participant>();
            var details = new ArrayList<Detail>();
            for (var s : stated) {
                if (s.table().equals(s.base())) {
                    var crosses = crossColumns(store, s.type());
                    if (crosses == null) {
                        throw bug(coordinate, "a cross column of " + s.type() + " with no column read past its"
                            + " step or no foreign key under it, where a cross column is a column pair's step past"
                            + " a column its field reads, which COLUMN_UNRESOLVED otherwise refuses");
                    }
                    participants.add(new RootQuery.Participant(s.type(), s.value(), crosses));
                } else {
                    var join = joins.get().get(s.type() + "@" + s.base());
                    if (join == null || join.lookup().key().isEmpty()) {
                        throw bug(coordinate, s.type() + " on a table of its own with no join to " + s.base()
                            + " keyed by a key its foreign key covers, which PARTICIPANT_JOIN_UNRESOLVED refuses");
                    }
                    details.add(new Detail(s.type(), s.value(), join.lookup(), join.reads()));
                }
            }
            var types = stated.stream().map(Stated::type).toList();
            out.put(coordinate, new RootQuery.Discriminated(column, participants, details,
                shared.getOrDefault(first.target(), List.of()),
                sessionTypes.get().stream().filter(types::contains).collect(java.util.stream.Collectors.toSet())));
        });
        return out;
    }

    private static IllegalStateException bug(String coordinate, String what) {
        return new IllegalStateException("Graphitron generator bug (discriminated read): the store states "
            + coordinate + " " + what);
    }

    /**
     * Each participant's join to each base it specialises, by {@code <participant>@<base>}: the
     * participant's own table, the key its rows are looked up by, and what the page row of the base
     * answers for it ({@code graphitron_occurrence_page_resident}). One row per participant and base,
     * the key and the page reads nested beneath it on the join's key.
     */
    private static Map<String, Detail.Join> joins(StoreHandle store) {
        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        var bt = SQL_TABLE.as("page_base_table");
        var bs = SQL_SCHEMA.as("page_base_schema");
        var dt = SQL_TABLE.as("page_detail_table");
        var ds = SQL_SCHEMA.as("page_detail_schema");
        var out = new LinkedHashMap<String, Detail.Join>();
        store.dsl()
            .select(j.PARTICIPANT_TYPE, j.KEY_CONSTRAINT,
                bt.TABLE_NAME, bt.CLASS_FQN, bs.TABLES_CLASS_FQN, bt.JOOQ_NAME, bt.RECORD_CLASS_FQN,
                dt.TABLE_NAME, dt.CLASS_FQN, ds.TABLES_CLASS_FQN, dt.JOOQ_NAME, dt.RECORD_CLASS_FQN,
                key(j), pageReads(j))
            .from(j)
            .join(bt).on(bt.SOURCE_NAME.eq(j.BASE_SOURCE_NAME), bt.TABLE_SCHEMA.eq(j.BASE_SCHEMA),
                bt.TABLE_NAME.eq(j.BASE_TABLE))
            .join(bs).on(bs.SOURCE_NAME.eq(bt.SOURCE_NAME), bs.TABLE_SCHEMA.eq(bt.TABLE_SCHEMA))
            .join(dt).on(dt.SOURCE_NAME.eq(j.DETAIL_SOURCE_NAME), dt.TABLE_SCHEMA.eq(j.DETAIL_SCHEMA),
                dt.TABLE_NAME.eq(j.DETAIL_TABLE))
            .join(ds).on(ds.SOURCE_NAME.eq(dt.SOURCE_NAME), ds.TABLE_SCHEMA.eq(dt.TABLE_SCHEMA))
            .where(j.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> {
                // What the page answers is what its lookup leaves out, by field name.
                var answered = r.value14().stream().map(PageRead::fieldName).distinct().sorted().toList();
                var lookup = new ParticipantLookupQuery.Row(r.value1(),
                    new KeyedTables.Table(r.value3(), r.value4(), r.value5(), r.value6(), r.value7()),
                    new KeyedTables.Table(r.value8(), r.value9(), r.value10(), r.value11(), r.value12()),
                    r.value2(), r.value13(), answered);
                out.put(r.value1() + "@" + r.value3(), new Detail.Join(lookup, r.value14()));
            });
        return out;
    }

    /**
     * The join's key, in key order: each column of {@code key_constraint}, the same column among the
     * foreign key's, and the base column the foreign key references at that position.
     */
    private static Field<List<ParticipantLookupQuery.KeyColumn>> key(GraphitronParticipantDetailJoin j) {
        var kc = SQL_CONSTRAINT_COLUMN.as("page_key_column");
        var fc = SQL_CONSTRAINT_COLUMN.as("page_join_column");
        var rc = SQL_REFERENTIAL_CONSTRAINT_COLUMN.as("page_join_reference");
        var bc = SQL_CONSTRAINT_COLUMN.as("page_referenced_column");
        var c = SQL_COLUMN.as("page_detail_key");
        var b = SQL_COLUMN.as("page_base_key");
        return multiset(
            select(c.COLUMN_NAME, c.JOOQ_NAME, c.BINDING_TYPE, c.DATABASE_TYPE,
                b.COLUMN_NAME, b.JOOQ_NAME, b.BINDING_TYPE, b.DATABASE_TYPE)
                .from(kc)
                .join(c).on(c.SOURCE_NAME.eq(kc.SOURCE_NAME), c.TABLE_SCHEMA.eq(kc.TABLE_SCHEMA),
                    c.TABLE_NAME.eq(kc.TABLE_NAME), c.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .join(fc).on(fc.SOURCE_NAME.eq(j.CONSTRAINT_SOURCE_NAME), fc.TABLE_SCHEMA.eq(j.CONSTRAINT_SCHEMA),
                    fc.TABLE_NAME.eq(j.CONSTRAINT_TABLE), fc.CONSTRAINT_NAME.eq(j.CONSTRAINT_NAME),
                    fc.COLUMN_NAME.eq(kc.COLUMN_NAME))
                .join(rc).on(rc.SOURCE_NAME.eq(fc.SOURCE_NAME), rc.TABLE_SCHEMA.eq(fc.TABLE_SCHEMA),
                    rc.TABLE_NAME.eq(fc.TABLE_NAME), rc.CONSTRAINT_NAME.eq(fc.CONSTRAINT_NAME),
                    rc.POSITION.eq(fc.POSITION))
                .join(bc).on(bc.SOURCE_NAME.eq(rc.REFERENCED_SOURCE_NAME), bc.TABLE_SCHEMA.eq(rc.REFERENCED_SCHEMA),
                    bc.TABLE_NAME.eq(rc.REFERENCED_TABLE), bc.CONSTRAINT_NAME.eq(rc.REFERENCED_CONSTRAINT_NAME),
                    bc.POSITION.eq(rc.REFERENCED_POSITION))
                .join(b).on(b.SOURCE_NAME.eq(bc.SOURCE_NAME), b.TABLE_SCHEMA.eq(bc.TABLE_SCHEMA),
                    b.TABLE_NAME.eq(bc.TABLE_NAME), b.COLUMN_NAME.eq(bc.COLUMN_NAME))
                .where(kc.SOURCE_NAME.eq(j.KEY_SOURCE_NAME), kc.TABLE_SCHEMA.eq(j.KEY_SCHEMA),
                    kc.TABLE_NAME.eq(j.KEY_TABLE), kc.CONSTRAINT_NAME.eq(j.KEY_CONSTRAINT))
                .orderBy(kc.POSITION))
            .convertFrom(rs -> rs.map(r -> new ParticipantLookupQuery.KeyColumn(
                new ColumnRef(r.value1(), r.value2(), r.value3(), r.value4()),
                new ColumnRef(r.value5(), r.value6(), r.value7(), r.value8()))));
    }

    /**
     * What the page row of the join's base answers for its participant, in field order, as
     * {@code graphitron_occurrence_page_resident} states it: each field with the base column it is
     * answered by, and on JOIN_COLUMN the participant table's own column, whose name its fetcher reads.
     */
    private static Field<List<PageRead>> pageReads(GraphitronParticipantDetailJoin j) {
        var pr = GRAPHITRON_OCCURRENCE_PAGE_RESIDENT;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var oc = GRAPHITRON_OCCURRENCE_COLUMN;
        var b = SQL_COLUMN.as("page_base_column");
        var d = SQL_COLUMN.as("page_detail_column");
        return multiset(
            select(pr.KIND, f.FIELD_NAME, b.COLUMN_NAME, b.JOOQ_NAME, b.BINDING_TYPE, b.DATABASE_TYPE,
                    d.COLUMN_NAME, d.JOOQ_NAME, d.BINDING_TYPE, d.DATABASE_TYPE,
                    ProjectionQuery.aliasOwnerName(f.GRAPH_NAME, f.TYPE_NAME, f.FIELD_NAME))
                .from(pr)
                .join(o).on(o.GRAPH_NAME.eq(pr.GRAPH_NAME), o.COORDINATE.eq(pr.COORDINATE))
                .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .join(b).on(b.SOURCE_NAME.eq(pr.BASE_SOURCE_NAME), b.TABLE_SCHEMA.eq(pr.BASE_SCHEMA),
                    b.TABLE_NAME.eq(pr.BASE_TABLE), b.COLUMN_NAME.eq(pr.BASE_COLUMN))
                // The participant table's column a JOIN_COLUMN field reads, which a HOP field has none of.
                .leftJoin(oc).on(oc.GRAPH_NAME.eq(pr.GRAPH_NAME), oc.COORDINATE.eq(pr.COORDINATE),
                    oc.TABLE_SOURCE_NAME.eq(j.DETAIL_SOURCE_NAME), oc.TABLE_SCHEMA.eq(j.DETAIL_SCHEMA),
                    oc.TABLE_NAME.eq(j.DETAIL_TABLE))
                .leftJoin(d).on(d.SOURCE_NAME.eq(oc.TABLE_SOURCE_NAME), d.TABLE_SCHEMA.eq(oc.TABLE_SCHEMA),
                    d.TABLE_NAME.eq(oc.TABLE_NAME), d.COLUMN_NAME.eq(oc.COLUMN_NAME))
                .where(pr.GRAPH_NAME.eq(j.GRAPH_NAME), pr.PARTICIPANT_TYPE.eq(j.PARTICIPANT_TYPE),
                    pr.BASE_SOURCE_NAME.eq(j.BASE_SOURCE_NAME), pr.BASE_SCHEMA.eq(j.BASE_SCHEMA),
                    pr.BASE_TABLE.eq(j.BASE_TABLE))
                .orderBy(f.ORDINAL))
            .convertFrom(rs -> rs.map(r -> {
                var base = new ColumnRef(r.value3(), r.value4(), r.value5(), r.value6());
                return switch (r.value1()) {
                    case "HOP" -> new PageRead.Resident(r.value2(), base, ProjectionEmitter.aliasPrefix(r.value11()));
                    case "JOIN_COLUMN" -> {
                        if (r.value7() == null) {
                            throw new IllegalStateException("Graphitron generator bug (discriminated root read): the"
                                + " store states " + r.value2() + " answered by the page as a column of its own table"
                                + " its join holds, and binds it no column there");
                        }
                        yield new PageRead.JoinColumn(r.value2(), base,
                            new ColumnRef(r.value7(), r.value8(), r.value9(), r.value10()));
                    }
                    default -> throw new IllegalStateException("Graphitron generator bug (discriminated root read):"
                        + " the store states " + r.value2() + " answered by the page row as " + r.value1()
                        + ", where it is HOP or JOIN_COLUMN");
                };
            }));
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
     * nodes of such a root's connection, its {@code nodes} or its edges' {@code node}. The page looks
     * such a participant up by its join's key, so a refusal the schema walk raises at the type for want
     * of a field naming the join is no refusal of what is generated. A participant with no such
     * occurrence, or one the walk reads, is not among them.
     */
    public static java.util.Set<String> pageOnlyParticipants(StoreHandle store, Map<String, RootQuery.Result> roots) {
        return pageOnlyParticipants(store, roots, java.util.Set.of());
    }

    /**
     * {@link #pageOnlyParticipants(StoreHandle, Map)}, where an occurrence the page read takes is also
     * a child connection among {@code childLoads}, the coordinates {@link ChildLoadQuery} loads.
     */
    public static java.util.Set<String> pageOnlyParticipants(StoreHandle store, Map<String, RootQuery.Result> roots,
                                                             java.util.Set<String> childLoads) {
        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        var tm = GRAPHITRON_TYPE_MEMBER;
        var ji = GRAPHITRON_JOINED_INTERFACE;
        var ft = GRAPHITRON_FIELD_TARGET;
        var f = GRAPHITRON_FIELD;
        var o = GRAPHITRON_OCCURRENCE;
        // An occurrence a connection's records are read under: the connection's nodes, its parent the
        // producing occurrence, or its edges' node, its grandparent, each a field of the type the
        // connection builds or of that type's edge.
        var nodes = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION.as("nodes_of");
        var edges = GRAPHITRON_OCCURRENCE.as("edges");
        var node = GRAPHITRON_OCCURRENCE_PRODUCER_CONNECTION.as("node_of");
        var gc = GRAPHITRON_CONNECTION;
        var producer = coalesce(nodes.COORDINATE, node.COORDINATE, o.COORDINATE);
        var reaching = new java.util.TreeMap<String, List<String>>();
        store.dsl()
            .select(j.PARTICIPANT_TYPE, producer)
            .from(j)
            .join(tm).on(tm.GRAPH_NAME.eq(j.GRAPH_NAME), tm.MEMBER_TYPE_NAME.eq(j.PARTICIPANT_TYPE))
            .join(ji).on(ji.GRAPH_NAME.eq(tm.GRAPH_NAME), ji.TYPE_NAME.eq(tm.CONTAINER_NAME),
                ji.TABLE_SOURCE_NAME.eq(j.BASE_SOURCE_NAME), ji.TABLE_SCHEMA.eq(j.BASE_SCHEMA),
                ji.TABLE_NAME.eq(j.BASE_TABLE))
            .leftJoin(ft).on(ft.GRAPH_NAME.eq(ji.GRAPH_NAME), ft.TARGET_TYPE_NAME.eq(ji.TYPE_NAME))
            .leftJoin(f).on(f.GRAPH_NAME.eq(ft.GRAPH_NAME), f.TYPE_NAME.eq(ft.TYPE_NAME), f.FIELD_NAME.eq(ft.FIELD_NAME))
            .leftJoin(o).on(o.GRAPH_NAME.eq(f.GRAPH_NAME), o.ELEMENT_COORDINATE.eq(f.COORDINATE), o.KIND.eq("FIELD"))
            .leftJoin(nodes).on(nodes.GRAPH_NAME.eq(o.GRAPH_NAME), nodes.COORDINATE.eq(o.PARENT_COORDINATE),
                nodes.CONNECTION_TYPE_NAME.eq(f.TYPE_NAME))
            .leftJoin(edges).on(edges.GRAPH_NAME.eq(o.GRAPH_NAME), edges.COORDINATE.eq(o.PARENT_COORDINATE))
            .leftJoin(node).on(node.GRAPH_NAME.eq(edges.GRAPH_NAME), node.COORDINATE.eq(edges.PARENT_COORDINATE),
                exists(selectOne().from(gc).where(gc.GRAPH_NAME.eq(node.GRAPH_NAME),
                    gc.TYPE_NAME.eq(node.CONNECTION_TYPE_NAME), gc.EDGE_TYPE_NAME.eq(f.TYPE_NAME))))
            .where(j.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> reaching.computeIfAbsent(r.value1(), k -> new ArrayList<>()).add(r.value2()));
        var out = new java.util.TreeSet<String>();
        reaching.forEach((type, coordinates) -> {
            boolean pageOnly = coordinates.stream().allMatch(coordinate -> coordinate != null
                && (roots.get(coordinate) instanceof RootQuery.Emitted root && admits(root)
                    || childLoads.contains(coordinate)));
            if (pageOnly) {
                out.add(type);
            }
        });
        return out;
    }

    /**
     * Each participant on a table of its own of each joined-table interface, by the interface and then
     * the value its {@code @discriminator} writes: what a row of the page names its type by. One row per
     * interface and participant, read at the type and not at any field returning it.
     */
    public static Map<String, Map<String, String>> joinedRoutes(StoreHandle store) {
        var ji = GRAPHITRON_JOINED_INTERFACE;
        var tm = GRAPHITRON_TYPE_MEMBER;
        var jp = GRAPHITRON_JOINED_PARTICIPANT;
        var de = GRAPHITRON_AST_DISCRIMINATOR_ENTRY;
        var routes = new java.util.TreeMap<String, Map<String, String>>();
        store.dsl()
            .select(ji.TYPE_NAME, de.DISCRIMINATOR_VALUE, jp.PARTICIPANT_TYPE)
            .from(ji)
            .join(tm).on(tm.GRAPH_NAME.eq(ji.GRAPH_NAME), tm.CONTAINER_NAME.eq(ji.TYPE_NAME))
            .join(jp).on(jp.GRAPH_NAME.eq(tm.GRAPH_NAME), jp.PARTICIPANT_TYPE.eq(tm.MEMBER_TYPE_NAME),
                jp.BASE_SOURCE_NAME.eq(ji.TABLE_SOURCE_NAME), jp.BASE_SCHEMA.eq(ji.TABLE_SCHEMA),
                jp.BASE_TABLE.eq(ji.TABLE_NAME))
            .join(de).on(de.GRAPH_NAME.eq(jp.GRAPH_NAME), de.SOURCE_NAME.eq(jp.SOURCE_NAME),
                de.SOURCE_LINE.eq(jp.SOURCE_LINE), de.SOURCE_COLUMN.eq(jp.SOURCE_COLUMN))
            .where(ji.GRAPH_NAME.eq(store.graphName()))
            .orderBy(ji.TYPE_NAME, de.DISCRIMINATOR_VALUE, jp.PARTICIPANT_TYPE)
            .forEach(r -> routes.computeIfAbsent(r.value1(), k -> new java.util.TreeMap<>()).put(r.value2(), r.value3()));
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

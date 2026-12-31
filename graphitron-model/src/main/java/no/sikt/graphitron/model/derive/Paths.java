package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import no.sikt.graphitron.model.tables.GraphitronOccurrence;
import no.sikt.graphitron.model.tables.GraphitronPathNeedTable;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Select;

import java.util.List;
import java.util.stream.Stream;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_BINDING_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_FIRST_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOIN_PATH_CLAIM;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_NEED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PRODUCER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHQL_IMPLEMENTS_INTERFACE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_CONSTRAINT_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.SQL_TABLE_REFERENCE;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;
import static org.jooq.impl.DSL.when;

/**
 * The capture-cadence writer of the paths nothing written covers: a {@code graphitron_path} of kind
 * {@code JOIN} with its {@code graphitron_join_path}, for every need no claim covers that is met
 * without one, staged a depth at a time.
 *
 * <p>A need is covered by a claim at its own element, a {@code @referenceFor} naming its target type
 * or the element's other claim, or, for a field, by one at the same-named field of an interface its
 * type implements, by the same rule. A covered need has no row here: its path is the claim's, which
 * exists once the claim's steps reach the target, and is written with them.
 *
 * <p>An uncovered need is met in two ways. Where its start is its landing it is {@code EMPTY}, its
 * target its start: an argument or input field, a target bound to no table, and a field a producer
 * lifted onto its target's table, its own {@code @service} handing back the table's records or its
 * parent's service or write. Where an output field starts and lands on two different tables joined
 * by exactly one route it is {@code INFERRED}, its target its landing: one foreign key in either
 * direction, or, from the derived table a routine returns, the landing's primary key, every column
 * of it matched by name among the routine's result columns. An output field starting and landing on
 * one table whose one self-referencing key joins it to itself is {@code INFERRED} over that key,
 * which {@link Steps} rides by the field's cardinality. An argument or input field carrying
 * {@code @nodeId}, whose node is its {@code typeName} or else the type the need reaches, is
 * {@code INFERRED} where exactly one foreign key joins its start and the node's table, in either
 * direction, its target that table; one starting on the node's table, or joined to it by no key or
 * several, stays {@code EMPTY}, which an entry-defect rule judges. A member of the interface or union
 * a {@code @nodeId} names has a need of its own toward its node, inferred alike, and with no key or
 * several has no path at all, {@link Steps} stopping it with the moves it found. The one step it takes is {@link Steps}'s to
 * write. Any other uncovered field between two tables, the same table included, is a defect the
 * stage holding its facts raises.
 *
 * <p>The foreign keys are counted off {@code sql_table_reference}, which holds the count per ordered
 * pair of tables: both orders summed between two tables, the one pair of a table with itself for its
 * self-referencing keys. An argument or input field never infers a self-referencing key.
 *
 * <p>A step of the assembly's per-depth loop: reads the claims {@link PathClaims} writes before the
 * loop and the needs {@link PathNeeds} writes for the same depth, a depth at a time. The path is
 * split between three owners by its kind and origin: this stage's {@code JOIN} paths of origin
 * {@code EMPTY} and {@code INFERRED}, {@link Steps}' of origin {@code WRITTEN} and {@code INHERITED},
 * and {@link AccessorPaths}' of kind {@code ACCESSOR}; each prunes only its own slice of the depth.
 * A path is staged from its staged subtype, whose stage carries the origin besides.
 */
public final class Paths {

    private Paths() {}

    private static final String JOIN = "JOIN";
    private static final String EMPTY = "EMPTY";
    private static final String INFERRED = "INFERRED";

    /** The need rule of a member of the interface or union a {@code @nodeId} names. */
    static final String MEMBER = "nodeIdMember";

    /** The path's columns, its key, and the key with the kind, which a path cannot change in place. */
    static final List<Field<?>> PATH_COLUMNS = List.of(GRAPHITRON_PATH.GRAPH_NAME, GRAPHITRON_PATH.COORDINATE,
        GRAPHITRON_PATH.TARGET_TYPE, GRAPHITRON_PATH.KIND, GRAPHITRON_PATH.ORIGIN);
    static final List<Field<?>> PATH_KEY = List.of(GRAPHITRON_PATH.GRAPH_NAME, GRAPHITRON_PATH.COORDINATE,
        GRAPHITRON_PATH.TARGET_TYPE);
    static final List<Field<?>> PATH_IDENTITY = List.of(GRAPHITRON_PATH.GRAPH_NAME, GRAPHITRON_PATH.COORDINATE,
        GRAPHITRON_PATH.TARGET_TYPE, GRAPHITRON_PATH.KIND);

    /** The join path's columns and key, and its stage's columns, which carry the path's origin last. */
    static final List<Field<?>> JOIN_COLUMNS = List.of(GRAPHITRON_JOIN_PATH.GRAPH_NAME,
        GRAPHITRON_JOIN_PATH.COORDINATE, GRAPHITRON_JOIN_PATH.TARGET_TYPE, GRAPHITRON_JOIN_PATH.KIND,
        GRAPHITRON_JOIN_PATH.TARGET_SOURCE_NAME, GRAPHITRON_JOIN_PATH.TARGET_SCHEMA,
        GRAPHITRON_JOIN_PATH.TARGET_TABLE, GRAPHITRON_JOIN_PATH.TARGET_SOURCE_REF,
        GRAPHITRON_JOIN_PATH.TARGET_SCHEMA_REF, GRAPHITRON_JOIN_PATH.TARGET_TABLE_REF);
    static final List<Field<?>> JOIN_KEY = List.of(GRAPHITRON_JOIN_PATH.GRAPH_NAME,
        GRAPHITRON_JOIN_PATH.COORDINATE, GRAPHITRON_JOIN_PATH.TARGET_TYPE);
    /**
     * The key and the table reached, which a relation copying it holds: a path landing elsewhere is
     * deleted by {@link #pruneJoinPaths}, what hangs off it with it, and inserted again.
     */
    static final List<Field<?>> JOIN_IDENTITY = List.of(GRAPHITRON_JOIN_PATH.GRAPH_NAME,
        GRAPHITRON_JOIN_PATH.COORDINATE, GRAPHITRON_JOIN_PATH.TARGET_TYPE,
        GRAPHITRON_JOIN_PATH.TARGET_SOURCE_NAME, GRAPHITRON_JOIN_PATH.TARGET_SCHEMA,
        GRAPHITRON_JOIN_PATH.TARGET_TABLE);
    static final List<Field<?>> JOIN_STAGED = Stream.concat(JOIN_COLUMNS.stream(),
        Stream.of(GRAPHITRON_PATH.ORIGIN)).toList();

    /**
     * States the uncovered paths of the needs of the occurrences at {@code depth}: the join paths
     * staged, the paths derived from them, the two pruned of this stage's slice of the depth, leaf to
     * root, and merged root to leaf.
     */
    public static void writeDepth(DSLContext dsl, String graph, int depth) {
        var c = candidates(graph, depth).asTable("c");
        var cGraph = c.field("graph_name", String.class);
        var cCoordinate = c.field("coordinate", String.class);
        var cTarget = c.field("target_type", String.class);
        var cOrigin = c.field("origin", String.class);
        var cSource = c.field("target_source_name", String.class);
        var cSchema = c.field("target_schema", String.class);
        var cTable = c.field("target_table", String.class);

        var st = SQL_TABLE;
        RuleText.fill(dsl, GRAPHITRON_JOIN_PATH, JOIN_KEY, JOIN_STAGED,
            selectDistinct(cGraph, cCoordinate, cTarget, inline(JOIN), cSource, cSchema, cTable,
                    st.SOURCE_NAME, st.TABLE_SCHEMA, st.TABLE_NAME, cOrigin)
                .from(c)
                .leftJoin(st).on(st.SOURCE_NAME.eq(cSource), st.TABLE_SCHEMA.eq(cSchema),
                    st.TABLE_NAME.eq(cTable)));
        fillJoinPaths(dsl);
        pruneJoinPaths(dsl, graph, depth, List.of(EMPTY, INFERRED));
        mergeJoinPaths(dsl, graph);
    }

    /** Stages the paths of kind {@code JOIN} from the staged join paths, which carry each one's origin. */
    static void fillJoinPaths(DSLContext dsl) {
        var p = GRAPHITRON_PATH;
        RuleText.fill(dsl, p, PATH_KEY, PATH_COLUMNS, select(at("j", p.GRAPH_NAME),
                at("j", p.COORDINATE), at("j", p.TARGET_TYPE), at("j", p.KIND), at("j", p.ORIGIN))
            .from(RuleText.staged(GRAPHITRON_JOIN_PATH).as("j")));
    }

    /**
     * Prunes the join paths, then the paths, of the occurrences at {@code depth} whose origin is one
     * of {@code origins} that their stages lack: the slice of the path its caller owns. A staged join
     * path whose row names another table takes that row too, of whatever origin: a path can land
     * elsewhere by changing owner, a written {@code @reference} giving way to an inferred one.
     */
    static void pruneJoinPaths(DSLContext dsl, String graph, int depth, List<String> origins) {
        var j = GRAPHITRON_JOIN_PATH;
        var jp = GRAPHITRON_PATH.as("jp");
        RuleText.prune(dsl, j, JOIN_KEY, atDepth(j.GRAPH_NAME, j.COORDINATE, depth)
            .and(exists(selectOne().from(jp).where(jp.GRAPH_NAME.eq(j.GRAPH_NAME), jp.COORDINATE.eq(j.COORDINATE),
                jp.TARGET_TYPE.eq(j.TARGET_TYPE), jp.ORIGIN.in(origins)))), graph);
        dsl.deleteFrom(j)
            .where(j.GRAPH_NAME.eq(graph), exists(selectOne().from(RuleText.staged(j).as("s"))
                .where(at("s", j.COORDINATE).eq(j.COORDINATE), at("s", j.TARGET_TYPE).eq(j.TARGET_TYPE),
                    row(at("s", j.TARGET_SOURCE_NAME), at("s", j.TARGET_SCHEMA), at("s", j.TARGET_TABLE))
                        .ne(j.TARGET_SOURCE_NAME, j.TARGET_SCHEMA, j.TARGET_TABLE))))
            .execute();
        var p = GRAPHITRON_PATH;
        RuleText.prune(dsl, p, PATH_IDENTITY, atDepth(p.GRAPH_NAME, p.COORDINATE, depth)
            .and(p.KIND.eq(JOIN)).and(p.ORIGIN.in(origins)), graph);
    }

    /** Merges the staged paths, then the staged join paths, an origin updating in place. */
    static void mergeJoinPaths(DSLContext dsl, String graph) {
        RuleText.merge(dsl, GRAPHITRON_PATH, PATH_KEY, PATH_IDENTITY, PATH_COLUMNS, graph);
        RuleText.merge(dsl, GRAPHITRON_JOIN_PATH, JOIN_KEY, JOIN_IDENTITY, JOIN_COLUMNS, graph);
    }

    /** {@code column} of the stage table under {@code alias}, typed as the target's. */
    static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }

    /**
     * Every uncovered need of an occurrence at {@code depth} met without a claim, with its origin and
     * the table its path reaches: the start for an empty path, the landing for an inferred one.
     */
    private static Select<?> candidates(String graph, int depth) {
        var n = GRAPHITRON_PATH_NEED_TABLE.as("n");
        var o = GRAPHITRON_OCCURRENCE.as("o");
        Condition sameTable = n.START_SOURCE_NAME.eq(n.LANDING_SOURCE_NAME)
            .and(n.START_SCHEMA.eq(n.LANDING_SCHEMA))
            .and(n.START_TABLE.eq(n.LANDING_TABLE));
        // A member of the interface or union a @nodeId names, its own need: inferred over the one key
        // to its table, and otherwise no path at all, Steps stopping it where it stands.
        Condition member = n.RULE.eq(MEMBER);
        Condition empty = sameTable.andNot(member).and(o.KIND.in("FIELD_ARGUMENT", "INPUT_FIELD")
            .or(notExists(selectOne().from(GRAPHITRON_TABLETYPE)
                .where(GRAPHITRON_TABLETYPE.GRAPH_NAME.eq(n.GRAPH_NAME),
                    GRAPHITRON_TABLETYPE.TYPE_NAME.eq(n.TARGET_TYPE))))
            .or(lifted(o)));
        // A need starting at its field's declaring type's table, toward the field's own target, with no
        // claim at the field or an interface's: its key is graphitron_field_first_key's, judged once.
        Condition declared = declaringStart(o, n);
        Condition inferred = o.KIND.eq("FIELD").andNot(sameTable)
            .and(declared.and(firstKey(o, n))
                .or(declared.not().and(startsOnFunction(n).and(primaryKeyMatched(n))
                    .or(startsOnFunction(n).not().and(foreignKeys(n).eq(1))))));
        // An output field on its own table, to a table type and not lifted onto it, over the one
        // self-referencing key.
        Condition selfInferred = o.KIND.eq("FIELD").and(sameTable).andNot(empty)
            .and(declared.and(firstKey(o, n)).or(declared.not().and(selfKeys(n).eq(1))));
        // The node an argument's or input field's @nodeId names, its typeName or else the type the
        // need reaches, and that node's table. A bare one whose need reaches no node takes the one
        // node over where its path lands, which with nothing written is its start: nothing to infer.
        var cl = GRAPHITRON_BINDING_CLAIM.as("nic");
        var gn = GRAPHITRON_NODE.as("nin");
        var nt = GRAPHITRON_TABLETYPE.as("nit");
        Condition nodeInferred = sameTable.and(nt.TABLE_NAME.isNotNull())
            .andNot(nt.TABLE_SOURCE_NAME.eq(n.START_SOURCE_NAME).and(nt.TABLE_SCHEMA.eq(n.START_SCHEMA))
                .and(nt.TABLE_NAME.eq(n.START_TABLE)))
            .and(nodeKeys(n, nt).eq(1));
        return select(n.GRAPH_NAME.as("graph_name"), n.COORDINATE.as("coordinate"),
                n.TARGET_TYPE.as("target_type"),
                when(nodeInferred, inline(INFERRED)).when(empty, inline(EMPTY))
                    .otherwise(inline(INFERRED)).as("origin"),
                when(nodeInferred, nt.TABLE_SOURCE_NAME).otherwise(n.LANDING_SOURCE_NAME)
                    .as("target_source_name"),
                when(nodeInferred, nt.TABLE_SCHEMA).otherwise(n.LANDING_SCHEMA).as("target_schema"),
                when(nodeInferred, nt.TABLE_NAME).otherwise(n.LANDING_TABLE).as("target_table"))
            .from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE), o.DEPTH.eq(val(depth)))
            .leftJoin(cl).on(cl.GRAPH_NAME.eq(o.GRAPH_NAME), cl.COORDINATE.eq(o.ELEMENT_COORDINATE),
                cl.KIND.eq("NODE_ID"), o.KIND.in("FIELD", "FIELD_ARGUMENT", "INPUT_FIELD"))
            .leftJoin(gn).on(gn.GRAPH_NAME.eq(cl.GRAPH_NAME),
                gn.TYPE_NAME.eq(when(member, n.TARGET_TYPE).otherwise(coalesce(cl.NAMED, n.TARGET_TYPE))))
            .leftJoin(nt).on(nt.GRAPH_NAME.eq(gn.GRAPH_NAME), nt.TYPE_NAME.eq(gn.TYPE_NAME))
            .where(n.GRAPH_NAME.eq(graph), n.LANDING_TABLE.isNotNull())
            .andNot(covered(o, n))
            .and(empty.or(inferred).or(selfInferred).or(member.and(nodeInferred)));
    }

    /**
     * Whether the need {@code n} of the occurrence {@code o} is covered by a claim: at its own
     * element, a {@code @referenceFor} naming its target type or any other claim there; or, for a
     * field, the same at the same-named field of an interface its type implements.
     */
    private static Condition covered(GraphitronOccurrence o, GraphitronPathNeedTable n) {
        var own = GRAPHITRON_JOIN_PATH_CLAIM.as("own");
        var f = GRAPHITRON_FIELD.as("cov_f");
        var ii = GRAPHQL_IMPLEMENTS_INTERFACE.as("cov_ii");
        var inf = GRAPHITRON_FIELD.as("cov_if");
        var inh = GRAPHITRON_JOIN_PATH_CLAIM.as("inh");
        return exists(selectOne().from(own)
                .where(own.GRAPH_NAME.eq(o.GRAPH_NAME), own.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE))
                .and(own.CLAIM_KIND.ne("REFERENCE_FOR").or(own.TARGET_TYPE.eq(n.TARGET_TYPE))))
            .or(o.KIND.eq("FIELD").and(exists(selectOne().from(f)
                .join(ii).on(ii.GRAPH_NAME.eq(f.GRAPH_NAME), ii.TYPE_NAME.eq(f.TYPE_NAME))
                .join(inf).on(inf.GRAPH_NAME.eq(ii.GRAPH_NAME), inf.TYPE_NAME.eq(ii.INTERFACE_NAME),
                    inf.FIELD_NAME.eq(f.FIELD_NAME))
                .join(inh).on(inh.GRAPH_NAME.eq(inf.GRAPH_NAME),
                    inh.ELEMENT_COORDINATE.eq(inf.COORDINATE))
                .where(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
                .and(inh.CLAIM_KIND.ne("REFERENCE_FOR").or(inh.TARGET_TYPE.eq(n.TARGET_TYPE))))));
    }

    /**
     * Whether a producer lifted the field occurrence {@code o} onto the table it starts on: its own
     * {@code @service}, handing back that table's records, or the service or write of the field it
     * hangs under, handing it a key row, a record or the keys a write returned. Its source is then
     * the table it lifts onto, not one it joins from.
     */
    private static Condition lifted(GraphitronOccurrence o) {
        var f = GRAPHITRON_FIELD.as("lf");
        var fr = GRAPHITRON_PRODUCER.as("lfr");
        var p = GRAPHITRON_OCCURRENCE.as("lp");
        var pf = GRAPHITRON_FIELD.as("lpf");
        var pr = GRAPHITRON_PRODUCER.as("lpr");
        return o.KIND.eq("FIELD").and(exists(selectOne().from(f)
                .join(fr).on(fr.GRAPH_NAME.eq(f.GRAPH_NAME), fr.TYPE_NAME.eq(f.TYPE_NAME),
                    fr.FIELD_NAME.eq(f.FIELD_NAME))
                .where(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE),
                    fr.KIND.eq("SERVICE")))
            .or(exists(selectOne().from(p)
                .join(pf).on(pf.GRAPH_NAME.eq(p.GRAPH_NAME), pf.COORDINATE.eq(p.ELEMENT_COORDINATE))
                .join(pr).on(pr.GRAPH_NAME.eq(pf.GRAPH_NAME), pr.TYPE_NAME.eq(pf.TYPE_NAME),
                    pr.FIELD_NAME.eq(pf.FIELD_NAME))
                .where(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.PARENT_COORDINATE),
                    p.KIND.eq("FIELD"), pr.KIND.in("SERVICE", "INSERT", "UPDATE", "DELETE")))));
    }

    /**
     * Whether the need starts on the derived table a routine returns, which has no foreign key and
     * reaches its landing by the landing's primary key instead.
     */
    private static Condition startsOnFunction(GraphitronPathNeedTable n) {
        var st = SQL_TABLE.as("fn");
        return exists(selectOne().from(st)
            .where(st.SOURCE_NAME.eq(n.START_SOURCE_NAME), st.TABLE_SCHEMA.eq(n.START_SCHEMA),
                st.TABLE_NAME.eq(n.START_TABLE), st.TABLE_TYPE.eq("FUNCTION")));
    }

    /**
     * Whether the need's landing has a primary key whose every column the table it starts on has a
     * column of the same name for.
     */
    private static Condition primaryKeyMatched(GraphitronPathNeedTable n) {
        var pk = SQL_PRIMARY_KEY.as("pk");
        var mk = SQL_PRIMARY_KEY.as("mk");
        var cc = SQL_CONSTRAINT_COLUMN.as("cc");
        var fc = SQL_COLUMN.as("fc");
        return exists(selectOne().from(pk)
                .where(pk.SOURCE_NAME.eq(n.LANDING_SOURCE_NAME), pk.TABLE_SCHEMA.eq(n.LANDING_SCHEMA),
                    pk.TABLE_NAME.eq(n.LANDING_TABLE)))
            .andNotExists(selectOne().from(mk)
                .join(cc).on(cc.SOURCE_NAME.eq(mk.SOURCE_NAME), cc.TABLE_SCHEMA.eq(mk.TABLE_SCHEMA),
                    cc.TABLE_NAME.eq(mk.TABLE_NAME), cc.CONSTRAINT_NAME.eq(mk.CONSTRAINT_NAME))
                .where(mk.SOURCE_NAME.eq(n.LANDING_SOURCE_NAME), mk.TABLE_SCHEMA.eq(n.LANDING_SCHEMA),
                    mk.TABLE_NAME.eq(n.LANDING_TABLE))
                .andNotExists(selectOne().from(fc)
                    .where(fc.SOURCE_NAME.eq(n.START_SOURCE_NAME), fc.TABLE_SCHEMA.eq(n.START_SCHEMA),
                        fc.TABLE_NAME.eq(n.START_TABLE), fc.COLUMN_NAME.eq(cc.COLUMN_NAME))));
    }

    /**
     * How many foreign keys join the need's start and the node's table {@code nt}, in either
     * direction; never the start's self-referencing keys, the node's table being another table.
     */
    private static org.jooq.Field<Integer> nodeKeys(GraphitronPathNeedTable n,
                                                    no.sikt.graphitron.model.tables.GraphitronTabletype nt) {
        var f = SQL_TABLE_REFERENCE.as("nk_f");
        var b = SQL_TABLE_REFERENCE.as("nk_b");
        org.jooq.Field<Integer> forward = field(select(f.CONSTRAINTS).from(f)
            .where(f.SOURCE_NAME.eq(n.START_SOURCE_NAME), f.TABLE_SCHEMA.eq(n.START_SCHEMA),
                f.TABLE_NAME.eq(n.START_TABLE), f.REFERENCED_SOURCE_NAME.eq(nt.TABLE_SOURCE_NAME),
                f.REFERENCED_SCHEMA.eq(nt.TABLE_SCHEMA), f.REFERENCED_TABLE.eq(nt.TABLE_NAME)));
        org.jooq.Field<Integer> backward = field(select(b.CONSTRAINTS).from(b)
            .where(b.SOURCE_NAME.eq(nt.TABLE_SOURCE_NAME), b.TABLE_SCHEMA.eq(nt.TABLE_SCHEMA),
                b.TABLE_NAME.eq(nt.TABLE_NAME), b.REFERENCED_SOURCE_NAME.eq(n.START_SOURCE_NAME),
                b.REFERENCED_SCHEMA.eq(n.START_SCHEMA), b.REFERENCED_TABLE.eq(n.START_TABLE)));
        return coalesce(forward, 0).plus(coalesce(backward, 0));
    }

    /**
     * Whether the need {@code n} of the field occurrence {@code o} starts at the field's declaring type's
     * table and reaches the field's own target type on that type's table, with no claim at the field or
     * at an interface's same-named field: the needs {@code graphitron_field_first_key} judges.
     */
    private static Condition declaringStart(GraphitronOccurrence o, GraphitronPathNeedTable n) {
        var f = GRAPHITRON_FIELD.as("ds_f");
        var dt = GRAPHITRON_TABLETYPE.as("ds_dt");
        var ft = GRAPHITRON_FIELD_TARGET.as("ds_ft");
        var tt = GRAPHITRON_TABLETYPE.as("ds_tt");
        var own = GRAPHITRON_JOIN_PATH_CLAIM.as("ds_own");
        var ii = GRAPHQL_IMPLEMENTS_INTERFACE.as("ds_ii");
        var inf = GRAPHITRON_FIELD.as("ds_if");
        var ic = GRAPHITRON_JOIN_PATH_CLAIM.as("ds_ic");
        return o.KIND.eq("FIELD").and(exists(selectOne().from(f)
            .join(dt).on(dt.GRAPH_NAME.eq(f.GRAPH_NAME), dt.TYPE_NAME.eq(f.TYPE_NAME))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .join(tt).on(tt.GRAPH_NAME.eq(ft.GRAPH_NAME), tt.TYPE_NAME.eq(ft.TARGET_TYPE_NAME))
            .where(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE),
                dt.TABLE_SOURCE_NAME.eq(n.START_SOURCE_NAME), dt.TABLE_SCHEMA.eq(n.START_SCHEMA),
                dt.TABLE_NAME.eq(n.START_TABLE), ft.TARGET_TYPE_NAME.eq(n.TARGET_TYPE),
                tt.TABLE_SOURCE_NAME.eq(n.LANDING_SOURCE_NAME), tt.TABLE_SCHEMA.eq(n.LANDING_SCHEMA),
                tt.TABLE_NAME.eq(n.LANDING_TABLE))
            .andNotExists(selectOne().from(own)
                .where(own.GRAPH_NAME.eq(f.GRAPH_NAME), own.ELEMENT_COORDINATE.eq(f.COORDINATE)))
            .andNotExists(selectOne().from(ii)
                .join(inf).on(inf.GRAPH_NAME.eq(ii.GRAPH_NAME), inf.TYPE_NAME.eq(ii.INTERFACE_NAME),
                    inf.FIELD_NAME.eq(f.FIELD_NAME))
                .join(ic).on(ic.GRAPH_NAME.eq(inf.GRAPH_NAME), ic.ELEMENT_COORDINATE.eq(inf.COORDINATE))
                .where(ii.GRAPH_NAME.eq(f.GRAPH_NAME), ii.TYPE_NAME.eq(f.TYPE_NAME)))));
    }

    /** Whether {@code graphitron_field_first_key} states an inferred key for the need's field and target. */
    private static Condition firstKey(GraphitronOccurrence o, GraphitronPathNeedTable n) {
        var k = GRAPHITRON_FIELD_FIRST_KEY.as("fk_k");
        return exists(selectOne().from(k)
            .where(k.GRAPH_NAME.eq(o.GRAPH_NAME), k.ELEMENT_COORDINATE.eq(o.ELEMENT_COORDINATE),
                k.TARGET_TYPE.eq(n.TARGET_TYPE), k.ORIGIN.eq("INFERRED")));
    }

    /** How many self-referencing keys the need's start, which is its landing, declares. */
    private static org.jooq.Field<Integer> selfKeys(GraphitronPathNeedTable n) {
        var f = SQL_TABLE_REFERENCE.as("sk_f");
        return coalesce(field(select(f.CONSTRAINTS).from(f)
            .where(f.SOURCE_NAME.eq(n.START_SOURCE_NAME), f.TABLE_SCHEMA.eq(n.START_SCHEMA),
                f.TABLE_NAME.eq(n.START_TABLE), f.REFERENCED_SOURCE_NAME.eq(n.START_SOURCE_NAME),
                f.REFERENCED_SCHEMA.eq(n.START_SCHEMA), f.REFERENCED_TABLE.eq(n.START_TABLE))), 0);
    }

    /** How many foreign keys join the need's start and landing, in either direction. */
    private static org.jooq.Field<Integer> foreignKeys(GraphitronPathNeedTable n) {
        var f = SQL_TABLE_REFERENCE.as("fk_f");
        var b = SQL_TABLE_REFERENCE.as("fk_b");
        org.jooq.Field<Integer> forward = field(select(f.CONSTRAINTS).from(f)
            .where(f.SOURCE_NAME.eq(n.START_SOURCE_NAME), f.TABLE_SCHEMA.eq(n.START_SCHEMA),
                f.TABLE_NAME.eq(n.START_TABLE), f.REFERENCED_SOURCE_NAME.eq(n.LANDING_SOURCE_NAME),
                f.REFERENCED_SCHEMA.eq(n.LANDING_SCHEMA), f.REFERENCED_TABLE.eq(n.LANDING_TABLE)));
        org.jooq.Field<Integer> backward = field(select(b.CONSTRAINTS).from(b)
            .where(b.SOURCE_NAME.eq(n.LANDING_SOURCE_NAME), b.TABLE_SCHEMA.eq(n.LANDING_SCHEMA),
                b.TABLE_NAME.eq(n.LANDING_TABLE), b.REFERENCED_SOURCE_NAME.eq(n.START_SOURCE_NAME),
                b.REFERENCED_SCHEMA.eq(n.START_SCHEMA), b.REFERENCED_TABLE.eq(n.START_TABLE)));
        return coalesce(forward, 0).plus(coalesce(backward, 0));
    }
}

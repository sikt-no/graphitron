package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_AST_TABLE_ENTRY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DISCRIMINATED_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_DISCRIMINATE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOINED_INTERFACE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_JOINED_PARTICIPANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OFF_TABLE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_SHARED_TABLE_MEMBER;
import static no.sikt.graphitron.model.Tables.GRAPHQL_DIRECTIVE_APPLICATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLE_SHAPED_TYPE;
import static no.sikt.graphitron.model.Tables.SQL_TABLE;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.partitionBy;
import static org.jooq.impl.DSL.upper;

/**
 * The capture-cadence writer of {@code graphitron_tabletype}: which catalog table each graph type
 * resolves to, for the types where the catalog answered with exactly one.
 *
 * <p>Called as a stage of the graphitron gatherer, because everything it reads has already been
 * written there: the {@code @table} decode is that gatherer's own and has just flushed, and the
 * catalog crawler runs before it by declared dependency, so the resolution has both sides in hand
 * at the earliest point either exists. Stated here rather than inside the gatherer so the seeding
 * harness can make the same call, a case that seeds a {@code @table} and a table expecting the
 * binding to follow being the same rule and not a second one.
 *
 * <p>Only the settled bindings are rows, and that is the relation's whole claim rather than a
 * filter its readers apply. A spelling two schemas both declare resolves to two tables and to no row
 * here; which types those are is the anti-join against the {@code @table} decode, so ambiguity is
 * still answerable and is answered where the author's writing lives.
 *
 * <p>The key is the graph and the type, which is the settledness itself. A relation admitting an
 * ambiguous binding could carry neither that key nor the cascading foreign key into
 * {@code sql_table}, an unresolved row naming no table to point at.
 *
 * <p>What it resolves is {@code graphitron_table_shaped_type}, written first from its rule: the
 * object and interface types carrying a written {@code @table}, less the types the schema binds to a
 * root operation, read off {@code graphql_root_operation} rather than by name. A binding is that
 * relation's subtype, so a {@code @table} on a union, a scalar, an enum or a root has no binding to
 * resolve, and the refusal is the same unresolved application every other authoring mistake
 * becomes. A type with no {@code name:} binds by its own name; that is the one resolution rule here,
 * and the decode stays what the author wrote.
 *
 * <p>Then, off the bindings just merged, {@code graphitron_joined_participant}: each participant of a
 * discriminated interface bound to a table of its own and the base table it specialises, which the
 * participant join and its defects read further on; and off those, {@code graphitron_joined_interface}:
 * each discriminated interface bound to a table one of whose members is such a participant, whose
 * page read looks those participants up after the page. Then {@code graphitron_discriminate_column}:
 * the column each discriminated container tells its rows apart by, and
 * {@code graphitron_discriminated_participant}: the value that says each of its members. Then
 * {@code graphitron_shared_table_member}: the members of a container sharing a table nothing tells
 * apart, and last {@code graphitron_off_table_member}: the members of a table-bound interface writing
 * no {@code @discriminate} that are bound to another table; the stage refuses each at the container's
 * declaration.
 */
public final class TableTypes {

    private TableTypes() {}

    private static final List<Field<?>> COLUMNS = List.of(GRAPHITRON_TABLETYPE.GRAPH_NAME,
        GRAPHITRON_TABLETYPE.TYPE_NAME, GRAPHITRON_TABLETYPE.NAMED_TYPE_KIND,
        GRAPHITRON_TABLETYPE.TABLE_SOURCE_NAME, GRAPHITRON_TABLETYPE.TABLE_SCHEMA,
        GRAPHITRON_TABLETYPE.TABLE_NAME);

    /**
     * The key and the table, which dependents' foreign keys hold a binding to: a type whose table
     * changed is deleted, what hangs off the old table with it, and inserted again.
     */
    private static final List<Field<?>> IDENTITY = List.of(GRAPHITRON_TABLETYPE.GRAPH_NAME,
        GRAPHITRON_TABLETYPE.TYPE_NAME, GRAPHITRON_TABLETYPE.TABLE_SOURCE_NAME,
        GRAPHITRON_TABLETYPE.TABLE_SCHEMA, GRAPHITRON_TABLETYPE.TABLE_NAME);

    /** Stages the graph's table-shaped types, then their settled bindings; see the class javadoc. */
    public static void derive(DSLContext dsl, String graphName) {
        shapedTypes(dsl, graphName);
        // The table-shaped type's first @table application, and the name it wrote where it wrote
        // one; a bare @table resolves against the type's own name.
        var a = GRAPHQL_DIRECTIVE_APPLICATION;
        var t = GRAPHITRON_AST_TABLE_ENTRY;
        var m = STORE_GRAPH_SOURCE;
        var st = SQL_TABLE;
        var ty = GRAPHITRON_TABLE_SHAPED_TYPE;
        var resolved = dsl
            .select(a.GRAPH_NAME, ty.TYPE_NAME, ty.NAMED_TYPE_KIND, st.SOURCE_NAME,
                st.TABLE_SCHEMA, st.TABLE_NAME,
                count().over(partitionBy(a.GRAPH_NAME, a.COORDINATE)).as("candidates"))
            .from(a)
            .leftJoin(t).on(t.GRAPH_NAME.eq(a.GRAPH_NAME), t.SOURCE_NAME.eq(a.SOURCE_NAME),
                t.SOURCE_LINE.eq(a.SOURCE_LINE), t.SOURCE_COLUMN.eq(a.SOURCE_COLUMN))
            .join(ty).on(ty.GRAPH_NAME.eq(a.GRAPH_NAME)).and(ty.TYPE_NAME.eq(a.COORDINATE))
            .join(m).on(m.GRAPH_NAME.eq(a.GRAPH_NAME))
            .join(st).on(st.SOURCE_NAME.eq(m.SOURCE_NAME))
            .and(st.TABLE_NAME_UPPER.eq(coalesce(t.TABLE_REF_NAME_PART_UPPER, upper(a.COORDINATE))))
            .and(t.TABLE_REF_NAMESPACE_PART_UPPER.isNull()
                .or(st.TABLE_SCHEMA_UPPER.eq(t.TABLE_REF_NAMESPACE_PART_UPPER)))
            .where(a.GRAPH_NAME.eq(graphName))
            .and(a.DIRECTIVE_NAME.eq("table"))
            .and(a.ORDINAL.eq(0))
            .asTable("resolved");
        // Staged, so the call is idempotent and an unchanged binding is not written: capture makes it
        // once per graph, and a caller re-deriving in order to read the result as often as it likes.
        var b = GRAPHITRON_TABLETYPE;
        var key = b.getPrimaryKey().getFields();
        RuleText.fill(dsl, b, key, COLUMNS, dsl
            .select(resolved.field(a.GRAPH_NAME), resolved.field(ty.TYPE_NAME),
                resolved.field(ty.NAMED_TYPE_KIND),
                resolved.field(st.SOURCE_NAME), resolved.field(st.TABLE_SCHEMA),
                resolved.field(st.TABLE_NAME))
            .from(resolved)
            .where(resolved.field("candidates", Integer.class).eq(1)));
        RuleText.prune(dsl, b, IDENTITY, noCondition(), graphName);
        RuleText.merge(dsl, b, key, IDENTITY, COLUMNS, graphName);
        participants(dsl, graphName);
    }

    /**
     * The table-shaped types, staged from their rule; a type that stops carrying {@code @table}, or
     * becomes a root, is deleted, and its binding with it.
     */
    private static void shapedTypes(DSLContext dsl, String graphName) {
        var s = GRAPHITRON_TABLE_SHAPED_TYPE;
        List<Field<?>> key = s.getPrimaryKey().getFields().stream().<Field<?>>map(f -> f).toList();
        List<Field<?>> columns = List.of(s.GRAPH_NAME, s.TYPE_NAME, s.NAMED_TYPE_KIND);
        RuleText.fill(dsl, s, key, columns, "graphitron", "table-types", "graphitron_table_shaped_type_rule",
            graphName);
        RuleText.prune(dsl, s, columns, noCondition(), graphName);
        RuleText.merge(dsl, s, key, columns, columns, graphName);
    }

    /**
     * Who is a participant of which base, for a participant bound to a table of its own: staged from
     * its rule off the bindings just merged, a participant that moves table deleted and written again,
     * so what hangs off it goes with the old table.
     */
    private static void participants(DSLContext dsl, String graphName) {
        var p = GRAPHITRON_JOINED_PARTICIPANT;
        List<Field<?>> key = p.getPrimaryKey().getFields().stream().<Field<?>>map(f -> f).toList();
        List<Field<?>> identity = List.of(p.GRAPH_NAME, p.PARTICIPANT_TYPE, p.BASE_SOURCE_NAME, p.BASE_SCHEMA,
            p.BASE_TABLE, p.DETAIL_SOURCE_NAME, p.DETAIL_SCHEMA, p.DETAIL_TABLE);
        List<Field<?>> columns = List.of(p.GRAPH_NAME, p.PARTICIPANT_TYPE, p.BASE_SOURCE_NAME, p.BASE_SCHEMA,
            p.BASE_TABLE, p.DETAIL_SOURCE_NAME, p.DETAIL_SCHEMA, p.DETAIL_TABLE, p.SOURCE_NAME, p.SOURCE_LINE,
            p.SOURCE_COLUMN);
        RuleText.fill(dsl, p, key, columns, "graphitron", "table-types", "graphitron_joined_participant_rule",
            graphName);
        RuleText.prune(dsl, p, identity, noCondition(), graphName);
        RuleText.merge(dsl, p, key, identity, columns, graphName);
        joinedInterfaces(dsl, graphName);
    }

    /**
     * Which discriminated interfaces have a participant on a table of their own, staged from its rule
     * off the participants just merged; an interface that moves table is deleted and written again.
     */
    private static void joinedInterfaces(DSLContext dsl, String graphName) {
        var j = GRAPHITRON_JOINED_INTERFACE;
        List<Field<?>> key = j.getPrimaryKey().getFields().stream().<Field<?>>map(f -> f).toList();
        List<Field<?>> columns = List.of(j.GRAPH_NAME, j.TYPE_NAME, j.TABLE_SOURCE_NAME, j.TABLE_SCHEMA,
            j.TABLE_NAME);
        RuleText.fill(dsl, j, key, columns, "graphitron", "table-types", "graphitron_joined_interface_rule",
            graphName);
        RuleText.prune(dsl, j, columns, noCondition(), graphName);
        RuleText.merge(dsl, j, key, columns, columns, graphName);
        discriminators(dsl, graphName);
    }

    /**
     * The column each discriminated container tells its rows apart by, then the value that says each of
     * its members, staged from their rules off the bindings just merged; a container whose column
     * changes is deleted and written again, its members' values with it.
     */
    private static void discriminators(DSLContext dsl, String graphName) {
        var c = GRAPHITRON_DISCRIMINATE_COLUMN;
        List<Field<?>> columnKey = List.of(c.GRAPH_NAME, c.TYPE_NAME);
        List<Field<?>> columnColumns = List.of(c.GRAPH_NAME, c.TYPE_NAME, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA,
            c.TABLE_NAME, c.COLUMN_NAME);
        RuleText.fill(dsl, c, columnKey, columnColumns, "graphitron", "table-types",
            "graphitron_discriminate_column_rule", graphName);
        RuleText.prune(dsl, c, columnColumns, noCondition(), graphName);
        RuleText.merge(dsl, c, columnKey, columnColumns, columnColumns, graphName);
        var p = GRAPHITRON_DISCRIMINATED_PARTICIPANT;
        List<Field<?>> key = List.of(p.GRAPH_NAME, p.CONTAINER_NAME, p.MEMBER_TYPE_NAME);
        List<Field<?>> columns = List.of(p.GRAPH_NAME, p.CONTAINER_NAME, p.MEMBER_TYPE_NAME,
            p.DISCRIMINATOR_VALUE);
        RuleText.fill(dsl, p, key, columns, "graphitron", "table-types", "graphitron_discriminated_participant_rule",
            graphName);
        RuleText.prune(dsl, p, columns, noCondition(), graphName);
        RuleText.merge(dsl, p, key, columns, columns, graphName);
        sharedTableMembers(dsl, graphName);
    }

    /**
     * The members of a union or interface sharing a table nothing tells apart, staged from their rule
     * off the bindings and memberships; a member that moves table, or a declaration that moves, is
     * deleted and written again.
     */
    private static void sharedTableMembers(DSLContext dsl, String graphName) {
        var s = GRAPHITRON_SHARED_TABLE_MEMBER;
        List<Field<?>> key = List.of(s.GRAPH_NAME, s.CONTAINER_NAME, s.MEMBER_TYPE_NAME);
        List<Field<?>> columns = List.of(s.GRAPH_NAME, s.CONTAINER_NAME, s.MEMBER_TYPE_NAME,
            s.TABLE_SOURCE_NAME, s.TABLE_SCHEMA, s.TABLE_NAME, s.SOURCE_NAME, s.SOURCE_LINE, s.SOURCE_COLUMN);
        RuleText.fill(dsl, s, key, columns, "graphitron", "table-types", "graphitron_shared_table_member_rule",
            graphName);
        RuleText.prune(dsl, s, columns, noCondition(), graphName);
        RuleText.merge(dsl, s, key, columns, columns, graphName);
        offTableMembers(dsl, graphName);
    }

    /**
     * The members of a table-bound interface writing no {@code @discriminate} that are bound to another
     * table, staged from their rule off the bindings and memberships; a member or an interface that
     * moves table, or a declaration that moves, is deleted and written again.
     */
    private static void offTableMembers(DSLContext dsl, String graphName) {
        var o = GRAPHITRON_OFF_TABLE_MEMBER;
        List<Field<?>> key = List.of(o.GRAPH_NAME, o.CONTAINER_NAME, o.MEMBER_TYPE_NAME);
        List<Field<?>> columns = List.of(o.GRAPH_NAME, o.CONTAINER_NAME, o.MEMBER_TYPE_NAME,
            o.TABLE_SOURCE_NAME, o.TABLE_SCHEMA, o.TABLE_NAME, o.CONTAINER_SOURCE_NAME, o.CONTAINER_SCHEMA,
            o.CONTAINER_TABLE, o.SOURCE_NAME, o.SOURCE_LINE, o.SOURCE_COLUMN);
        RuleText.fill(dsl, o, key, columns, "graphitron", "table-types", "graphitron_off_table_member_rule",
            graphName);
        RuleText.prune(dsl, o, columns, noCondition(), graphName);
        RuleText.merge(dsl, o, key, columns, columns, graphName);
    }
}

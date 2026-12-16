package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_ABSENCE_VALUE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectDistinct;

/**
 * Writes when a nesting occurrence is absent. First it stages
 * {@code graphitron_occurrence_absence_column}, the parent-row columns whose null makes a field under
 * a nesting field absent. Then, a depth at a time from the deepest nesting occurrence, it writes that
 * depth's {@code graphitron_occurrence_provable_member} rows, the fields the query can decide absent
 * and how, and from them {@code graphitron_occurrence_nesting_absence}, each nesting occurrence the
 * query can prove absent and whether any or all of its members decide it. A nesting field is a member
 * its parent can prove only where its own absence row is there, which the depth below wrote. The
 * absence columns merge last, each under its member. Every relation is staged, pruned of what the
 * reading no longer finds and merged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceColumns} and
 * {@link OccurrenceNestings} are staged, the join paths it reads being {@link OccurrenceDepths}'.
 */
public final class OccurrenceAbsences {

    private OccurrenceAbsences() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    /** States the graph's nesting absences, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var o = GRAPHITRON_OCCURRENCE;
        var n = GRAPHITRON_OCCURRENCE_NESTING;
        Integer deepest = dsl.select(max(o.DEPTH)).from(n)
            .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
            .where(n.GRAPH_NAME.eq(graph))
            .fetchOne(0, Integer.class);
        if (deepest == null) {
            return; // no nesting occurrence, so no row: each goes with its nesting occurrence
        }
        var c = GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN;
        List<Field<?>> columnKey = List.of(c.fields());
        RuleText.fill(dsl, c, columnKey, columnKey, "graphitron", STAGE, "graphitron_occurrence_absence_column_rule",
            graph);
        var v = GRAPHITRON_OCCURRENCE_ABSENCE_VALUE;
        List<Field<?>> valueKey = List.of(v.fields());
        RuleText.fill(dsl, v, valueKey, valueKey, "graphitron", STAGE, "graphitron_occurrence_absence_value_rule",
            graph);
        var p = GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
        List<Field<?>> memberKey = List.of(p.GRAPH_NAME, p.COORDINATE);
        List<Field<?>> members = List.of(p.GRAPH_NAME, p.COORDINATE, p.NESTING_COORDINATE, p.PROOF);
        var a = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        List<Field<?>> key = List.of(a.GRAPH_NAME, a.COORDINATE);
        List<Field<?>> columns = List.of(a.GRAPH_NAME, a.COORDINATE, a.MODE);
        for (int depth = deepest; depth >= 0; depth--) {
            var atDepth = select(o.COORDINATE).from(o).where(o.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth));
            var nestingsAtDepth = select(n.COORDINATE).from(n)
                .join(o).on(o.GRAPH_NAME.eq(n.GRAPH_NAME), o.COORDINATE.eq(n.COORDINATE))
                .where(n.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth));
            RuleText.fill(dsl, p, memberKey, members, members(graph, nestingsAtDepth));
            RuleText.prune(dsl, p, members, p.NESTING_COORDINATE.in(atDepth), graph);
            RuleText.merge(dsl, p, memberKey, memberKey, members, graph);
            RuleText.fill(dsl, a, key, columns, "graphitron", STAGE, "graphitron_occurrence_nesting_absence_rule",
                graph, depth);
            RuleText.prune(dsl, a, key, a.COORDINATE.in(atDepth), graph);
            RuleText.merge(dsl, a, key, key, columns, graph);
        }
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.prune(dsl, v, valueKey, noCondition(), graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columnKey, graph);
        RuleText.merge(dsl, v, valueKey, valueKey, valueKey, graph);
    }

    /**
     * The provable members of the nesting occurrences {@code nestings} selects: a COLUMNS member where
     * the staged absence columns hold the field, a VALUES member where the staged absence values hold
     * it, a NESTING member where it is a nesting field with an absence row of its own.
     */
    private static org.jooq.Select<?> members(String graph, org.jooq.Select<org.jooq.Record1<String>> nestings) {
        var o = GRAPHITRON_OCCURRENCE;
        var staged = RuleText.staged(GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN).as("s");
        var sGraph = field(name("s", GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN.GRAPH_NAME.getName()), String.class);
        var sCoordinate = field(name("s", GRAPHITRON_OCCURRENCE_ABSENCE_COLUMN.COORDINATE.getName()), String.class);
        var values = RuleText.staged(GRAPHITRON_OCCURRENCE_ABSENCE_VALUE).as("v");
        var vGraph = field(name("v", GRAPHITRON_OCCURRENCE_ABSENCE_VALUE.GRAPH_NAME.getName()), String.class);
        var vCoordinate = field(name("v", GRAPHITRON_OCCURRENCE_ABSENCE_VALUE.COORDINATE.getName()), String.class);
        var na = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        return selectDistinct(sGraph, sCoordinate, o.PARENT_COORDINATE, inline("COLUMNS"))
            .from(staged)
            .join(o).on(o.GRAPH_NAME.eq(sGraph), o.COORDINATE.eq(sCoordinate))
            .where(o.PARENT_COORDINATE.in(nestings))
            .unionAll(selectDistinct(vGraph, vCoordinate, o.PARENT_COORDINATE, inline("VALUES"))
                .from(values)
                .join(o).on(o.GRAPH_NAME.eq(vGraph), o.COORDINATE.eq(vCoordinate))
                .where(o.PARENT_COORDINATE.in(nestings)))
            .unionAll(select(na.GRAPH_NAME, na.COORDINATE, o.PARENT_COORDINATE, inline("NESTING"))
                .from(na)
                .join(o).on(o.GRAPH_NAME.eq(na.GRAPH_NAME), o.COORDINATE.eq(na.COORDINATE))
                .where(na.GRAPH_NAME.eq(graph), o.PARENT_COORDINATE.in(nestings)));
    }
}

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
 * {@code graphitron_occurrence_absence_column} and {@code graphitron_occurrence_absence_value}, the
 * parent-row columns and the filled values whose null makes a field under a nesting field absent, and
 * from them, once, the COLUMNS and VALUES {@code graphitron_occurrence_provable_member} rows they
 * prove. Then, a depth at a time from the deepest nesting occurrence, it writes that depth's NESTING
 * members and from every member the depth's {@code graphitron_occurrence_nesting_absence}, each
 * nesting occurrence the query can prove absent and whether any or all of its members decide it. A
 * nesting field is a member its parent can prove only where its own absence row is there, which the
 * depth below wrote. The absence columns and values merge last, each under its member. Every relation
 * is staged, pruned of what the reading no longer finds and merged.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceColumns} and
 * {@link OccurrenceNestings} are staged, the join paths it reads being {@link OccurrenceDepths}'.
 */
public final class OccurrenceAbsences {

    private OccurrenceAbsences() {}

    /** The stage whose folder holds the rule files. */
    private static final String STAGE = "occurrence-bindings";

    private static final String COLUMNS = "COLUMNS";
    private static final String VALUES = "VALUES";
    private static final String NESTING = "NESTING";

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
        RuleText.fill(dsl, c, columnKey, columnKey, "graphitron", STAGE,
            List.of("graphitron_occurrence_absence_column_rule", "graphitron_occurrence_absence_constructed_id_rule"),
            List.of(new Object[] {graph}, new Object[] {graph}));
        var v = GRAPHITRON_OCCURRENCE_ABSENCE_VALUE;
        List<Field<?>> valueKey = List.of(v.fields());
        RuleText.fill(dsl, v, valueKey, valueKey, "graphitron", STAGE, "graphitron_occurrence_absence_value_rule",
            graph);
        var p = GRAPHITRON_OCCURRENCE_PROVABLE_MEMBER;
        List<Field<?>> memberKey = List.of(p.GRAPH_NAME, p.COORDINATE);
        List<Field<?>> members = List.of(p.GRAPH_NAME, p.COORDINATE, p.NESTING_COORDINATE, p.PROOF);
        // The COLUMNS and VALUES members, once for every depth: each a projection of its staged evidence,
        // which depends on no absence below it, pruned of its own proof and merged.
        RuleText.fill(dsl, p, memberKey, members, evidenced(c, c.GRAPH_NAME, c.COORDINATE, c.NESTING_COORDINATE, COLUMNS));
        RuleText.prune(dsl, p, members, p.PROOF.eq(COLUMNS), graph);
        RuleText.merge(dsl, p, memberKey, memberKey, members, graph);
        RuleText.fill(dsl, p, memberKey, members, evidenced(v, v.GRAPH_NAME, v.COORDINATE, v.NESTING_COORDINATE, VALUES));
        RuleText.prune(dsl, p, members, p.PROOF.eq(VALUES), graph);
        RuleText.merge(dsl, p, memberKey, memberKey, members, graph);
        var a = GRAPHITRON_OCCURRENCE_NESTING_ABSENCE;
        List<Field<?>> key = List.of(a.GRAPH_NAME, a.COORDINATE);
        List<Field<?>> columns = List.of(a.GRAPH_NAME, a.COORDINATE, a.MODE);
        for (int depth = deepest; depth >= 0; depth--) {
            var atDepth = select(o.COORDINATE).from(o).where(o.GRAPH_NAME.eq(graph), o.DEPTH.eq(depth));
            // The NESTING members, from their rule over the absences a depth below, then this depth's
            // absences, which read every member of a nesting occurrence at the depth.
            RuleText.fill(dsl, p, memberKey, members, "graphitron", STAGE,
                "graphitron_occurrence_provable_member_nesting_rule", graph, depth);
            RuleText.prune(dsl, p, members, p.NESTING_COORDINATE.in(atDepth).and(p.PROOF.eq(NESTING)), graph);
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
     * The members one kind of staged evidence proves, {@code proof}: a projection of the staged
     * absence columns or values, each of which carries the nesting occurrence its field is a member of.
     */
    private static org.jooq.Select<?> evidenced(org.jooq.Table<?> evidence, Field<String> graphName,
                                                Field<String> coordinate, Field<String> nestingCoordinate,
                                                String proof) {
        var staged = RuleText.staged(evidence).as("s");
        return selectDistinct(at("s", graphName), at("s", coordinate), at("s", nestingCoordinate), inline(proof))
            .from(staged);
    }

    /** {@code column} of the staged relation aliased {@code alias}. */
    private static <T> Field<T> at(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getType());
    }
}

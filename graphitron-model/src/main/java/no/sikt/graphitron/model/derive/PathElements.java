package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PARTICIPANT_REFERENCE_REACH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_INFERRED_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_MATCHED_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_WRITTEN_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_WRITTEN_PRIMARY_KEY;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

/**
 * The capture-cadence writer of what each path element names: {@code graphitron_path_element_table}
 * and {@code _routine}, and the key an element rides, {@code graphitron_path_element_key}
 * with a subtype per kind, one row per element and candidate, each staged from its rule beside it.
 *
 * <p>Reads the element entries, written before the first stage, and the catalog family, written
 * before this gatherer starts, so it runs at the base of the stages resolving
 * written references. The tables an element names are staged first, since an inferred or a matched
 * key hangs off the candidate table it comes from. A candidate the reading names again is left as it
 * is, so a relation keyed into these cascades only what is really gone.
 *
 * <p>Then, once the written keys are merged, which bases each joined participant's
 * {@code @discriminator(reference:)} reaches, {@code graphitron_participant_reference_reach}, and each
 * participant's join to its base, {@code graphitron_participant_detail_join}, declared by a reference
 * reaching it or else inferred from the catalog, with the key of the participant's table it covers;
 * the defects judging those joins are raised beside.
 */
public final class PathElements {

    private PathElements() {}

    private static final String GATHERER = "graphitron";
    private static final String STAGE = "path-elements";

    /** Stages the graph's resolutions. */
    public static void derive(DSLContext dsl, String graphName) {
        var t = GRAPHITRON_PATH_ELEMENT_TABLE;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.TABLE_NAME),
            noCondition(), GATHERER, STAGE, "graphitron_path_element_table_rule", graphName);
        var r = GRAPHITRON_PATH_ELEMENT_ROUTINE;
        RuleText.stage(dsl, r, r.getPrimaryKey().getFields(),
            List.of(r.GRAPH_NAME, r.SOURCE_NAME, r.SOURCE_LINE, r.SOURCE_COLUMN, r.ROUTINE_SOURCE_NAME,
                r.TABLE_SCHEMA, r.ROUTINE_NAME),
            noCondition(), GATHERER, STAGE, "graphitron_path_element_routine_rule", graphName);
        keys(dsl, graphName);
        participantJoins(dsl, graphName);
    }

    /**
     * Which bases each joined participant's written reference reaches, then each participant's join to
     * its base, read off it: the declared and the inferred rows each stated by a rule of their own into
     * one stage, which never state one participant and base twice, the inferred rule admitting only a
     * base the reference does not reach. The reach is merged first, since both rules read it.
     */
    private static void participantJoins(DSLContext dsl, String graphName) {
        var x = GRAPHITRON_PARTICIPANT_REFERENCE_REACH;
        RuleText.stage(dsl, x, x.getPrimaryKey().getFields(),
            List.of(x.GRAPH_NAME, x.PARTICIPANT_TYPE, x.BASE_SOURCE_NAME, x.BASE_SCHEMA, x.BASE_TABLE,
                x.CONSTRAINT_SOURCE_NAME, x.CONSTRAINT_SCHEMA, x.CONSTRAINT_TABLE, x.CONSTRAINT_NAME),
            noCondition(), GATHERER, STAGE, "graphitron_participant_reference_reach_rule", graphName);

        var j = GRAPHITRON_PARTICIPANT_DETAIL_JOIN;
        List<Field<?>> jKey = j.getPrimaryKey().getFields().stream().<Field<?>>map(f -> f).toList();
        List<Field<?>> jColumns = List.of(j.GRAPH_NAME, j.PARTICIPANT_TYPE, j.BASE_SOURCE_NAME, j.BASE_SCHEMA,
            j.BASE_TABLE, j.DETAIL_SOURCE_NAME, j.DETAIL_SCHEMA, j.DETAIL_TABLE, j.CONSTRAINT_NAME, j.SOURCE,
            j.KEY_CONSTRAINT);
        RuleText.fill(dsl, j, jKey, jColumns, GATHERER, STAGE,
            List.of("graphitron_participant_detail_join_declared_rule", "graphitron_participant_detail_join_inferred_rule"),
            List.of(new Object[] {graphName}, new Object[] {graphName}));
        RuleText.prune(dsl, j, jKey, noCondition(), graphName);
        RuleText.merge(dsl, j, jKey, jKey, jColumns, graphName);
    }

    /**
     * The key each element rides, a subtype per kind: every subtype filled from its rule, an inferred
     * or a matched key kept only where the element has no written key staged, the supertype filled
     * from the subtypes' staged rows, then pruned leaf to root and merged root to leaf.
     */
    private static void keys(DSLContext dsl, String graphName) {
        var w = GRAPHITRON_PATH_ELEMENT_WRITTEN_KEY;
        var p = GRAPHITRON_PATH_ELEMENT_WRITTEN_PRIMARY_KEY;
        var i = GRAPHITRON_PATH_ELEMENT_INFERRED_KEY;
        var m = GRAPHITRON_PATH_ELEMENT_MATCHED_KEY;
        var k = GRAPHITRON_PATH_ELEMENT_KEY;
        List<Field<?>> wColumns = List.of(w.GRAPH_NAME, w.SOURCE_NAME, w.SOURCE_LINE, w.SOURCE_COLUMN,
            w.CONSTRAINT_SOURCE_NAME, w.CONSTRAINT_SCHEMA, w.CONSTRAINT_TABLE, w.CONSTRAINT_NAME, w.KIND,
            w.MATCHED_BY);
        List<Field<?>> pColumns = List.of(p.GRAPH_NAME, p.SOURCE_NAME, p.SOURCE_LINE, p.SOURCE_COLUMN,
            p.CONSTRAINT_SOURCE_NAME, p.CONSTRAINT_SCHEMA, p.CONSTRAINT_TABLE, p.CONSTRAINT_NAME, p.KIND,
            p.MATCHED_BY);
        List<Field<?>> iColumns = List.of(i.GRAPH_NAME, i.SOURCE_NAME, i.SOURCE_LINE, i.SOURCE_COLUMN,
            i.CONSTRAINT_SOURCE_NAME, i.CONSTRAINT_SCHEMA, i.CONSTRAINT_TABLE, i.CONSTRAINT_NAME,
            i.TABLE_SOURCE_NAME, i.TABLE_SCHEMA, i.TABLE_NAME, i.KIND);
        List<Field<?>> mColumns = List.of(m.GRAPH_NAME, m.SOURCE_NAME, m.SOURCE_LINE, m.SOURCE_COLUMN,
            m.CONSTRAINT_SOURCE_NAME, m.CONSTRAINT_SCHEMA, m.CONSTRAINT_TABLE, m.CONSTRAINT_NAME, m.KIND);
        List<Field<?>> kColumns = List.of(k.GRAPH_NAME, k.SOURCE_NAME, k.SOURCE_LINE, k.SOURCE_COLUMN,
            k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE, k.CONSTRAINT_NAME, k.KIND);
        List<Field<?>> kKey = k.getPrimaryKey().getFields().stream().<Field<?>>map(f -> f).toList();
        var kIdentity = new ArrayList<Field<?>>(kKey);
        kIdentity.add(k.KIND);

        RuleText.fill(dsl, w, w.getPrimaryKey().getFields(), wColumns, GATHERER, STAGE,
            "graphitron_path_element_written_key_rule", graphName);
        RuleText.fill(dsl, p, p.getPrimaryKey().getFields(), pColumns, GATHERER, STAGE,
            "graphitron_path_element_written_primary_key_rule", graphName);
        RuleText.fill(dsl, i, i.getPrimaryKey().getFields(), iColumns, GATHERER, STAGE,
            "graphitron_path_element_inferred_key_rule", graphName);
        RuleText.fill(dsl, m, m.getPrimaryKey().getFields(), mColumns, GATHERER, STAGE,
            "graphitron_path_element_matched_key_rule", graphName);
        // An element naming a key it resolves rides that key, and infers or matches none.
        dropWhereWritten(dsl, i, w, p);
        dropWhereWritten(dsl, m, w, p);

        // The supertype's rows, one per element and key, an inferred key under two candidate tables
        // being one key.
        org.jooq.Select<org.jooq.Record> rows = ofStaged(dsl, w, kColumns)
            .union(ofStaged(dsl, p, kColumns))
            .union(ofStaged(dsl, i, kColumns))
            .union(ofStaged(dsl, m, kColumns));
        RuleText.fill(dsl, k, kKey, kColumns, rows);

        RuleText.prune(dsl, w, w.getPrimaryKey().getFields(), noCondition(), graphName);
        RuleText.prune(dsl, p, p.getPrimaryKey().getFields(), noCondition(), graphName);
        RuleText.prune(dsl, i, i.getPrimaryKey().getFields(), noCondition(), graphName);
        RuleText.prune(dsl, m, m.getPrimaryKey().getFields(), noCondition(), graphName);
        RuleText.prune(dsl, k, kIdentity, noCondition(), graphName);
        RuleText.merge(dsl, k, kKey, kIdentity, kColumns, graphName);
        RuleText.merge(dsl, w, w.getPrimaryKey().getFields(), w.getPrimaryKey().getFields(), wColumns, graphName);
        RuleText.merge(dsl, p, p.getPrimaryKey().getFields(), p.getPrimaryKey().getFields(), pColumns, graphName);
        RuleText.merge(dsl, i, i.getPrimaryKey().getFields(), i.getPrimaryKey().getFields(), iColumns, graphName);
        RuleText.merge(dsl, m, m.getPrimaryKey().getFields(), m.getPrimaryKey().getFields(), mColumns, graphName);
    }

    /** Deletes the staged rows of {@code derived} at an element {@code written} or {@code primary} stages a row for. */
    private static void dropWhereWritten(DSLContext dsl, Table<?> derived, Table<?> written, Table<?> primary) {
        var d = RuleText.staged(derived);
        dsl.deleteFrom(d).where(stagedAt(d, written).or(stagedAt(d, primary))).execute();
    }

    /** Whether {@code written}'s stage holds a row at the element {@code row} is at. */
    private static Condition stagedAt(Table<?> row, Table<?> written) {
        var s = RuleText.staged(written).as("written");
        return exists(selectOne().from(s).where(
            staged("written", GRAPHITRON_PATH_ELEMENT_KEY.SOURCE_NAME).eq(field(row.getQualifiedName().append("SOURCE_NAME"), String.class)),
            staged("written", GRAPHITRON_PATH_ELEMENT_KEY.SOURCE_LINE).eq(field(row.getQualifiedName().append("SOURCE_LINE"), Integer.class)),
            staged("written", GRAPHITRON_PATH_ELEMENT_KEY.SOURCE_COLUMN).eq(field(row.getQualifiedName().append("SOURCE_COLUMN"), Integer.class))));
    }

    /** The supertype's {@code columns} of {@code subtype}'s staged rows, by name. */
    private static org.jooq.Select<org.jooq.Record> ofStaged(DSLContext dsl, Table<?> subtype,
                                                            List<Field<?>> columns) {
        return dsl.select(columns.stream().<org.jooq.SelectFieldOrAsterisk>map(c -> staged("s", c)).toList())
            .from(RuleText.staged(subtype).as("s"));
    }

    /** {@code column} under {@code alias}, read by name. */
    private static <T> Field<T> staged(String alias, Field<T> column) {
        return field(name(alias, column.getName()), column.getDataType());
    }
}

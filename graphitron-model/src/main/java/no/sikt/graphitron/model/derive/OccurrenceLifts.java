package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SelectField;
import org.jooq.impl.DSL;

import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LIFT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
import static no.sikt.graphitron.model.derive.OccurrenceProducers.atDepth;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.noCondition;

/**
 * What each child producer takes off its source's value, its source key, and the query an occurrence
 * starts from a derived table of keys, its lift, from its source key or from the records its own call
 * or write returned: the members of the source's class that could hand a
 * producer its source key, a depth at a time inside {@link OccurrenceDepths} after the depth's sources,
 * whose object names the class, since the accessor paths read them; then, in
 * {@link OccurrenceBindings}, each producer's source key and the lift its query starts from it, a
 * selection's batch key and a service's key parameter alike, from the stage's rule file for each way
 * of taking the keys, and the rest each from the rule file of its name: the member an
 * {@code ACCESSOR} source key reads through, the columns a source key is read off and its lift binds,
 * and whether the lift's query answers each key in a slot of its own.
 *
 * <p>Each is staged, so a member, key, lift or accessor this reading no longer states is gone before
 * anything reads it.
 */
public final class OccurrenceLifts {

    private OccurrenceLifts() {}

    /**
     * The members that could hand each producer at {@code depth} its source key, staged: the depth's
     * rows hold exactly this reading's once it returns.
     */
    public static void writeCandidates(DSLContext dsl, String graph, int depth) {
        var c = GRAPHITRON_OCCURRENCE_SOURCE_KEY_CANDIDATE;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME,
                c.SLOT_METHOD_NAME, c.SLOT_DESCRIPTOR),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SLOT_SOURCE_NAME, c.SLOT_CLASS_NAME, c.SLOT_METHOD_NAME,
                c.SLOT_DESCRIPTOR, c.FOUND_BY, c.TABLE_SOURCE_NAME, c.TABLE_SCHEMA, c.TABLE_NAME, c.KEY_OF),
            atDepth(c.GRAPH_NAME, c.COORDINATE, depth),
            "graphitron", "occurrence-depths", "graphitron_occurrence_source_key_candidate_rule", graph, depth);
    }

    /**
     * The source keys the producers take and the lifts their queries start from them, then the source
     * keys' members, columns and slots. A rule file per way of taking the keys states each source key
     * with the start and path of each query it starts, a row per need the producer walks, or one row
     * walking none, a call's starting nothing: the lifts are staged off the rows that start a query,
     * one per need, and the source keys are those rows' source keys, each once. Pruned leaf to root
     * and merged root to leaf, so a lift that no longer starts from its source key, or a source key no
     * longer read the way its details say, takes them with it.
     */
    public static void write(DSLContext dsl, String graph) {
        var k = GRAPHITRON_OCCURRENCE_SOURCE_KEY;
        var l = GRAPHITRON_OCCURRENCE_LIFT;
        var keyKey = List.of(k.GRAPH_NAME, k.COORDINATE);
        var keyColumns = List.of(k.GRAPH_NAME, k.COORDINATE, k.READ, k.ARITY, k.KEY_SOURCE_NAME, k.KEY_SCHEMA,
            k.KEY_TABLE, k.KEY_CONSTRAINT, k.KEY_OF);
        var keyIdentity = List.of(k.GRAPH_NAME, k.COORDINATE, k.READ);
        // The rules' rows: each source key, with the path and start of a lift starting from it, a row
        // per lift, so the stage is keyless until each source key is left once below.
        var ruleColumns = new java.util.ArrayList<Field<?>>(keyColumns);
        ruleColumns.add(l.PATH_TARGET_TYPE);
        ruleColumns.add(l.START);
        // A rule file per way of taking the keys: through a member, off rows handed over, by a
        // service, or off a row graphitron selected.
        var rules = List.of("graphitron_occurrence_source_key_member_rule",
            "graphitron_occurrence_source_key_handed_rule", "graphitron_occurrence_source_key_service_rule",
            "graphitron_occurrence_source_key_selected_rule");
        RuleText.fill(dsl, k, List.of(), ruleColumns, "graphitron", "occurrence-bindings", rules,
            Collections.nCopies(rules.size(), new Object[] {graph}));
        var liftKey = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE);
        var liftColumns = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE, l.ORIGIN, l.WALKS_PATH, l.START);
        var liftIdentity = List.of(l.GRAPH_NAME, l.COORDINATE, l.LANDING_TYPE, l.ORIGIN);
        // Every row whose rule states a start starts a query from its source key; a call's states none.
        // It walks the need its rule names and lands as that need's type, a lift per need, else walks
        // none and lands as its field's type. The re-read of the records an occurrence's own call or
        // write returned is its own rule's.
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var ft = GRAPHITRON_FIELD_TARGET;
        RuleText.fill(dsl, l, List.of(), liftColumns, dsl
            .select(List.<SelectField<?>>of(staged(k.GRAPH_NAME), staged(k.COORDINATE),
                DSL.coalesce(staged(l.PATH_TARGET_TYPE), ft.TARGET_TYPE_NAME), inline("SOURCE"),
                DSL.field(staged(l.PATH_TARGET_TYPE).isNotNull()), staged(l.START)))
            .from(RuleText.staged(k).as("s"))
            .join(o).on(o.GRAPH_NAME.eq(staged(k.GRAPH_NAME)), o.COORDINATE.eq(staged(k.COORDINATE)))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(ft).on(ft.GRAPH_NAME.eq(f.GRAPH_NAME), ft.TYPE_NAME.eq(f.TYPE_NAME),
                ft.FIELD_NAME.eq(f.FIELD_NAME))
            .where(staged(l.START).isNotNull()));
        addRuleRows(dsl, l, liftColumns, "graphitron_occurrence_lift_result_rule", graph);
        // Each source key once: the lifts of one producer start from its one source key, so its rows
        // state it alike and all but one go. Rows stating it otherwise stay, and collide on its key.
        once(dsl, k, keyColumns, l.PATH_TARGET_TYPE);
        RuleText.prune(dsl, l, liftIdentity, noCondition(), graph);
        RuleText.prune(dsl, k, keyIdentity, noCondition(), graph);
        RuleText.merge(dsl, k, keyKey, keyIdentity, keyColumns, graph);
        RuleText.merge(dsl, l, liftKey, liftIdentity, liftColumns, graph);
        var a = GRAPHITRON_OCCURRENCE_SOURCE_KEY_ACCESSOR;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.READ, a.SLOT_SOURCE_NAME, a.SLOT_CLASS_NAME, a.SLOT_METHOD_NAME,
                a.SLOT_DESCRIPTOR),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_source_key_accessor_rule",
            graph);
        // Each source key's columns, with where each of its lifts binds each, none for a call: a row
        // per lift and position, the source key's columns left once off the rule's rows, the lifts'
        // off the ones they bind.
        var c = GRAPHITRON_OCCURRENCE_SOURCE_KEY_COLUMN;
        var b = GRAPHITRON_OCCURRENCE_LIFT_COLUMN;
        var columnKey = List.of(c.GRAPH_NAME, c.COORDINATE, c.KEY_POSITION);
        var columnColumns = List.of(c.GRAPH_NAME, c.COORDINATE, c.READ, c.KEY_POSITION, c.READ_SOURCE_NAME,
            c.READ_SCHEMA, c.READ_TABLE, c.READ_COLUMN);
        var columnRuleColumns = new java.util.ArrayList<Field<?>>(columnColumns);
        columnRuleColumns.addAll(List.of(b.LANDING_TYPE, b.BOUND_SOURCE_NAME, b.BOUND_SCHEMA, b.BOUND_TABLE,
            b.BOUND_COLUMN));
        RuleText.fill(dsl, c, List.of(), columnRuleColumns, "graphitron", "occurrence-bindings",
            "graphitron_occurrence_source_key_column_rule", graph);
        var boundKey = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.KEY_POSITION);
        var boundColumns = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.ORIGIN, b.KEY_POSITION,
            b.BOUND_SOURCE_NAME, b.BOUND_SCHEMA, b.BOUND_TABLE, b.BOUND_COLUMN, b.READ_SOURCE_NAME, b.READ_SCHEMA,
            b.READ_TABLE, b.READ_COLUMN);
        // A bound column is the lift's that starts from the source key, landing as the rule's row says,
        // and reads its value off the source key's column.
        RuleText.fill(dsl, b, List.of(), boundColumns, dsl
            .select(List.<SelectField<?>>of(staged(c.GRAPH_NAME), staged(c.COORDINATE), staged(b.LANDING_TYPE),
                inline("SOURCE"), staged(c.KEY_POSITION), staged(b.BOUND_SOURCE_NAME), staged(b.BOUND_SCHEMA),
                staged(b.BOUND_TABLE), staged(b.BOUND_COLUMN), staged(c.READ_SOURCE_NAME), staged(c.READ_SCHEMA),
                staged(c.READ_TABLE), staged(c.READ_COLUMN)))
            .from(RuleText.staged(c).as("s"))
            .where(staged(b.BOUND_COLUMN).isNotNull()));
        // Each source key column once: every lift of a producer reads its values off the one source
        // key's columns, so its rows state each alike and all but one go.
        once(dsl, c, columnColumns, b.LANDING_TYPE);
        // A re-read's columns, read off the records returned, from its own rule over the lifts merged.
        addRuleRows(dsl, b, boundColumns, "graphitron_occurrence_lift_result_column_rule", graph);
        // The read column is identity too: a source key's column read another way is pruned with the
        // lift's column referencing it before the source key's column is merged.
        var boundIdentity = List.of(b.GRAPH_NAME, b.COORDINATE, b.LANDING_TYPE, b.KEY_POSITION, b.ORIGIN,
            b.READ_SOURCE_NAME, b.READ_SCHEMA, b.READ_TABLE, b.READ_COLUMN);
        RuleText.prune(dsl, b, boundIdentity, noCondition(), graph);
        RuleText.prune(dsl, c, columnKey, noCondition(), graph);
        RuleText.merge(dsl, c, columnKey, columnKey, columnColumns, graph);
        RuleText.merge(dsl, b, boundKey, boundIdentity, boundColumns, graph);
        var sl = GRAPHITRON_OCCURRENCE_LIFT_SLOT;
        RuleText.stage(dsl, sl, List.of(sl.GRAPH_NAME, sl.COORDINATE, sl.LANDING_TYPE),
            List.of(sl.GRAPH_NAME, sl.COORDINATE, sl.LANDING_TYPE), noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_lift_slot_rule",
            graph);
    }

    /**
     * Leaves each of {@code target}'s staged rows once where the stage holds it a row per lift:
     * deletes a staged row where another states the same {@code columns} and a lesser {@code by},
     * the column telling one lift's row from another's. A row whose {@code by} is null, stated where
     * nothing is lifted, is the only row of its kind. Rows that differ in any of {@code columns} all
     * stay, so a disagreement collides on the target's key at its merge rather than one of them being
     * kept unseen.
     */
    private static void once(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> columns,
                             Field<String> by) {
        var stage = RuleText.staged(target);
        java.util.function.BiFunction<org.jooq.Name, String, Field<Object>> at =
            (table, column) -> DSL.field(table.append(column), Object.class);
        var other = DSL.name("o");
        dsl.deleteFrom(stage)
            .whereExists(DSL.selectOne().from(stage.as(other))
                .where(columns.stream()
                    .map(col -> at.apply(other, col.getName()).isNotDistinctFrom(
                        at.apply(stage.getQualifiedName(), col.getName())))
                    .toList())
                .and(DSL.field(other.append(by.getName()), String.class)
                    .lt(DSL.field(stage.getQualifiedName().append(by.getName()), String.class))))
            .execute();
    }

    /**
     * Adds one of the stage's rules' rows for {@code graph} to {@code target}'s stage table, filled
     * just before: {@code columns}, by their names. The stage is keyless, the store's own key holding
     * the rows apart when they merge, so a statement replayed over its own rows writes them again
     * rather than colliding.
     */
    private static void addRuleRows(DSLContext dsl, org.jooq.Table<?> target, List<? extends Field<?>> columns,
                                    String rule, String graph) {
        var rows = RuleText.table("graphitron", "occurrence-bindings", rule, graph).as("r");
        dsl.insertInto(RuleText.staged(target))
            .columns(columns.stream().map(col -> DSL.field(DSL.name(col.getName()))).toList())
            .select(DSL.select(columns.stream()
                    .<SelectField<?>>map(col -> DSL.field(DSL.name("r", col.getName().toUpperCase(
                        java.util.Locale.ROOT)), col.getDataType()))
                    .toList())
                .from(rows))
            .execute();
    }

    /** {@code column}, by its name, of a stage table under the alias {@link #write} gives it. */
    private static <T> Field<T> staged(Field<T> column) {
        return DSL.field(DSL.name("s", column.getName()), column.getDataType());
    }
}

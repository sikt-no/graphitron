package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_COLUMN_READ;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONDITION_PARENT_KEYS_FILL;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_CONSTRUCT_SLOT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-bindings} stage: what each occurrence binds once {@link OccurrenceDepths} has
 * resolved where every occurrence's rows come from. Where each {@code @construct}'s mapping entries
 * land in their parent ({@link ArgMappingLandings#constructs}), the producers' lifts, the pivots and their slots, the node ids, the columns
 * a node id's key is carried back to through its path's one foreign key, and the key
 * columns argMapping paths project out of them, the columns and how a caller's value becomes each, the nesting fields read off their
 * parent's row, the vouchers, the {@code @externalField} expressions and their calls, the tables and
 * the {@code @condition}
 * calls applied to them and what each condition method takes, each over the whole graph from its rule
 * file in the stage's folder, staged, the bindings a kind at a time; and last which
 * projection reads each field occurrence, a depth at a time, and the table-bound types whose
 * projection reads the session, a pass at a time until one adds nothing, and when each nesting
 * occurrence is absent ({@link OccurrenceAbsences}).
 *
 * <p>Nothing in the depths reads these, so they are written once rather than a depth at a time.
 * Each step reads the ones before it: the columns skip what a node id binds, a table binding is
 * refused where a column or node id binds, and a condition is applied to the tables bound. Last,
 * the defects of a node id no binding could be written for and of an expression no call could be
 * pinned for, from the stage's own rule, and the key columns under each unresolved projection.
 */
public final class OccurrenceBindings {

    private OccurrenceBindings() {}

    /**
     * Writes the stage's relations, each staged as it is written, the bindings a kind at a time, and
     * last its defects and their key columns; the session closure a depth at a time.
     */
    public static void derive(DSLContext dsl, String graph) {
        // Where each @construct's mapping entries land in their parent, a column of its row or a chain
        // of members on its object, now that the depths have said which: the column and foreign node
        // id bindings under a construct and the value fills read them.
        ArgMappingLandings.constructs(dsl, graph);
        // Which column fills each construct slot under each construct occurrence, off those landings:
        // the column and foreign node id bindings and a constructed node's id fills each join it.
        var sc = GRAPHITRON_CONSTRUCT_SLOT_COLUMN;
        var scKey = sc.getPrimaryKey().getFields();
        RuleText.stage(dsl, sc, scKey, List.of(sc.fields()), noCondition(), "graphitron", "occurrence-bindings",
            "graphitron_construct_slot_column_rule", graph);
        // The nesting fields first: a producer beneath one is lifted off the row it reads.
        OccurrenceNestings.write(dsl, graph);
        OccurrenceLifts.write(dsl, graph);
        // The pivots and their slots before the bindings of other kinds, whose places a field gives up
        // when it becomes a slot and takes back when it stops being one.
        OccurrencePivots.write(dsl, graph);
        // The table each lift reads off, once the pivots name the tables theirs aggregate.
        OccurrenceLifts.writeTables(dsl, graph);
        OccurrenceNodeIds.write(dsl, graph);
        OccurrenceForeignNodeIds.write(dsl, graph);
        OccurrenceNodeIdCarriedColumns.write(dsl, graph);
        LandingKeyColumns.write(dsl, graph);
        OccurrenceColumns.write(dsl, graph);
        OccurrenceColumnConversions.write(dsl, graph);
        // What each field answers the column it reads as, its own or its pivot's.
        var cr = GRAPHITRON_OCCURRENCE_COLUMN_READ;
        RuleText.stage(dsl, cr, cr.getPrimaryKey().getFields(), List.of(cr.fields()), noCondition(), "graphitron",
            "occurrence-bindings", "graphitron_occurrence_column_read_rule", graph);
        // What fills each slot a nesting type's fields read, off the column and foreign node id bindings.
        OccurrenceSlotFills.write(dsl, graph);
        OccurrenceVouchers.write(dsl, graph);
        OccurrenceExpressions.write(dsl, graph);
        // The getters the fields with arguments read off an object are read by, and what fills them.
        OccurrenceGetters.write(dsl, graph);
        OccurrenceTables.write(dsl, graph);
        OccurrenceFilterTerms.write(dsl, graph);
        OccurrenceConditions.write(dsl, graph);
        // The scope of each root read, off the table bindings this reading alone now holds.
        OccurrenceReadScopes.derive(dsl, graph);
        // The conditions a field's filter applies for its row inputs, each over the need it lands
        // by, once the conditions and the row inputs hold this reading's rows alone.
        OccurrenceFilterConditions.derive(dsl, graph);
        // What each condition method takes, once the conditions and their fills hold this reading's
        // rows alone.
        OccurrenceConditionSignatures.derive(dsl, graph);
        // Which lifts answer each key in a slot of its own: none a field's filter holds rows back from.
        OccurrenceLifts.writeSlots(dsl, graph);
        // The participant fields a discriminated read scopes each participant by.
        ParticipantFields.derive(dsl, graph);
        // Which projection reads each field occurrence, once the nesting fields hold this reading's
        // rows alone; then the inline calls of each projection; then the types whose projection reads
        // the session, closing over those calls and seeded by the conditions.
        OccurrenceProjections.derive(dsl, graph);
        OccurrenceInlineCalls.derive(dsl, graph);
        ProjectionSessions.derive(dsl, graph);
        // When each nesting occurrence is absent, off the columns and the nesting fields above.
        OccurrenceAbsences.derive(dsl, graph);
        // The $parentKeys pairs filled, by the parameter and the table the batch is keyed on; then the
        // $parentKeys entries refused and the key columns an unresolved projection could have meant,
        // which the stage's defect rules raise their strings' defects from.
        var pk = GRAPHITRON_CONDITION_PARENT_KEYS_FILL;
        RuleText.stage(dsl, pk, pk.getPrimaryKey().getFields(), pk.getPrimaryKey().getFields(), noCondition(),
            "graphitron", "occurrence-bindings", "graphitron_condition_parent_keys_fill_rule", graph);
        // The components a constructed record holds, once every fill's type is stated, so the node id
        // shapes at occurrence-builds can read a constructed node's key slot types.
        ConstructComponents.writeComponents(dsl, graph);
        EntryDefectKeyColumns.derive(dsl, graph, EntryDefects.BINDINGS.stage());
        EntryDefects.derive(dsl, graph, EntryDefects.OCCURRENCE_BINDING_PARTS, EntryDefects.BINDINGS,
            EntryDefects.METHOD_BINDINGS, EntryDefects.GETTERS, EntryDefects.GETTER_MEMBERS, EntryDefects.FIELD_READS, EntryDefects.FILTER_CONDITIONS,
            EntryDefects.NESTINGS, EntryDefects.FOREIGN_NODE_IDS, EntryDefects.HANDED_IDS,
            EntryDefects.PIVOT_COLUMNS, EntryDefects.SOURCE_KEYS);
        EntryDefectTables.derivePivotColumns(dsl, graph, EntryDefects.PIVOT_COLUMNS.stage());
    }

    /**
     * The binding's columns, every one of them its key, the kind with the place: what each writer
     * stages, prunes and merges on, so a place another stage bound as another kind fails on the
     * primary key rather than being taken over.
     */
    static final List<Field<?>> BINDING_KEY = List.of(GRAPHITRON_OCCURRENCE_BINDING.GRAPH_NAME,
        GRAPHITRON_OCCURRENCE_BINDING.COORDINATE, GRAPHITRON_OCCURRENCE_BINDING.BOUND,
        GRAPHITRON_OCCURRENCE_BINDING.KIND);

    /**
     * Stages the bindings of {@code kind} from {@code stage}'s rule file {@code rule}, a kind no subtype
     * row details, or not every row of: pruned of the kind's rows the reading no longer states, the
     * kind being the slice, and merged.
     */
    static void stageKind(DSLContext dsl, String graph, String kind, String stage, String rule) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.stage(dsl, b, BINDING_KEY, BINDING_KEY, b.KIND.eq(kind), "graphitron", stage, rule, graph);
    }

    /**
     * Stages {@code subtype}'s rows from {@code stage}'s rule file {@code rule} and derives the bindings
     * they hang under from the staged rows; prunes the subtype's rows {@code subtypeSlice} admits, then
     * the bindings {@code bindingSlice} admits, that the reading no longer states; and merges the
     * bindings, then the subtype. {@code columns} are the subtype's in the rule's select list's order,
     * {@code key} its primary key, and {@code parameters} bind {@code ?1} and on, the graph first.
     */
    static void stageSubtype(DSLContext dsl, String graph, Table<?> subtype, List<? extends Field<?>> key,
                             List<? extends Field<?>> columns, Condition subtypeSlice, Condition bindingSlice,
                             String stage, String rule, Object... parameters) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.fill(dsl, subtype, key, columns, "graphitron", stage, rule, parameters);
        RuleText.fill(dsl, b, BINDING_KEY, BINDING_KEY, dsl
            .selectDistinct(at(b.GRAPH_NAME), at(b.COORDINATE), at(b.BOUND), at(b.KIND))
            .from(RuleText.staged(subtype).as("s")));
        RuleText.prune(dsl, subtype, key, subtypeSlice, graph);
        RuleText.prune(dsl, b, BINDING_KEY, bindingSlice, graph);
        RuleText.merge(dsl, b, BINDING_KEY, BINDING_KEY, BINDING_KEY, graph);
        RuleText.merge(dsl, subtype, key, key, columns, graph);
    }

    /** {@code column} of the staged subtype, which names the binding's columns as the binding does. */
    private static <T> Field<T> at(Field<T> column) {
        return field(name("s", column.getName()), column.getDataType());
    }
}

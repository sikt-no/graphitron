package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TENANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TAKEN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_NAMED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_FILTERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-tenants} stage: each {@code $tenant} pair and {@code @tenant} an author names a
 * call's tenant by, into {@code graphitron_occurrence_tenant_named}, then the call each names the
 * tenant of, into {@code graphitron_occurrence_binding_tenant}, then every value each call's tenant is
 * read from, into {@code graphitron_occurrence_tenant_slot} and the subtype naming what the slot rests
 * on, and the slots that only filter, into {@code graphitron_occurrence_tenant_slot_filtering}, then
 * what takes each argument and input field, into {@code graphitron_occurrence_taken}, then the stage's
 * own defects; each from the stage's rule files and staged, the tenant bindings with the
 * {@code graphitron_occurrence_binding} rows derived from them.
 *
 * <p>Runs after {@link OccurrenceBuilds}, off the landings, the column and node id bindings and the
 * classes the inputs are built into, all upstream of it.
 */
public final class OccurrenceTenants {

    private OccurrenceTenants() {}

    private static final String TENANT = "TENANT";

    /** This stage, whose folder holds its rule files. */
    private static final String STAGE = "occurrence-tenants";

    /** States the graph's tenant bindings, slots and defects, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        named(dsl, graph);
        bindings(dsl, graph);
        slots(dsl, graph);
        filtering(dsl, graph);
        taken(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.TENANTS, EntryDefects.ARGUMENT_READS, EntryDefects.FILTER_COLUMNS,
            EntryDefects.GENERATED_SCALARS);
        EntryDefectTables.deriveFilterColumns(dsl, graph, EntryDefects.TENANTS.stage());
    }

    /**
     * The slots that only filter inside the tenant another slot decides, read off the slots just
     * staged, so after them; a slot pruned above takes its row with it.
     */
    private static void filtering(DSLContext dsl, String graph) {
        var f = GRAPHITRON_OCCURRENCE_TENANT_SLOT_FILTERING;
        RuleText.stage(dsl, f, List.of(f.GRAPH_NAME, f.PRODUCER_COORDINATE, f.SLOT),
            List.of(f.GRAPH_NAME, f.PRODUCER_COORDINATE, f.SLOT, f.DECIDING_SLOT), noCondition(),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_filtering_rule", graph);
    }

    /**
     * Each value an author names a call's tenant by, in either spelling, with where it is written;
     * ahead of the bindings and the defects, which read it.
     */
    private static void named(DSLContext dsl, String graph) {
        var n = GRAPHITRON_OCCURRENCE_TENANT_NAMED;
        RuleText.stage(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE, n.CALL_COORDINATE, n.CALL, n.ORIGIN),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.CALL_COORDINATE, n.CALL, n.ORIGIN, n.BINDS, n.KEY_POSITION,
                n.SOURCE_NAME, n.SOURCE_LINE, n.SOURCE_COLUMN),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_tenant_named_rule", graph);
    }

    /**
     * What takes each argument and input field, the tenant bindings and slots above among the binders,
     * so it is staged after them and before the defects read it.
     */
    private static void taken(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_TAKEN;
        var key = List.of(t.GRAPH_NAME, t.COORDINATE, t.TAKEN_BY);
        RuleText.stage(dsl, t, key, key, noCondition(), "graphitron", STAGE, "graphitron_occurrence_taken_rule", graph);
    }

    /**
     * The {@code TENANT} binding of each value an author names a call's tenant by, staged, and its
     * supertype row derived from it, the kind being the slice; ahead of the slots, which rest on it.
     */
    private static void bindings(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OCCURRENCE_BINDING_TENANT;
        // The primary key's bound is generated, the stage table generating it alike.
        OccurrenceBindings.stageSubtype(dsl, graph, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.BOUND),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL_COORDINATE, t.CALL, t.KIND, t.ORIGIN, t.KEY_POSITION),
            noCondition(), GRAPHITRON_OCCURRENCE_BINDING.KIND.eq(TENANT),
            STAGE, "graphitron_occurrence_binding_tenant_rule", graph);
    }

    /**
     * Every slot, its supertype rows with how its value is present, and each subtype's rows carrying
     * what the slot rests on, each level filled from its own rule; then the subtypes pruned and the slot
     * pruned on its key and kind, which a subtype's foreign key holds it to, so a slot whose kind changed
     * is deleted and inserted again; then the slot merged, and the subtypes after it.
     */
    private static void slots(DSLContext dsl, String graph) {
        var s = GRAPHITRON_OCCURRENCE_TENANT_SLOT;
        var slotKey = List.of(s.GRAPH_NAME, s.PRODUCER_COORDINATE, s.SLOT);
        var slotIdentity = List.of(s.GRAPH_NAME, s.PRODUCER_COORDINATE, s.SLOT, s.KIND);
        var slotColumns = List.of(s.GRAPH_NAME, s.PRODUCER_COORDINATE, s.SLOT, s.KIND, s.COORDINATE,
            s.KEY_POSITION, s.GUARANTEED, s.PER_ELEMENT, s.OWN_ARGUMENT);
        RuleText.fill(dsl, s, slotKey, slotColumns, "graphitron", STAGE, "graphitron_occurrence_tenant_slot_rule", graph);
        var a = GRAPHITRON_OCCURRENCE_TENANT_SLOT_AUTHORED;
        var c = GRAPHITRON_OCCURRENCE_TENANT_SLOT_COLUMN;
        var k = GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;
        var subtypes = List.of(
            new Subtype(a, List.of(a.GRAPH_NAME, a.PRODUCER_COORDINATE, a.SLOT),
                List.of(a.GRAPH_NAME, a.PRODUCER_COORDINATE, a.SLOT, a.KIND),
                List.of(a.GRAPH_NAME, a.PRODUCER_COORDINATE, a.SLOT, a.KIND, a.COORDINATE),
                "graphitron_occurrence_tenant_slot_authored_rule"),
            new Subtype(c, List.of(c.GRAPH_NAME, c.PRODUCER_COORDINATE, c.SLOT),
                List.of(c.GRAPH_NAME, c.PRODUCER_COORDINATE, c.SLOT, c.KIND),
                List.of(c.GRAPH_NAME, c.PRODUCER_COORDINATE, c.SLOT, c.KIND, c.COORDINATE, c.BOUND),
                "graphitron_occurrence_tenant_slot_column_rule"),
            new Subtype(k, List.of(k.GRAPH_NAME, k.PRODUCER_COORDINATE, k.SLOT),
                List.of(k.GRAPH_NAME, k.PRODUCER_COORDINATE, k.SLOT, k.KIND),
                List.of(k.GRAPH_NAME, k.PRODUCER_COORDINATE, k.SLOT, k.KIND, k.COORDINATE, k.BOUND, k.POSITION),
                "graphitron_occurrence_tenant_slot_node_id_key_rule"));
        for (var subtype : subtypes) {
            RuleText.fill(dsl, subtype.table(), subtype.key(), subtype.columns(), "graphitron", STAGE, subtype.rule(),
                graph);
        }
        for (var subtype : subtypes) {
            RuleText.prune(dsl, subtype.table(), subtype.identity(), noCondition(), graph);
        }
        RuleText.prune(dsl, s, slotIdentity, noCondition(), graph);
        RuleText.merge(dsl, s, slotKey, slotIdentity, slotColumns, graph);
        for (var subtype : subtypes) {
            RuleText.merge(dsl, subtype.table(), subtype.key(), subtype.identity(), subtype.columns(), graph);
        }
    }

    /** A subtype of the slot: its table, key, key and kind, columns in its rule's order, and rule file. */
    private record Subtype(Table<?> table, List<? extends Field<?>> key, List<? extends Field<?>> identity,
                           List<? extends Field<?>> columns, String rule) {}
}

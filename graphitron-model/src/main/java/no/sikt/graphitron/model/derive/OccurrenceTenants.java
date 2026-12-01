package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_BINDING_TENANT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TAKEN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_AUTHORED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_FILTERING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;

/**
 * The {@code occurrence-tenants} stage: the call each {@code $tenant} pair or {@code @tenant} names the
 * tenant of, into {@code graphitron_occurrence_binding_tenant}, then every value each call's tenant is
 * read from, into {@code graphitron_occurrence_tenant_slot} and the subtype naming what the slot rests
 * on, and the slots that only filter, into {@code graphitron_occurrence_tenant_slot_filtering}, then
 * what takes each argument and input field, into {@code graphitron_occurrence_taken}, then the stage's
 * own defects; each from the stage's rule files, marked and swept.
 *
 * <p>Runs after {@link OccurrenceBuilds}, off the landings, the column and node id bindings and the
 * classes the inputs are built into, all upstream of it.
 */
public final class OccurrenceTenants {

    private OccurrenceTenants() {}

    private static final String TENANT = "TENANT";

    /** This stage, whose folder holds its rule files. */
    private static final String STAGE = "occurrence-tenants";

    /** States the graph's tenant bindings, slots and defects, and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        bindings(dsl, graph, touchedAt);
        slots(dsl, graph, touchedAt);
        var s = GRAPHITRON_OCCURRENCE_TENANT_SLOT;
        dsl.deleteFrom(s).where(s.GRAPH_NAME.eq(graph), s.TOUCHED_AT.ne(touchedAt)).execute();
        filtering(dsl, graph, touchedAt);
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        dsl.deleteFrom(b).where(b.GRAPH_NAME.eq(graph), b.KIND.eq(TENANT), b.TOUCHED_AT.ne(touchedAt)).execute();
        taken(dsl, graph, touchedAt);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.TENANTS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.ARGUMENT_READS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.FILTER_COLUMNS);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.GENERATED_SCALARS);
        EntryDefectTables.deriveFilterColumns(dsl, graph, touchedAt, EntryDefects.TENANTS.stage());
    }

    /**
     * The slots that only filter inside the tenant another slot decides, read off the slots just
     * written, so after them; a slot swept above takes its row with it.
     */
    private static void filtering(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var f = GRAPHITRON_OCCURRENCE_TENANT_SLOT_FILTERING;
        RuleText.write(dsl, f, List.of(f.GRAPH_NAME, f.PRODUCER_COORDINATE, f.SLOT),
            List.of(f.GRAPH_NAME, f.PRODUCER_COORDINATE, f.SLOT, f.DECIDING_SLOT, f.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_filtering_rule", graph, touchedAt);
        dsl.deleteFrom(f).where(f.GRAPH_NAME.eq(graph), f.TOUCHED_AT.ne(touchedAt)).execute();
    }

    /**
     * What takes each argument and input field, the tenant bindings and slots above among the binders,
     * so it is written after them and before the defects read it.
     */
    private static void taken(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OCCURRENCE_TAKEN;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.TAKEN_BY),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.TAKEN_BY, t.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_taken_rule", graph, touchedAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph), t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    /** The {@code TENANT} binding of each value an author names a call's tenant by, and its supertype row. */
    private static void bindings(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var b = GRAPHITRON_OCCURRENCE_BINDING;
        RuleText.write(dsl, b, List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND),
            List.of(b.GRAPH_NAME, b.COORDINATE, b.BOUND, b.KIND, b.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_binding_tenant_binding_rule", graph, touchedAt);
        var t = GRAPHITRON_OCCURRENCE_BINDING_TENANT;
        // The binding's own key, every column of it written: the primary key's bound is generated.
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL_COORDINATE, t.CALL),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.CALL_COORDINATE, t.CALL, t.KIND, t.ORIGIN, t.KEY_POSITION,
                t.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_binding_tenant_rule", graph, touchedAt);
    }

    /**
     * Every slot, its supertype rows with how its value is present, then each subtype's rows carrying
     * what the slot rests on.
     */
    private static void slots(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var s = GRAPHITRON_OCCURRENCE_TENANT_SLOT;
        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.PRODUCER_COORDINATE, s.SLOT),
            List.of(s.GRAPH_NAME, s.PRODUCER_COORDINATE, s.SLOT, s.KIND, s.COORDINATE, s.KEY_POSITION,
                s.GUARANTEED, s.PER_ELEMENT, s.OWN_ARGUMENT, s.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_rule", graph, touchedAt);
        var a = GRAPHITRON_OCCURRENCE_TENANT_SLOT_AUTHORED;
        RuleText.write(dsl, a, List.of(a.GRAPH_NAME, a.PRODUCER_COORDINATE, a.SLOT),
            List.of(a.GRAPH_NAME, a.PRODUCER_COORDINATE, a.SLOT, a.KIND, a.COORDINATE, a.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_authored_rule", graph, touchedAt);
        var c = GRAPHITRON_OCCURRENCE_TENANT_SLOT_COLUMN;
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.PRODUCER_COORDINATE, c.SLOT),
            List.of(c.GRAPH_NAME, c.PRODUCER_COORDINATE, c.SLOT, c.KIND, c.COORDINATE, c.BOUND, c.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_column_rule", graph, touchedAt);
        var k = GRAPHITRON_OCCURRENCE_TENANT_SLOT_NODE_ID_KEY;
        RuleText.write(dsl, k, List.of(k.GRAPH_NAME, k.PRODUCER_COORDINATE, k.SLOT),
            List.of(k.GRAPH_NAME, k.PRODUCER_COORDINATE, k.SLOT, k.KIND, k.COORDINATE, k.BOUND, k.POSITION,
                k.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_tenant_slot_node_id_key_rule", graph, touchedAt);
    }
}

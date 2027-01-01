package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_NULL_CLEAR;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_HANDED_LOOKUP;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-lookup-keys} stage: the keys a caller narrows each list by, into
 * {@code graphitron_occurrence_lookup_key}, from its rule file over the whole graph, staged, and the column of
 * the reading table each key position lands on, into {@code graphitron_occurrence_lookup_key_landing}; then the
 * producers owing their answer in the order of their input, into
 * {@code graphitron_occurrence_input_order}, a list {@code @lookupKey} among them read off the keys just
 * staged; then, for each update and delete, the key its input covers, into
 * {@code graphitron_occurrence_identifying_write_key}, the columns its input binds and their roles, into
 * {@code graphitron_occurrence_identifying_write_column}, the columns it binds more than once, into
 * {@code graphitron_occurrence_identifying_write_overlap}, the one clause of its statement each column
 * lands in, into {@code graphitron_occurrence_identifying_write_clause}, the columns every write's
 * RETURNING carries, the primary key, a node key an id it hands encodes, and the columns an update or
 * a delete matches on, into {@code graphitron_occurrence_producer_write_returning}, what a key matching
 * no row reads as, into
 * {@code graphitron_occurrence_identifying_write}, and what an explicit null for an update's nullable
 * reference clears, into {@code graphitron_occurrence_identifying_write_null_clear}, each read off those
 * staged before it; last, the defects of a {@code @lookupKey} those keys cannot state, of a delete whose
 * input names no row or admits no reading of a miss, and of an update whose input names no row or sets
 * what it cannot, from the stage's own rules.
 *
 * <p>After {@link OccurrenceBindings}, since a key is an argument's or input field's column or node id
 * binding at the table the list's own binding reads, or a node id {@link OccurrenceNodeIdCarriedColumns}
 * carries back to it. A key whose position moves keeps no row at its old position: a key is pruned on
 * every column, so one the reading no longer states as it stands is deleted before the merge inserts it
 * anew, and the unique key on the key's position never meets a stale row.
 */
public final class OccurrenceLookupKeys {

    private OccurrenceLookupKeys() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-lookup-keys";

    /** Stages the stage's relations, then its defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var k = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var key = List.of(k.GRAPH_NAME, k.COORDINATE, k.BOUND, k.KEY_COORDINATE);
        var columns = List.of(k.GRAPH_NAME, k.COORDINATE, k.BOUND, k.KEY_COORDINATE, k.KEY_BOUND, k.KEY_KIND,
            k.ARGUMENT_ORDINAL, k.FIELD_ORDINAL);
        RuleText.fill(dsl, k, key, columns, "graphitron", STAGE, "graphitron_occurrence_lookup_key_rule", graph);
        RuleText.prune(dsl, k, columns, noCondition(), graph);
        RuleText.merge(dsl, k, key, columns, columns, graph);
        // Where each key position lands on the reading table, off the keys just merged: a key pruned
        // above takes its landings with it, and they are staged again here.
        var kl = GRAPHITRON_OCCURRENCE_LOOKUP_KEY_LANDING;
        RuleText.stage(dsl, kl, List.of(kl.GRAPH_NAME, kl.COORDINATE, kl.BOUND, kl.KEY_COORDINATE, kl.POSITION),
            List.of(kl.GRAPH_NAME, kl.COORDINATE, kl.BOUND, kl.KEY_COORDINATE, kl.POSITION, kl.KEY_BOUND, kl.KEY_KIND,
                kl.NODE_TYPE_NAME, kl.TABLE_SOURCE_NAME, kl.TABLE_SCHEMA, kl.TABLE_NAME, kl.COLUMN_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_lookup_key_landing_rule", graph);
        // The lookups whose rows their parent's records decide, which two of the defect rules below read.
        var hl = GRAPHITRON_OCCURRENCE_HANDED_LOOKUP;
        RuleText.stage(dsl, hl, List.of(hl.GRAPH_NAME, hl.COORDINATE),
            List.of(hl.GRAPH_NAME, hl.COORDINATE, hl.TABLE_SOURCE_NAME, hl.TABLE_SCHEMA, hl.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_handed_lookup_rule", graph);
        var io = GRAPHITRON_OCCURRENCE_INPUT_ORDER;
        RuleText.stage(dsl, io, List.of(io.GRAPH_NAME, io.COORDINATE),
            List.of(io.GRAPH_NAME, io.COORDINATE, io.ARGUMENT_COORDINATE, io.DECLARED_BY),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_input_order_rule", graph);
        var ik = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_KEY;
        RuleText.stage(dsl, ik, List.of(ik.GRAPH_NAME, ik.COORDINATE),
            List.of(ik.GRAPH_NAME, ik.COORDINATE, ik.KIND, ik.KEY_CONSTRAINT, ik.TABLE_SOURCE_NAME, ik.TABLE_SCHEMA,
                ik.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_key_rule", graph);
        var wc = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_COLUMN;
        RuleText.stage(dsl, wc, List.of(wc.GRAPH_NAME, wc.COORDINATE, wc.INPUT_COORDINATE, wc.COLUMN_NAME),
            List.of(wc.GRAPH_NAME, wc.COORDINATE, wc.INPUT_COORDINATE, wc.COLUMN_NAME, wc.ROLE, wc.KIND,
                wc.POSITION, wc.TABLE_SOURCE_NAME, wc.TABLE_SCHEMA, wc.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_column_rule", graph);
        var ov = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_OVERLAP;
        RuleText.stage(dsl, ov, List.of(ov.GRAPH_NAME, ov.COORDINATE, ov.COLUMN_NAME),
            List.of(ov.GRAPH_NAME, ov.COORDINATE, ov.COLUMN_NAME, ov.KIND, ov.READING, ov.TABLE_SOURCE_NAME,
                ov.TABLE_SCHEMA, ov.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_overlap_rule", graph);
        var cl = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_CLAUSE;
        RuleText.stage(dsl, cl, List.of(cl.GRAPH_NAME, cl.COORDINATE, cl.COLUMN_NAME),
            List.of(cl.GRAPH_NAME, cl.COORDINATE, cl.COLUMN_NAME, cl.KIND, cl.CLAUSE,
                cl.TABLE_SOURCE_NAME, cl.TABLE_SCHEMA, cl.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_clause_rule", graph);
        // Every write's RETURNING, an insert's among them: the columns an update or a delete matches on
        // are the clauses just staged, so the relation is written here rather than beside the node id
        // decisions it also reads.
        var wr = GRAPHITRON_OCCURRENCE_PRODUCER_WRITE_RETURNING;
        RuleText.stage(dsl, wr, List.of(wr.GRAPH_NAME, wr.COORDINATE, wr.COLUMN_NAME),
            List.of(wr.GRAPH_NAME, wr.COORDINATE, wr.COLUMN_NAME, wr.TABLE_SOURCE_NAME, wr.TABLE_SCHEMA,
                wr.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_producer_write_returning_rule", graph);
        var iw = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
        RuleText.stage(dsl, iw, List.of(iw.GRAPH_NAME, iw.COORDINATE),
            List.of(iw.GRAPH_NAME, iw.COORDINATE, iw.KIND, iw.ON_MISS),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_rule", graph);
        var nc = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_NULL_CLEAR;
        RuleText.stage(dsl, nc, List.of(nc.GRAPH_NAME, nc.COORDINATE, nc.INPUT_COORDINATE, nc.COLUMN_NAME),
            List.of(nc.GRAPH_NAME, nc.COORDINATE, nc.INPUT_COORDINATE, nc.COLUMN_NAME, nc.KIND, nc.CLEARS),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_null_clear_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.LOOKUP_KEYS, EntryDefects.LOOKUP_KEY_FIELDS,
            EntryDefects.SINGLE_LOOKUPS,
            EntryDefects.IDENTIFYING_WRITES,
            EntryDefects.IDENTIFYING_WRITE_SETS);
    }
}

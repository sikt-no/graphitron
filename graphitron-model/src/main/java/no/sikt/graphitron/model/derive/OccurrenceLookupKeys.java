package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_MATCH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-lookup-keys} stage: the keys a caller narrows each list by, into
 * {@code graphitron_occurrence_lookup_key}, from its rule file over the whole graph, staged; then the
 * producers owing their answer in the order of their input, into
 * {@code graphitron_occurrence_input_order}, a list {@code @lookupKey} among them read off the keys just
 * staged; then the columns each update's or delete's input binds and their roles, into
 * {@code graphitron_occurrence_identifying_write_column}, and the key the input covers with what a key
 * matching no row reads as, into {@code graphitron_occurrence_identifying_write}, and how many rows the
 * write matches and hands, into {@code graphitron_occurrence_identifying_write_match}, read off the
 * columns just staged; last, the defects of a {@code @lookupKey} those keys cannot state, of a delete whose input
 * names no row or admits no reading of a miss, and of an update whose input names no row or sets what it
 * cannot, from the stage's own rules.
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
        var io = GRAPHITRON_OCCURRENCE_INPUT_ORDER;
        RuleText.stage(dsl, io, List.of(io.GRAPH_NAME, io.COORDINATE),
            List.of(io.GRAPH_NAME, io.COORDINATE, io.ARGUMENT_COORDINATE, io.DECLARED_BY),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_input_order_rule", graph);
        var wc = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_COLUMN;
        RuleText.stage(dsl, wc, List.of(wc.GRAPH_NAME, wc.COORDINATE, wc.INPUT_COORDINATE, wc.COLUMN_NAME),
            List.of(wc.GRAPH_NAME, wc.COORDINATE, wc.INPUT_COORDINATE, wc.COLUMN_NAME, wc.ROLE, wc.KIND,
                wc.POSITION, wc.TABLE_SOURCE_NAME, wc.TABLE_SCHEMA, wc.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_column_rule", graph);
        var iw = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE;
        RuleText.stage(dsl, iw, List.of(iw.GRAPH_NAME, iw.COORDINATE),
            List.of(iw.GRAPH_NAME, iw.COORDINATE, iw.KEY_CONSTRAINT, iw.ON_MISS, iw.TABLE_SOURCE_NAME,
                iw.TABLE_SCHEMA, iw.TABLE_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_rule", graph);
        var im = GRAPHITRON_OCCURRENCE_IDENTIFYING_WRITE_MATCH;
        RuleText.stage(dsl, im, List.of(im.GRAPH_NAME, im.COORDINATE),
            List.of(im.GRAPH_NAME, im.COORDINATE, im.MATCHES, im.HANDS),
            noCondition(), "graphitron", STAGE, "graphitron_occurrence_identifying_write_match_rule", graph);
        EntryDefects.derive(dsl, graph, EntryDefects.LOOKUP_KEYS, EntryDefects.IDENTIFYING_WRITES,
            EntryDefects.IDENTIFYING_WRITE_SETS);
    }
}

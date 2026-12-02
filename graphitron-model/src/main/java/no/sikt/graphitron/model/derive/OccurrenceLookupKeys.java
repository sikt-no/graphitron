package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-lookup-keys} stage: the keys a caller narrows each list by, into
 * {@code graphitron_occurrence_lookup_key}, from its rule file over the whole graph, staged; then the
 * producers owing their answer in the order of their input, into
 * {@code graphitron_occurrence_input_order}, a list {@code @lookupKey} among them read off the keys just
 * staged; last, the defects of a {@code @lookupKey} those keys cannot state, from the stage's own rule.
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

    /** Stages the stage's relations, then writes its defects, marked with this reading. */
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
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.LOOKUP_KEYS);
    }
}

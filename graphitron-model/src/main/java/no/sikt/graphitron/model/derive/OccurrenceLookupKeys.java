package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_INPUT_ORDER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-lookup-keys} stage: the keys a caller narrows each list by, into
 * {@code graphitron_occurrence_lookup_key}, from its rule file over the whole graph, then swept; then
 * the producers owing their answer in the order of their input, into
 * {@code graphitron_occurrence_input_order}, a list {@code @lookupKey} among them read off the keys just
 * written; last, the defects of a {@code @lookupKey} those keys cannot state, from the stage's own rule.
 *
 * <p>After {@link OccurrenceBindings}, since a key is an argument's or input field's column or node id
 * binding at the table the list's own binding reads, or a node id {@link OccurrenceNodeIdCarriedColumns}
 * carries back to it. A key whose position moves keeps no row at its
 * old position: the rows this reading does not restate go before it writes, so the unique key on the
 * key occurrence never meets a stale row.
 */
public final class OccurrenceLookupKeys {

    private OccurrenceLookupKeys() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-lookup-keys";

    /** Writes the stage's relation and its defects, marked with this reading. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var k = GRAPHITRON_OCCURRENCE_LOOKUP_KEY;
        var columns = List.of(k.GRAPH_NAME, k.COORDINATE, k.BOUND, k.KEY_COORDINATE, k.KEY_BOUND, k.KEY_KIND,
            k.ARGUMENT_ORDINAL, k.FIELD_ORDINAL);
        RuleText.sweep(dsl, k, columns, noCondition(), "graphitron", STAGE, "graphitron_occurrence_lookup_key_rule",
            graph, touchedAt);
        var marked = new ArrayList<Field<?>>(columns);
        marked.add(k.TOUCHED_AT);
        RuleText.write(dsl, k, List.of(k.GRAPH_NAME, k.COORDINATE, k.BOUND, k.KEY_COORDINATE), marked,
            "graphitron", STAGE, "graphitron_occurrence_lookup_key_rule", graph, touchedAt);
        dsl.deleteFrom(k).where(k.GRAPH_NAME.eq(graph), k.TOUCHED_AT.ne(touchedAt)).execute();
        inputOrders(dsl, graph, touchedAt);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.LOOKUP_KEYS);
    }

    /**
     * The producers owing their answer in the order of their input, off the stage's input order rule
     * file: one row per producer, its list argument and what declares it restated on conflict, then the
     * rows this reading did not mark swept.
     */
    private static void inputOrders(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var io = GRAPHITRON_OCCURRENCE_INPUT_ORDER;
        RuleText.write(dsl, io, List.of(io.GRAPH_NAME, io.COORDINATE),
            List.of(io.GRAPH_NAME, io.COORDINATE, io.ARGUMENT_COORDINATE, io.DECLARED_BY, io.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_input_order_rule", graph, touchedAt);
        dsl.deleteFrom(io).where(io.GRAPH_NAME.eq(graph), io.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

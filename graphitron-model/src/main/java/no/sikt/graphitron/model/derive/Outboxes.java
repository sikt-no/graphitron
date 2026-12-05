package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_MESSAGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_NAMED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_ROUTINE_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_WRITTEN_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * The outbox stage of the graphitron anchor phase: the table the configuration names, which the
 * target and the defects both read, the outbox targets the configuration resolves to in the
 * catalog, and each {@code @outbox} as the message its field's call writes, then the defects those
 * break.
 *
 * <p>Then each message's keys as written, the one entry writing each, and from them its keys as the
 * parameters of its call, each read off its landing's binding. Each relation is staged from its
 * {@code _rule}, a message before its keys so a message that goes takes its keys by cascade. The defects are this stage's own rule, {@link EntryDefects#OUTBOX}, written
 * last with the argMapping entries under them, so they read the rows this stage has just written.
 * Runs after the occurrences and their producers, which a message's placement is judged against.
 */
public final class Outboxes {

    private Outboxes() {}

    /**
     * Writes {@code graph}'s named table, targets and messages, then the argMapping entries whose source misfits
     * a payload key, then the defects, a string's raised from its entries.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        copy(dsl, graph, GRAPHITRON_OUTBOX_NAMED_TABLE, "graphitron_outbox_named_table_rule");
        copy(dsl, graph, GRAPHITRON_OUTBOX_TARGET, "graphitron_outbox_target_rule");
        copy(dsl, graph, GRAPHITRON_OUTBOX_ROUTINE_TARGET, "graphitron_outbox_routine_target_rule");
        messages(dsl, graph);
        writtenKeys(dsl, graph);
        keys(dsl, graph);
        ArgMappingPairDefects.derive(dsl, graph, ArgMappingPairDefects.OUTBOX, EntryDefects.OUTBOX.stage());
        EntryDefects.derive(dsl, graph, EntryDefects.OUTBOX);
    }

    private static void messages(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OUTBOX_MESSAGE;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OUTCOME, t.EVENT,
                t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.OCCURRENCE_GRAPH_REF,
                t.OCCURRENCE_COORDINATE_REF, t.WRITTEN_IN),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_message_rule", graph);
    }

    /** Each message's keys as written, the entry writing each, which the key rule's arms read. */
    private static void writtenKeys(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OUTBOX_WRITTEN_KEY;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME, t.ORIGIN, t.POSITION, t.BOUND_TO),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_written_key_rule", graph);
    }

    /** Each message's keys, from the key rule, staged. */
    private static void keys(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OUTBOX_KEY;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME, t.ORIGIN, t.POSITION, t.FILL,
                t.READS, t.SOURCE_PATH, t.LANDING_COORDINATE, t.COLUMN_NAME, t.NODE_TYPE_NAME,
                t.KEY_POSITION, t.OUTCOME_TYPE_NAME, t.ERRORS_FIELD_NAME),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_key_rule", graph);
    }

    /**
     * Stages {@code rule}'s rows for {@code graph} into {@code target}, which has the rule's columns
     * by name, in its own order, and is keyed by the graph alone.
     */
    private static void copy(DSLContext dsl, String graph, Table<? extends Record> target, String rule) {
        Field<String> graphColumn = target.field("GRAPH_NAME", String.class);
        RuleText.stage(dsl, target, List.of(graphColumn), List.of(target.fields()), noCondition(),
            "graphitron", "outbox", rule, graph);
    }
}

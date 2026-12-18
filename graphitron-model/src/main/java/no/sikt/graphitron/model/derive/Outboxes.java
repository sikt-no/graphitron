package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_MUTATION_WRITER;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT_APPLIED;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_MESSAGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_NAMED_TABLE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_PAYLOAD_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_ROUTINE_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_TARGET_FAULT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_WRITTEN_KEY;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_OUTBOX_BEGIN;
import static org.jooq.impl.DSL.noCondition;

/**
 * The outbox stage of the graphitron anchor phase: the table the configuration names, which the
 * target and the defects both read, the outbox targets the configuration resolves to in the
 * catalog, why a target does not resolve where it does not, and each {@code @outbox} as the message its field's call writes, then the defects those
 * break.
 *
 * <p>Then the configured payloads' keys, resolved once for the graph, each message's keys as written,
 * the one entry writing each, and from them its keys as the
 * parameters of its call, each read off its landing's binding. Each relation is staged from its
 * {@code _rule}, a message before its keys so a message that goes takes its keys by cascade. In a
 * graph that configures begin messages, the context of each field that writes one follows, every
 * mutation writer with an {@code @outbox} or, under {@code EVERY_MUTATION}, every one: the begin message
 * its transactions open with, configured or its own, the applied message that is, and its continuation.
 *
 * <p>The defects are written last, so they read the rows this stage has just written, and at two kinds
 * of place: entry defects at each {@code @outbox} from this stage's own rules, {@link EntryDefects#OUTBOX}
 * among them, with the argMapping entries under them; and, under {@code EVERY_MUTATION}, where every
 * mutation writer writes through the outbox block, configuration defects at the element of the block
 * stating each fault, through {@link ConfigurationDefects#write}.
 * Runs after the occurrences and their producers, which a message's placement is judged against.
 */
public final class Outboxes {

    private Outboxes() {}

    /**
     * Writes {@code graph}'s named table, targets and messages, then the defects, a string's raised
     * from the argMapping entries whose source misfits a payload key, each entry a part of its detail.
     */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        copy(dsl, graph, GRAPHITRON_OUTBOX_NAMED_TABLE, "graphitron_outbox_named_table_rule");
        copy(dsl, graph, GRAPHITRON_OUTBOX_TARGET, "graphitron_outbox_target_rule");
        copy(dsl, graph, GRAPHITRON_OUTBOX_ROUTINE_TARGET, "graphitron_outbox_routine_target_rule");
        copy(dsl, graph, GRAPHITRON_OUTBOX_TARGET_FAULT, "graphitron_outbox_target_fault_rule");
        messages(dsl, graph);
        payloadKeys(dsl, graph);
        writtenKeys(dsl, graph);
        keys(dsl, graph);
        contexts(dsl, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.OUTBOX_PARTS, EntryDefects.OUTBOX, EntryDefects.OUTBOX_BEGIN);
        ConfigurationDefects.write(dsl, graph, "outbox", "graphitron_outbox_configuration_defect_rule");
    }

    /**
     * Each field's context in a graph that configures begin messages, after the messages it reads its
     * applied begin message from, then its two subtypes.
     */
    private static void contexts(DSLContext dsl, String graph) {
        var c = GRAPHITRON_OUTBOX_CONTEXT;
        RuleText.stage(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.SOURCE, c.EVENT, c.WRITTEN_IN),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_context_rule", graph);
        var a = GRAPHITRON_OUTBOX_CONTEXT_APPLIED;
        RuleText.stage(dsl, a, List.of(a.GRAPH_NAME, a.COORDINATE),
            List.of(a.GRAPH_NAME, a.COORDINATE, a.ORDINAL),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_context_applied_rule", graph);
        var n = GRAPHITRON_OUTBOX_CONTEXT_CONTINUATION;
        RuleText.stage(dsl, n, List.of(n.GRAPH_NAME, n.COORDINATE),
            List.of(n.GRAPH_NAME, n.COORDINATE, n.EVENT),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_context_continuation_rule", graph);
        // Under EVERY_MUTATION every writer the model admits has a context; one without is a fault of
        // the rule above, never of the schema, so it stops the run rather than leaving a writer
        // whose rows a reader of the change stream would take as context-less.
        var w = GRAPHITRON_OCCURRENCE_MUTATION_WRITER;
        var b = STORE_GRAPH_OUTBOX_BEGIN;
        var missing = dsl.select(w.COORDINATE)
            .from(w)
            .join(b).on(b.GRAPH_NAME.eq(w.GRAPH_NAME), b.FIELDS.eq("EVERY_MUTATION"))
            .where(w.GRAPH_NAME.eq(graph))
            .andNotExists(DSL.selectOne().from(c)
                .where(c.GRAPH_NAME.eq(w.GRAPH_NAME), c.COORDINATE.eq(w.COORDINATE)))
            .orderBy(w.COORDINATE)
            .fetch(w.COORDINATE);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Graphitron generator bug (outbox): the build configures a begin"
                + " message for every mutation field, and the store states no context for " + missing);
        }
    }

    private static void messages(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OUTBOX_MESSAGE;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OUTCOME, t.EVENT,
                t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.OCCURRENCE_GRAPH_REF,
                t.OCCURRENCE_COORDINATE_REF, t.WRITTEN_IN),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_message_rule", graph);
    }

    /** Each configured payload entry a fill reaches, once for the graph, which the key rule copies. */
    private static void payloadKeys(DSLContext dsl, String graph) {
        var t = GRAPHITRON_OUTBOX_PAYLOAD_KEY;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.PAYLOAD, t.POSITION),
            List.of(t.GRAPH_NAME, t.PAYLOAD, t.POSITION, t.KEY_NAME, t.FILL, t.SOURCE_PATH),
            noCondition(), "graphitron", "outbox", "graphitron_outbox_payload_key_rule", graph);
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

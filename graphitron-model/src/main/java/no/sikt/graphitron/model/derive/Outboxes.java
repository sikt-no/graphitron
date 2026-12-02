package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.TableField;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_MESSAGE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_ROUTINE_TARGET;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OUTBOX_TARGET;

/**
 * The outbox stage of the graphitron anchor phase: the outbox targets the configuration resolves to
 * in the catalog, and each {@code @outbox} as the message its field's call writes, then the defects
 * those break.
 *
 * <p>Then each message's keys, the parameters of its call, each read off its landing's binding. Each
 * relation is written from its {@code _rule} view, marked with the reading's instant and
 * swept of the graph's rows a reading did not mark. The defects are this stage's own rule,
 * {@link EntryDefects#OUTBOX}, written last with the argMapping entries under them, so they read the
 * rows this stage has just written. Runs
 * after the occurrences and their producers, which a message's placement is judged against.
 */
public final class Outboxes {

    private Outboxes() {}

    /** Writes {@code graph}'s targets and messages, then their defects. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        copy(dsl, graph, touchedAt, GRAPHITRON_OUTBOX_TARGET, "graphitron_outbox_target_rule",
            GRAPHITRON_OUTBOX_TARGET.TOUCHED_AT);
        copy(dsl, graph, touchedAt, GRAPHITRON_OUTBOX_ROUTINE_TARGET,
            "graphitron_outbox_routine_target_rule", GRAPHITRON_OUTBOX_ROUTINE_TARGET.TOUCHED_AT);
        messages(dsl, graph, touchedAt);
        keys(dsl, graph, touchedAt);
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.OUTBOX);
        ArgMappingPairDefects.derive(dsl, graph, ArgMappingPairDefects.OUTBOX, EntryDefects.OUTBOX.stage());
    }

    private static void messages(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OUTBOX_MESSAGE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.DIRECTIVE_NAME, t.ORDINAL, t.OUTCOME, t.EVENT,
                t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.OCCURRENCE_GRAPH_REF,
                t.OCCURRENCE_COORDINATE_REF, t.WRITTEN_IN, t.TOUCHED_AT),
            "graphitron", "outbox", "graphitron_outbox_message_rule", graph, touchedAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    /** Each message's keys, from the key rule, marked and swept. */
    private static void keys(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_OUTBOX_KEY;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME),
            List.of(t.GRAPH_NAME, t.COORDINATE, t.ORDINAL, t.KEY_NAME, t.ORIGIN, t.POSITION, t.FILL,
                t.READS, t.SOURCE_PATH, t.LANDING_COORDINATE, t.COLUMN_NAME, t.NODE_TYPE_NAME,
                t.KEY_POSITION, t.OUTCOME_TYPE_NAME, t.ERRORS_FIELD_NAME, t.TOUCHED_AT),
            "graphitron", "outbox", "graphitron_outbox_key_rule", graph, touchedAt);
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).and(t.TOUCHED_AT.ne(touchedAt)).execute();
    }

    /**
     * Upserts {@code rule}'s rows for {@code graph} into {@code target}, which has the rule's columns
     * by name and a mark, keyed by the graph alone, then sweeps what the reading did not mark.
     */
    private static void copy(DSLContext dsl, String graph, LocalDateTime touchedAt,
                             Table<? extends Record> target, String rule,
                             TableField<? extends Record, LocalDateTime> mark) {
        List<Field<?>> columns = new ArrayList<>();
        for (Field<?> column : target.fields()) {
            if (!column.equals(mark)) {
                columns.add(column);
            }
        }
        columns.add(mark);
        Field<String> graphColumn = target.field("GRAPH_NAME", String.class);
        RuleText.write(dsl, target, List.of(graphColumn), columns, "graphitron", "outbox", rule, graph, touchedAt);
        dsl.deleteFrom(target).where(graphColumn.eq(graph)).and(mark.ne(touchedAt)).execute();
    }
}

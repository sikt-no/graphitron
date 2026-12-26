package no.sikt.graphitron.model.capture.code;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static no.sikt.graphitron.model.Tables.CODE_ENTRY_SLOT_NAME_READING;
import static no.sikt.graphitron.model.Tables.CODE_ENTRY_VERSION;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT_NAME;
import static no.sikt.graphitron.model.Tables.STORE_GRAPH_SOURCE;
import static no.sikt.graphitron.model.Tables.STORE_SOURCE;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

/**
 * The stage writing {@code code_read_slot_name}: each name a class offers its members under, with how
 * many members it reaches there, from the stage's rule {@code code_read_slot_name_rule}.
 *
 * <p>The code gatherer's anchor stage after {@link GraphClasses}. What it writes is a function of one
 * entry's read slots, so it is the entry's and every graph reading the entry shares it; it runs per
 * graph only because a stage does, and derives for the graph's entries whose read slots were written
 * since their names were derived, {@code code_entry_slot_name_reading} against
 * {@code code_entry_version}, compared as equal values, as {@link ClassExits} does for its exits. The
 * rule runs once per entry, each staged into the one stage table, which is then pruned and merged
 * over those entries alone.
 */
public final class SlotNames {

    private SlotNames() {}

    private static final List<Field<?>> COLUMNS = List.of(CODE_READ_SLOT_NAME.SOURCE_NAME,
        CODE_READ_SLOT_NAME.CLASS_NAME, CODE_READ_SLOT_NAME.SLOT_NAME, CODE_READ_SLOT_NAME.REACH);

    private static final List<Field<?>> KEY = COLUMNS.subList(0, 3);

    /** Derives the slot names of every entry of the graph whose read slots were written since they were. */
    public static void write(DSLContext dsl, String graph, LocalDateTime readAt) {
        if (graph == null) {
            return;
        }
        var s = STORE_SOURCE;
        var m = STORE_GRAPH_SOURCE;
        var r = CODE_ENTRY_SLOT_NAME_READING;
        var v = CODE_ENTRY_VERSION;
        Condition slots = v.SOURCE_NAME.eq(s.SOURCE_NAME).and(v.RELATION_NAME.eq(EntryVersions.nameOf(CODE_READ_SLOT)));
        List<String> moved = dsl.select(s.SOURCE_NAME).from(m)
            .join(s).on(s.SOURCE_NAME.eq(m.SOURCE_NAME))
            .leftJoin(r).on(r.SOURCE_NAME.eq(s.SOURCE_NAME))
            .leftJoin(v).on(slots)
            .where(m.GRAPH_NAME.eq(graph))
            .and(s.SOURCE_KIND.in("JAR", "DIRECTORY", "PLATFORM"))
            .and(r.SOURCE_NAME.isNull().or(r.SLOT_VERSION.isDistinctFrom(v.VERSION)))
            .fetch(s.SOURCE_NAME);
        if (moved.isEmpty()) {
            return;
        }
        var n = CODE_READ_SLOT_NAME;
        RuleText.fill(dsl, n, KEY, COLUMNS, "code", "slot-names",
            Collections.nCopies(moved.size(), "code_read_slot_name_rule"),
            moved.stream().map(source -> new Object[] {source}).toList());
        String[] sources = moved.toArray(String[]::new);
        RuleText.prune(dsl, n, KEY, no.sikt.graphitron.model.boot.SqliteStore.among(n.SOURCE_NAME, sources));
        RuleText.merge(dsl, n, KEY, KEY, COLUMNS);
        dsl.deleteFrom(r).where(no.sikt.graphitron.model.boot.SqliteStore.among(r.SOURCE_NAME, sources)).execute();
        dsl.insertInto(r, r.SOURCE_NAME, r.SLOT_VERSION)
            .select(select(s.SOURCE_NAME, v.VERSION).from(s)
                .leftJoin(v).on(slots)
                .where(no.sikt.graphitron.model.boot.SqliteStore.among(s.SOURCE_NAME, sources)))
            .execute();
    }
}

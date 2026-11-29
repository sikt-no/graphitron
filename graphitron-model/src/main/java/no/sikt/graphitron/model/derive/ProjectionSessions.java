package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TABLETYPE_SESSION;

/**
 * Writes {@code graphitron_tabletype_session}, the table-bound types whose projection reads the
 * executing connection's session, from the stage's one-step rule file
 * {@code graphitron_tabletype_session_rule}, which writes only the types the relation does not yet
 * hold, until a pass adds nothing.
 *
 * <p>The graph's rows are cleared first rather than marked and swept: the rule marks a type that calls
 * one the relation holds, so a mark an older reading left could hold itself up through a cycle of
 * calls.
 *
 * <p>A step of {@link OccurrenceBindings}, run once {@link OccurrenceConditions}, whose conditions and
 * fills seed it, and {@link OccurrenceProjections}, whose occurrences carry each type's inline calls,
 * have written and swept, so it reads this reading's rows alone; the readers it reads are the
 * occurrence-depths stage's.
 */
public final class ProjectionSessions {

    private ProjectionSessions() {}

    /** States the graph's table-bound types whose projection reads the session. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_TABLETYPE_SESSION;
        dsl.deleteFrom(t).where(t.GRAPH_NAME.eq(graph)).execute();
        int written;
        do {
            written = RuleText.write(dsl, t, List.of(), List.of(t.GRAPH_NAME, t.TYPE_NAME, t.TOUCHED_AT),
                "graphitron", "occurrence-bindings", "graphitron_tabletype_session_rule", graph, touchedAt);
        } while (written > 0);
    }
}

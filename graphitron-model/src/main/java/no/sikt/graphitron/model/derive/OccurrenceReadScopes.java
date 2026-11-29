package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_SCOPE;

/**
 * Writes {@code graphitron_occurrence_read_scope}, the scope of the tables each root read reads in a
 * graph with a tenant column, from the stage's rule file, marked and swept.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceTables} is swept, since the scope is
 * read off the table bindings this reading holds and no others.
 */
public final class OccurrenceReadScopes {

    private OccurrenceReadScopes() {}

    /** States each root read's scope, then sweeps the rows this reading did not mark. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var s = GRAPHITRON_OCCURRENCE_READ_SCOPE;
        RuleText.write(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE),
            List.of(s.GRAPH_NAME, s.COORDINATE, s.SCOPE, s.TOUCHED_AT),
            "graphitron", "occurrence-bindings", "graphitron_occurrence_read_scope_rule", graph, touchedAt);
        dsl.deleteFrom(s).where(s.GRAPH_NAME.eq(graph), s.TOUCHED_AT.ne(touchedAt)).execute();
    }
}

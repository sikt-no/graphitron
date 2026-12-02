package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_READ_SCOPE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_occurrence_read_scope}, the scope of the tables each root read reads in a
 * graph with a tenant column, from the stage's rule file, staged.
 *
 * <p>A step of {@link OccurrenceBindings}, after {@link OccurrenceTables} is staged, since the scope is
 * read off the table bindings this reading holds and no others.
 */
public final class OccurrenceReadScopes {

    private OccurrenceReadScopes() {}

    /** States each root read's scope, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph) {
        var s = GRAPHITRON_OCCURRENCE_READ_SCOPE;
        RuleText.stage(dsl, s, List.of(s.GRAPH_NAME, s.COORDINATE), List.of(s.GRAPH_NAME, s.COORDINATE, s.SCOPE),
            noCondition(), "graphitron", "occurrence-bindings", "graphitron_occurrence_read_scope_rule", graph);
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION_PART;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-routes} stage: the connection each producer of a database-per-tenant graph runs
 * on, into {@code graphitron_occurrence_connection}, the parts a routed key is made of, into
 * {@code graphitron_occurrence_connection_part}, and a defect for each root call it cannot say that for;
 * each from its rule file of the stage's folder, the connections written before the parts, which read
 * them. Its defect
 * rule also raises {@code GENERATED_SCALAR_UNDECODED}, reading the defects {@link OccurrenceTenants}
 * stored, so it stands aside where one of those already speaks.
 *
 * <p>Runs after {@link OccurrenceTenants}, off the tenant slots, the optional and list element
 * occurrences, the calls' fills, the producers' results and that stage's defects.
 */
public final class OccurrenceRoutes {

    private OccurrenceRoutes() {}

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-routes";

    /** States the graph's connections, their parts and their defects, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var p = GRAPHITRON_OCCURRENCE_CONNECTION_PART;
        var connectionKey = List.of(c.GRAPH_NAME, c.COORDINATE);
        var connectionColumns = List.of(c.GRAPH_NAME, c.COORDINATE, c.OUTCOME);
        var partKey = List.of(p.GRAPH_NAME, p.COORDINATE, p.PART);
        var partColumns = List.of(p.GRAPH_NAME, p.COORDINATE, p.PART, p.OUTCOME, p.WHEN_EMPTY);
        var partIdentity = List.of(p.GRAPH_NAME, p.COORDINATE, p.PART, p.OUTCOME);
        // The connections are written first, since the part rule reads their stored routed rows. A
        // connection whose outcome changed is deleted and inserted again, a part's foreign key holding
        // it to the outcome, its parts going by the cascade.
        RuleText.fill(dsl, c, connectionKey, connectionColumns,
            "graphitron", STAGE, "graphitron_occurrence_connection_rule", graph);
        RuleText.prune(dsl, c, connectionColumns, noCondition(), graph);
        RuleText.merge(dsl, c, connectionKey, connectionColumns, connectionColumns, graph);
        RuleText.fill(dsl, p, partKey, partColumns,
            "graphitron", STAGE, "graphitron_occurrence_connection_part_rule", graph);
        RuleText.prune(dsl, p, partIdentity, noCondition(), graph);
        RuleText.merge(dsl, p, partKey, partIdentity, partColumns, graph);
        EntryDefects.derive(dsl, graph, EntryDefects.ROUTES, EntryDefects.CHILD_SCOPES);
    }
}

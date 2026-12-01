package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONNECTION_PART;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;

/**
 * The {@code occurrence-routes} stage: the connection each producer of a database-per-tenant graph runs
 * on, into {@code graphitron_occurrence_connection}, the parts a routed key is made of, into
 * {@code graphitron_occurrence_connection_part}, and a defect for each root call it cannot say that for;
 * marked and swept, each from its rule file of the stage's folder. Its defect rule also raises
 * {@code GENERATED_SCALAR_UNDECODED}, reading the defects {@link OccurrenceTenants} stored, so it stands
 * aside where one of those already speaks.
 *
 * <p>Runs after {@link OccurrenceTenants}, off the tenant slots, the optional and list element
 * occurrences, the calls' fills, the producers' results and that stage's defects.
 */
public final class OccurrenceRoutes {

    private OccurrenceRoutes() {}

    private static final String ROUTED = "ROUTED";

    /** This stage, whose folder holds its rule files. */
    static final String STAGE = "occurrence-routes";

    /** States the graph's connections, their parts and their defects, and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var c = GRAPHITRON_OCCURRENCE_CONNECTION;
        var p = GRAPHITRON_OCCURRENCE_CONNECTION_PART;
        // A connection whose outcome changed keeps its key, and a part under the old outcome would hold
        // the update back; it is no longer true, so it goes.
        RuleText.sweep(dsl, p, noCondition(), field(name("r", c.OUTCOME.getName())).eq(ROUTED)
                .and(p.COORDINATE.eq(field(name("r", c.COORDINATE.getName()), String.class))),
            "graphitron", STAGE, "graphitron_occurrence_connection_rule", graph, touchedAt);
        RuleText.write(dsl, c, List.of(c.GRAPH_NAME, c.COORDINATE),
            List.of(c.GRAPH_NAME, c.COORDINATE, c.OUTCOME, c.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_connection_rule", graph, touchedAt);
        RuleText.write(dsl, p, List.of(p.GRAPH_NAME, p.COORDINATE, p.PART),
            List.of(p.GRAPH_NAME, p.COORDINATE, p.PART, p.OUTCOME, p.WHEN_EMPTY, p.TOUCHED_AT),
            "graphitron", STAGE, "graphitron_occurrence_connection_part_rule", graph, touchedAt);
        dsl.deleteFrom(p).where(p.GRAPH_NAME.eq(graph), p.TOUCHED_AT.ne(touchedAt)).execute();
        dsl.deleteFrom(c).where(c.GRAPH_NAME.eq(graph), c.TOUCHED_AT.ne(touchedAt)).execute();
        EntryDefects.derive(dsl, graph, touchedAt, EntryDefects.ROUTES);
    }
}

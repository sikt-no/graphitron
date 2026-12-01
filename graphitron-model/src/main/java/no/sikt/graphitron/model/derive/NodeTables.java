package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_NODE_TABLE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * Writes {@code graphitron_node_table}: each table nodes declare themselves over, how many do and
 * the one where one alone does, from the rule view beside it, marked and swept. Every rule asking
 * for the one node over a table reads it rather than counting the nodes again.
 *
 * <p>A step of the {@code nodes} stage, after {@link Nodes}, whose nodes it counts.
 */
public final class NodeTables {

    private NodeTables() {}

    /** States the nodes over every table at least one node of {@code graph} is bound to. */
    public static void write(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_NODE_TABLE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.NODE_COUNT,
                t.NODE_TYPE_NAME, t.TOUCHED_AT),
            "graphitron", "nodes", "graphitron_node_table_rule", graph, touchedAt);
    }

    /** Deletes the tables this reading did not mark. */
    public static void sweep(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_NODE_TABLE;
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

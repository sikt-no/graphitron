package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_PARAMETER_TABLE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * Writes {@code graphitron_call_parameter_table}: which catalog tables, or their records, each parameter
 * of a method the graph's code references name can be handed, from the rule view beside it, marked and swept.
 *
 * <p>Runs once the code references have resolved, and before the stages choosing a call's candidates
 * and classifying its parameters, which read it.
 */
public final class CallParameterTables {

    private CallParameterTables() {}

    /** States the graph's call parameter fits, and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_CALL_PARAMETER_TABLE;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME, t.DESCRIPTOR, t.POSITION,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.FIT),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME, t.DESCRIPTOR, t.POSITION,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.FIT, t.DELIVERY, t.TOUCHED_AT),
            "graphitron", "call-parameter-tables", "graphitron_call_parameter_table_rule", graph, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

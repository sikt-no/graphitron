package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_CALL_PARAMETER_TABLE;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_call_parameter_table}: which catalog tables, or their records, each parameter
 * of a method the graph's code references name can be handed, staged from the rule beside it.
 *
 * <p>Runs once the code references have resolved, and before the stages choosing a call's candidates
 * and classifying its parameters, which read it.
 */
public final class CallParameterTables {

    private CallParameterTables() {}

    /** States the graph's call parameter fits, and prunes what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_CALL_PARAMETER_TABLE;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME, t.DESCRIPTOR,
                t.POSITION, t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.FIT),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.CLASS_NAME, t.METHOD_NAME, t.DESCRIPTOR, t.POSITION,
                t.TABLE_SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.FIT, t.DELIVERY),
            noCondition(), "graphitron", "call-parameter-tables", "graphitron_call_parameter_table_rule", graph);
    }
}

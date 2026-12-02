package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_ROUTINE_RESULT;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of {@code graphitron_routine_result}: for each field whose path ends on
 * a {@code @routine}, the function whose result the rows of the type it returns are, staged from its
 * rule beside it.
 *
 * <p>Reads each field's target and what its path's elements name, so it runs after both and before
 * the readers that ask where a type's rows are read: the result rule, the source tables and the
 * column claims.
 */
public final class RoutineResults {

    private RoutineResults() {}

    /** Stages the graph's routine results. */
    public static void derive(DSLContext dsl, String graphName) {
        var t = GRAPHITRON_ROUTINE_RESULT;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.TYPE_NAME, t.FIELD_NAME, t.TARGET_TYPE_NAME, t.TABLE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.TABLE_NAME),
            noCondition(), "graphitron", "routine-results", "graphitron_routine_result_rule", graphName);
    }
}

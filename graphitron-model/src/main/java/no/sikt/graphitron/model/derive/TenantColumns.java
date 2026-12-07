package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_FAN_OUT_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_tenant_column}: the catalog tables of the graph on which the configured
 * tenant column pattern names one column, from the rule beside it, staged; and {@code graphitron_tenant_fan_out_key}, the
 * foreign keys joining a table no tenant column scopes to a scoped table's tenant column, whose
 * parent row names the tenant.
 *
 * <p>Reads only the configuration and the catalog, both upstream of the graphitron gatherer, so it
 * runs first among the stages that resolve the graph against them.
 */
public final class TenantColumns {

    private TenantColumns() {}

    /** Stages the graph's tenant-scoped tables and the keys fanning out by tenant. */
    public static void derive(DSLContext dsl, String graph) {
        var t = GRAPHITRON_TENANT_COLUMN;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME),
            noCondition(), "graphitron", "tenant-columns", "graphitron_tenant_column_rule", graph);
        var k = GRAPHITRON_TENANT_FAN_OUT_KEY;
        RuleText.stage(dsl, k, List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME),
            List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME, k.PARENT_ON_KEY_TABLE, k.PARENT_COLUMN),
            noCondition(), "graphitron", "tenant-columns", "graphitron_tenant_fan_out_key_rule", graph);
    }
}

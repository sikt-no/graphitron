package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN_MATCH;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_FAN_OUT_KEY;
import static org.jooq.impl.DSL.noCondition;

/**
 * Writes {@code graphitron_tenant_column_match}, each catalog column of the graph the configured
 * tenant column pattern matches; {@code graphitron_tenant_column}, the tables on which it matched one
 * column; {@code graphitron_tenant_fan_out_key}, the foreign keys joining a table no tenant column
 * scopes to a scoped table's tenant column, whose parent row names the tenant; each from the rule
 * beside it, staged. Then, as its last statement, the pattern's defects at the configuration: a
 * pattern matching nothing, a table on which it matches two columns, and scoped tables whose tenant
 * columns disagree on type.
 *
 * <p>Reads only the configuration and the catalog, both upstream of the graphitron gatherer, so it
 * runs first among the stages that resolve the graph against them.
 */
public final class TenantColumns {

    private TenantColumns() {}

    /** The stage's {@code meta_stage} name, which its defects carry. */
    public static final String STAGE = "tenant-columns";

    /** Stages the graph's matched columns, its tenant-scoped tables and the keys fanning out by tenant, then the pattern's defects. */
    public static void derive(DSLContext dsl, String graph) {
        var m = GRAPHITRON_TENANT_COLUMN_MATCH;
        var matched = List.<org.jooq.Field<?>>of(m.GRAPH_NAME, m.SOURCE_NAME, m.TABLE_SCHEMA, m.TABLE_NAME, m.COLUMN_NAME);
        RuleText.stage(dsl, m, matched, matched, noCondition(), "graphitron", STAGE,
            "graphitron_tenant_column_match_rule", graph);
        var t = GRAPHITRON_TENANT_COLUMN;
        RuleText.stage(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME),
            noCondition(), "graphitron", STAGE, "graphitron_tenant_column_rule", graph);
        var k = GRAPHITRON_TENANT_FAN_OUT_KEY;
        RuleText.stage(dsl, k, List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME),
            List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME, k.PARENT_ON_KEY_TABLE, k.PARENT_COLUMN),
            noCondition(), "graphitron", STAGE, "graphitron_tenant_fan_out_key_rule", graph);
        ConfigurationDefects.write(dsl, graph, STAGE, "graphitron_tenant_column_configuration_defect_rule");
    }
}

package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_COLUMN;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TENANT_FAN_OUT_KEY;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * Writes {@code graphitron_tenant_column}: the catalog tables of the graph that carry the configured
 * tenant column, from the rule view beside it, marked and swept; and {@code graphitron_tenant_fan_out_key},
 * the foreign keys joining a table no tenant column scopes to a scoped table's tenant column, whose
 * parent row names the tenant.
 *
 * <p>Reads only the configuration and the catalog, both upstream of the graphitron gatherer, so it
 * runs first among the stages that resolve the graph against them.
 */
public final class TenantColumns {

    private TenantColumns() {}

    /** States the graph's tenant-scoped tables, and sweeps what the reading no longer finds. */
    public static void derive(DSLContext dsl, String graph, LocalDateTime touchedAt) {
        var t = GRAPHITRON_TENANT_COLUMN;
        RuleText.write(dsl, t, List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.TABLE_SCHEMA, t.TABLE_NAME, t.COLUMN_NAME,
                t.TOUCHED_AT),
            "graphitron", "tenant-columns", "graphitron_tenant_column_rule", graph, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graph))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
        var k = GRAPHITRON_TENANT_FAN_OUT_KEY;
        RuleText.write(dsl, k, List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME),
            List.of(k.GRAPH_NAME, k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE,
                k.CONSTRAINT_NAME, k.PARENT_ON_KEY_TABLE, k.PARENT_COLUMN, k.TOUCHED_AT),
            "graphitron", "tenant-columns", "graphitron_tenant_fan_out_key_rule", graph, touchedAt);
        dsl.deleteFrom(k)
            .where(k.GRAPH_NAME.eq(graph))
            .and(k.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

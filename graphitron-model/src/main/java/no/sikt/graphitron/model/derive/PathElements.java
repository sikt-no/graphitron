package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_TABLE;
import static org.jooq.impl.DSL.noCondition;

/**
 * The capture-cadence writer of what each path element names: {@code graphitron_path_element_key},
 * {@code _primary_key}, {@code _table}, {@code _method} and {@code _routine}, one row per element
 * and candidate, each staged from its rule beside it.
 *
 * <p>Reads only the element entries, written before the first stage, and the catalog and classpath
 * families, written before this gatherer starts, so it runs at the base of the stages resolving written references.
 * A candidate the reading names again is left as it is, so a relation keyed into these cascades only
 * what is really gone.
 */
public final class PathElements {

    private PathElements() {}

    /** Stages the graph's five resolutions. */
    public static void derive(DSLContext dsl, String graphName) {
        var k = GRAPHITRON_PATH_ELEMENT_KEY;
        RuleText.stage(dsl, k, k.getPrimaryKey().getFields(),
            List.of(k.GRAPH_NAME, k.SOURCE_NAME, k.SOURCE_LINE, k.SOURCE_COLUMN,
                k.CONSTRAINT_SOURCE_NAME, k.CONSTRAINT_SCHEMA, k.CONSTRAINT_TABLE, k.CONSTRAINT_NAME,
                k.MATCHED_BY),
            noCondition(), "graphitron", "path-elements", "graphitron_path_element_key_rule", graphName);
        var p = GRAPHITRON_PATH_ELEMENT_PRIMARY_KEY;
        RuleText.stage(dsl, p, p.getPrimaryKey().getFields(),
            List.of(p.GRAPH_NAME, p.SOURCE_NAME, p.SOURCE_LINE, p.SOURCE_COLUMN, p.TABLE_SOURCE_NAME,
                p.TABLE_SCHEMA, p.TABLE_NAME, p.MATCHED_BY),
            noCondition(), "graphitron", "path-elements", "graphitron_path_element_primary_key_rule", graphName);
        var t = GRAPHITRON_PATH_ELEMENT_TABLE;
        RuleText.stage(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.TABLE_NAME),
            noCondition(), "graphitron", "path-elements", "graphitron_path_element_table_rule", graphName);
        var m = GRAPHITRON_PATH_ELEMENT_METHOD;
        RuleText.stage(dsl, m, m.getPrimaryKey().getFields(),
            List.of(m.GRAPH_NAME, m.SOURCE_NAME, m.SOURCE_LINE, m.SOURCE_COLUMN, m.METHOD_SOURCE_NAME,
                m.METHOD_CLASS_NAME, m.METHOD_NAME, m.METHOD_DESCRIPTOR),
            noCondition(), "graphitron", "path-elements", "graphitron_path_element_method_rule", graphName);
        var r = GRAPHITRON_PATH_ELEMENT_ROUTINE;
        RuleText.stage(dsl, r, r.getPrimaryKey().getFields(),
            List.of(r.GRAPH_NAME, r.SOURCE_NAME, r.SOURCE_LINE, r.SOURCE_COLUMN, r.ROUTINE_SOURCE_NAME,
                r.TABLE_SCHEMA, r.ROUTINE_NAME),
            noCondition(), "graphitron", "path-elements", "graphitron_path_element_routine_rule", graphName);
    }
}

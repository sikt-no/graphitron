package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.rules.RuleText;
import org.jooq.DSLContext;

import java.time.LocalDateTime;
import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_METHOD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_PRIMARY_KEY;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_ROUTINE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_PATH_ELEMENT_TABLE;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.val;

/**
 * The capture-cadence writer of what each path element names: {@code graphitron_path_element_key},
 * {@code _primary_key}, {@code _table}, {@code _method} and {@code _routine}, one row per element
 * and candidate, each filled from its rule view beside it.
 *
 * <p>Reads only the element entries, written before the first stage, and the catalog and classpath
 * families, written before this gatherer starts, so it runs at the base of the stages resolving written references.
 * Marked and swept: upserted on the reading's instant, then the rows this reading did not name are
 * deleted, so a relation keyed into these cascades only what is really gone.
 */
public final class PathElements {

    private PathElements() {}

    /** Re-derives the graph's five resolutions and sweeps what each no longer names. */
    public static void derive(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        keys(dsl, graphName, touchedAt);
        primaryKeys(dsl, graphName, touchedAt);
        tables(dsl, graphName, touchedAt);
        methods(dsl, graphName, touchedAt);
        routines(dsl, graphName, touchedAt);
    }

    private static void keys(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_PATH_ELEMENT_KEY;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN,
                t.CONSTRAINT_SOURCE_NAME, t.CONSTRAINT_SCHEMA, t.CONSTRAINT_TABLE, t.CONSTRAINT_NAME,
                t.MATCHED_BY, t.TOUCHED_AT),
            "graphitron", "path-elements", "graphitron_path_element_key_rule", graphName, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    private static void primaryKeys(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_PATH_ELEMENT_PRIMARY_KEY;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.TABLE_NAME, t.MATCHED_BY, t.TOUCHED_AT),
            "graphitron", "path-elements", "graphitron_path_element_primary_key_rule", graphName, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    private static void tables(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_PATH_ELEMENT_TABLE;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.TABLE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.TABLE_NAME, t.TOUCHED_AT),
            "graphitron", "path-elements", "graphitron_path_element_table_rule", graphName, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    private static void methods(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_PATH_ELEMENT_METHOD;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.METHOD_SOURCE_NAME,
                t.METHOD_CLASS_NAME, t.METHOD_NAME, t.METHOD_DESCRIPTOR, t.TOUCHED_AT),
            "graphitron", "path-elements", "graphitron_path_element_method_rule", graphName, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }

    private static void routines(DSLContext dsl, String graphName, LocalDateTime touchedAt) {
        var t = GRAPHITRON_PATH_ELEMENT_ROUTINE;
        RuleText.write(dsl, t, t.getPrimaryKey().getFields(),
            List.of(t.GRAPH_NAME, t.SOURCE_NAME, t.SOURCE_LINE, t.SOURCE_COLUMN, t.ROUTINE_SOURCE_NAME,
                t.TABLE_SCHEMA, t.ROUTINE_NAME, t.TOUCHED_AT),
            "graphitron", "path-elements", "graphitron_path_element_routine_rule", graphName, touchedAt);
        dsl.deleteFrom(t)
            .where(t.GRAPH_NAME.eq(graphName))
            .and(t.TOUCHED_AT.ne(touchedAt))
            .execute();
    }
}

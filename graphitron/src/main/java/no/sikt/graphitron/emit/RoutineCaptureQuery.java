package no.sikt.graphitron.emit;

import no.sikt.graphitron.emit.RoutineWriteQuery.Column;
import no.sikt.graphitron.emit.RoutineWriteQuery.Pair;
import no.sikt.graphitron.model.read.StoreHandle;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
import static no.sikt.graphitron.model.Tables.SQL_COLUMN;
import static no.sikt.graphitron.model.Tables.SQL_NAME_MATCHED_KEY_COLUMN;

/**
 * The keys a root's {@code @routine} call captures for the field under it that re-reads them: a
 * routine write on the mutation root whose result is an object ({@link RoutineWriteQuery}), and a
 * routine read on the query root returning a payload ({@link RoutinePayloadQuery}), alike. Keyed on
 * the re-reading occurrence, whose parent's producer calls the routine, so which root the call is
 * made from is its caller's to know and nothing this query reads.
 *
 * <p>One statement, at the grain of one key column of one re-reading occurrence: the routine
 * result's column of each name beside the primary-key column of that name on the table the
 * occurrence's fill names ({@code graphitron_occurrence_producer_lift}, read {@code COLUMNS}), in key
 * order. {@code sql_name_matched_key_column} holds only total pairings, since a capture missing one
 * key column would filter on a partial key and re-read a row the routine did not return.
 */
public final class RoutineCaptureQuery {

    private RoutineCaptureQuery() {}

    /**
     * Each re-reading occurrence's captured key pairing, keyed by the occurrence's coordinate, for the
     * occurrences {@code reReading} names; one the store states no total pairing for has no entry.
     */
    public static Map<String, List<Pair>> pairs(StoreHandle store, Collection<String> reReading) {
        var co = GRAPHITRON_OCCURRENCE.as("re_reading");
        var kr = GRAPHITRON_OCCURRENCE_PRODUCER_LIFT;
        var pr = GRAPHITRON_OCCURRENCE_PRODUCER_ROUTINE;
        var nm = SQL_NAME_MATCHED_KEY_COLUMN;
        var src = SQL_COLUMN.as("source_column");
        var tgt = SQL_COLUMN.as("target_column");
        var byKey = new LinkedHashMap<String, List<Pair>>();
        store.dsl()
            .select(kr.COORDINATE,
                src.COLUMN_NAME, src.JOOQ_NAME, src.BINDING_TYPE,
                tgt.COLUMN_NAME, tgt.JOOQ_NAME, tgt.BINDING_TYPE)
            .from(kr)
            .join(co).on(co.GRAPH_NAME.eq(kr.GRAPH_NAME), co.COORDINATE.eq(kr.COORDINATE))
            .join(pr).on(pr.GRAPH_NAME.eq(co.GRAPH_NAME), pr.COORDINATE.eq(co.PARENT_COORDINATE))
            .join(nm).on(nm.SOURCE_NAME.eq(pr.ROUTINE_SOURCE_NAME),
                nm.TABLE_SCHEMA.eq(pr.TABLE_SCHEMA), nm.TABLE_NAME.eq(pr.ROUTINE_NAME),
                nm.TO_SOURCE_NAME.eq(kr.KEY_SOURCE_NAME), nm.TO_SCHEMA.eq(kr.KEY_SCHEMA),
                nm.TO_TABLE.eq(kr.KEY_TABLE))
            .join(src).on(src.SOURCE_NAME.eq(pr.ROUTINE_SOURCE_NAME),
                src.TABLE_SCHEMA.eq(pr.TABLE_SCHEMA), src.TABLE_NAME.eq(pr.ROUTINE_NAME),
                src.COLUMN_NAME.eq(nm.COLUMN_NAME))
            .join(tgt).on(tgt.SOURCE_NAME.eq(kr.KEY_SOURCE_NAME),
                tgt.TABLE_SCHEMA.eq(kr.KEY_SCHEMA), tgt.TABLE_NAME.eq(kr.KEY_TABLE),
                tgt.COLUMN_NAME.eq(nm.TO_COLUMN))
            .where(kr.GRAPH_NAME.eq(store.graphName()), kr.READ.eq("COLUMNS"),
                kr.COORDINATE.in(reReading))
            .orderBy(kr.COORDINATE, nm.POSITION)
            .forEach(r -> byKey
                .computeIfAbsent(r.value1(), key -> new ArrayList<>())
                .add(new Pair(new Column(r.value2(), r.value3(), r.value4()),
                    new Column(r.value5(), r.value6(), r.value7()))));
        return byKey;
    }
}

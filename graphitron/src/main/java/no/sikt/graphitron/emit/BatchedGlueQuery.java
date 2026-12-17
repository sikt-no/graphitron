package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.LinkedHashMap;
import java.util.Map;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_OCCURRENCE_PRODUCER;

/**
 * What a batched child's condition method takes beside the table and the arguments, as its batched
 * rows method calls it: the request context, the statement's connection, and the batch's keys, read
 * off {@code graphitron_occurrence_condition_signature}, the relation the method itself is rendered
 * from ({@link ConditionQuery}), so the method and its batched callers read one stored signature. It
 * is stated as a {@link RootQuery.Signature}, the record a root's page and a loaded child's page
 * carry the same method's flags in.
 *
 * <p>One row per field a child producer's occurrences are of, keyed {@code Type.field}: the method is
 * one per field, and every occurrence of a field renders it alike, which the conditions class's
 * renderer holds.
 */
public final class BatchedGlueQuery {

    private BatchedGlueQuery() {}

    /**
     * The flags of two occurrences' rows of one field's condition method, merged: the method takes
     * what either takes.
     */
    static RootQuery.Signature or(RootQuery.Signature a, RootQuery.Signature b) {
        return new RootQuery.Signature(a.takesContext() || b.takesContext(), a.takesSession() || b.takesSession(),
            a.takesKeys() || b.takesKeys());
    }

    /** The graph's batched children with a condition method, by {@code Type.field}. */
    public static Map<String, RootQuery.Signature> read(StoreHandle store) {
        var s = GRAPHITRON_OCCURRENCE_CONDITION_SIGNATURE;
        var o = GRAPHITRON_OCCURRENCE;
        var f = GRAPHITRON_FIELD;
        var p = GRAPHITRON_OCCURRENCE_PRODUCER;
        var out = new LinkedHashMap<String, RootQuery.Signature>();
        store.dsl()
            .select(f.TYPE_NAME, f.FIELD_NAME, s.TAKES_CONTEXT, s.TAKES_SESSION, s.TAKES_PARENT_KEYS)
            .from(s)
            .join(o).on(o.GRAPH_NAME.eq(s.GRAPH_NAME), o.COORDINATE.eq(s.COORDINATE), o.KIND.eq("FIELD"))
            .join(f).on(f.GRAPH_NAME.eq(o.GRAPH_NAME), f.COORDINATE.eq(o.ELEMENT_COORDINATE))
            .join(p).on(p.GRAPH_NAME.eq(o.GRAPH_NAME), p.COORDINATE.eq(o.COORDINATE), p.START.eq("CHILD"))
            .where(s.GRAPH_NAME.eq(store.graphName()))
            .forEach(r -> out.merge(r.value1() + "." + r.value2(),
                new RootQuery.Signature(r.value3(), r.value4(), r.value5()), BatchedGlueQuery::or));
        return out;
    }
}

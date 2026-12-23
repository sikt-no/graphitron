package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE_PUBLISHED;

/**
 * The types the run writes a schema class for: every type the emitted schema publishes but the
 * scalars, whether or not anything in the schema leads to it. The served schema is assembled from
 * those classes, so it holds the types the printed one does.
 */
public final class PublishedTypeQuery {

    private PublishedTypeQuery() {}

    /** The kinds a schema class renders; a scalar registers through its constant and has none. */
    public enum Kind { OBJECT, INTERFACE, UNION, INPUT_OBJECT, ENUM }

    /** One published type and what it is. */
    public record PublishedType(String name, Kind kind) {}

    /** The published types a schema class is written for, by name. */
    public static List<PublishedType> read(StoreHandle store) {
        var p = GRAPHITRON_TYPE_PUBLISHED;
        var t = GRAPHITRON_TYPE;
        return store.dsl().select(t.TYPE_NAME, t.KIND)
            .from(p)
            .join(t).on(t.GRAPH_NAME.eq(p.GRAPH_NAME)).and(t.TYPE_NAME.eq(p.TYPE_NAME))
            .where(p.GRAPH_NAME.eq(store.graphName())).and(t.KIND.ne("SCALAR"))
            .orderBy(t.TYPE_NAME)
            .fetch(r -> new PublishedType(r.value1(), Kind.valueOf(r.value2())));
    }
}

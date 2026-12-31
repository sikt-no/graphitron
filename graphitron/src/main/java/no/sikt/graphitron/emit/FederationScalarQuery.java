package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.Set;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;

/**
 * The federation specification's scalars in the graph, by the names its {@code @link} gives them, as
 * {@code graphitron_type.origin} tells them from an author's: {@code federation__FieldSet} where the
 * specification is linked and the scalar not imported, {@code FieldSet} where it is, or its alias. The
 * walk registers each, there being no {@code @scalarType} to resolve one by.
 */
public final class FederationScalarQuery {

    private FederationScalarQuery() {}

    /** The names of the graph's federation scalars. */
    public static Set<String> read(StoreHandle store) {
        var t = GRAPHITRON_TYPE;
        return Set.copyOf(store.dsl().select(t.TYPE_NAME)
            .from(t)
            .where(t.GRAPH_NAME.eq(store.graphName()))
            .and(t.ORIGIN.eq("FEDERATION"))
            .and(t.KIND.eq("SCALAR"))
            .fetch(t.TYPE_NAME));
    }
}

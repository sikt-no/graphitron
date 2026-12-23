package no.sikt.graphitron.emit;

import no.sikt.graphitron.model.read.StoreHandle;

import java.util.List;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_MINTED_CANDIDATE;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_FIELD_POSITION;
import static no.sikt.graphitron.model.Tables.GRAPHITRON_TYPE;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

/**
 * The generated {@code Facets} class's query: one row per facets type of the graph, the type a
 * connection's {@code FACETS} position names, with the type's own facet fields in declaration order,
 * each naming the facet value type its buckets are. A facet field is one the facets shape states
 * ({@code graphitron_field_minted_candidate}'s {@code FACET} position), whether graphitron minted the
 * type or the author declared it; a further field an author wrote on a declared one is no facet, and
 * nothing fills it.
 *
 * <p>What a facets type holds is a fact of the type, so it is read off the type's fields and never
 * off what a producer surfaces: a connection type nothing reaches has a facets type and no producer.
 * {@link ConnectionsQuery#byField} is what each producer fills one with, facet by facet in the order
 * of these same fields.
 */
public final class FacetTypesQuery {

    /** A facets type: its name and its facets in field order. */
    public record FacetsType(String typeName, List<Facet> facets) {
        public FacetsType {
            facets = List.copyOf(facets);
        }
    }

    /** One facet of a facets type: the field's name and the facet value type its buckets are. */
    public record Facet(String fieldName, String valueTypeName) {}

    private FacetTypesQuery() {}

    /** Every facets type of the graph, in type name order; none for a graph with no faceted connection. */
    public static List<FacetsType> read(StoreHandle store) {
        var t = GRAPHITRON_TYPE;
        var f = GRAPHITRON_FIELD;
        var p = GRAPHITRON_FIELD_POSITION;
        var named = GRAPHITRON_FIELD.as("named");
        var m = GRAPHITRON_FIELD_MINTED_CANDIDATE;
        return store.dsl()
            .select(t.TYPE_NAME,
                multiset(select(f.FIELD_NAME, f.NAMED_TYPE).from(f)
                    .where(f.GRAPH_NAME.eq(t.GRAPH_NAME), f.TYPE_NAME.eq(t.TYPE_NAME),
                        exists(selectOne().from(m)
                            .where(m.GRAPH_NAME.eq(f.GRAPH_NAME), m.TYPE_NAME.eq(f.TYPE_NAME),
                                m.FIELD_NAME.eq(f.FIELD_NAME), m.POSITION.eq("FACET"))))
                    .orderBy(f.ORDINAL))
                    .convertFrom(r -> r.map(x -> new Facet(x.value1(), x.value2()))))
            .from(t)
            .where(t.GRAPH_NAME.eq(store.graphName()),
                exists(selectOne().from(p)
                    .join(named).on(named.GRAPH_NAME.eq(p.GRAPH_NAME), named.TYPE_NAME.eq(p.TYPE_NAME),
                        named.FIELD_NAME.eq(p.FIELD_NAME))
                    .where(p.GRAPH_NAME.eq(t.GRAPH_NAME), p.POSITION.eq("FACETS"),
                        named.NAMED_TYPE.eq(t.TYPE_NAME))))
            .orderBy(t.TYPE_NAME)
            .fetch(r -> new FacetsType(r.value1(), r.value2()));
    }
}

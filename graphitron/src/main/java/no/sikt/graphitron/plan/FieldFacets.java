package no.sikt.graphitron.plan;

import no.sikt.graphitron.emit.FacetsQuery;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The store's faceted connections collapsed by {@code Type.field}, the grain a launcher is minted at:
 * every occurrence of one field states the same facets, since they are the field's own filter
 * arguments', so the first occurrence read stands for the field. A field one of whose occurrences the
 * store states no column or bucket type for is faceted with no facets, which {@link #of} answers
 * {@code null}.
 */
public record FieldFacets(Map<String, List<FacetsQuery.Facet>> byField, Set<String> faceted) {

    public static final FieldFacets EMPTY = new FieldFacets(Map.of(), Set.of());

    public FieldFacets {
        byField = Map.copyOf(byField);
        faceted = Set.copyOf(faceted);
    }

    /** The collapse of {@code read}, the store's faceted connections by occurrence. */
    static FieldFacets of(FacetsQuery.Result read) {
        var byField = new HashMap<String, List<FacetsQuery.Facet>>();
        var faceted = new HashSet<String>();
        var held = new HashSet<String>();
        read.byOccurrence().values().forEach(occurrence -> {
            faceted.add(occurrence.fieldCoordinate());
            if (occurrence.facets() == null) {
                held.add(occurrence.fieldCoordinate());
            } else {
                byField.putIfAbsent(occurrence.fieldCoordinate(), occurrence.facets());
            }
        });
        held.forEach(byField::remove);
        return new FieldFacets(byField, faceted);
    }

    /** Whether the store states the field {@code parentType.fieldName} a faceted connection. */
    boolean faceted(String parentType, String fieldName) {
        return faceted.contains(parentType + "." + fieldName);
    }

    /**
     * The facets of the field {@code parentType.fieldName}, {@code null} where it surfaces none or the
     * store states one of them no column or bucket type.
     */
    List<FacetsQuery.Facet> of(String parentType, String fieldName) {
        return byField.get(parentType + "." + fieldName);
    }
}

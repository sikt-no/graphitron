-- Facet filter rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_producer_facet_filter. Every @asFacet field a faceted connection-producing
-- occurrence's own arguments take: one hop, the facet field declared on the type an argument names,
-- as the expansion reaches it, with the places that order the facets.
SELECT pc.graph_name,
       pc.coordinate,
       io.coordinate AS filter_coordinate,
       ao.name AS filter_argument_name,
       a.ordinal AS argument_ordinal,
       fb.type_name AS facet_type_name,
       fb.field_name AS facet_name,
       fb.ordinal AS facet_ordinal
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence ao
    ON ao.graph_name = pc.graph_name AND ao.parent_coordinate = pc.coordinate
   AND ao.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_argument a ON a.graph_name = ao.graph_name AND a.coordinate = ao.element_coordinate
  JOIN graphitron_occurrence io
    ON io.graph_name = ao.graph_name AND io.parent_coordinate = ao.coordinate
   AND io.kind = 'INPUT_FIELD'
  JOIN graphitron_field inf ON inf.graph_name = io.graph_name AND inf.coordinate = io.element_coordinate
  JOIN graphitron_facet_binding fb
    ON fb.graph_name = inf.graph_name AND fb.type_name = inf.type_name AND fb.field_name = inf.field_name
 WHERE pc.graph_name = ?1 AND pc.faceted

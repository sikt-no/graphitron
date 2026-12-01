-- Producer facet rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_facet.
-- The facets a faceted connection-producing occurrence surfaces, each from an @asFacet field of an
-- input its own arguments take: one hop, the facet field declared on the type an argument names,
-- as the expansion reaches it. A name reached through two of them is kept at the first, argument
-- order then field order, a backstop the walk's duplicate refusal stands in front of.
WITH reached (graph_name, coordinate, facet_name, argument_ordinal, facet_ordinal,
              filter_argument_name, filter_coordinate, facet_type_name) AS (
  SELECT pc.graph_name, pc.coordinate, fb.field_name, a.ordinal, fb.ordinal, ao.name,
         io.coordinate, fb.type_name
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
),
kept AS (
  SELECT r.* FROM reached r
   WHERE NOT EXISTS (SELECT 1 FROM reached e
                      WHERE e.graph_name = r.graph_name AND e.coordinate = r.coordinate
                        AND e.facet_name = r.facet_name
                        AND (e.argument_ordinal, e.facet_ordinal) < (r.argument_ordinal, r.facet_ordinal))
)
-- Placed by how many of the occurrence's kept facets come before it, argument first: dense from one.
SELECT k.graph_name,
       k.coordinate,
       k.facet_name,
       CAST(1 + (SELECT COUNT(*) FROM kept b
                  WHERE b.graph_name = k.graph_name AND b.coordinate = k.coordinate
                    AND (b.argument_ordinal, b.facet_ordinal) < (k.argument_ordinal, k.facet_ordinal)) AS INT) AS position,
       k.filter_argument_name,
       k.filter_coordinate,
       k.facet_type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM kept k
 WHERE k.graph_name = ?1

-- Producer facet rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_facet.
-- The facets a faceted connection-producing occurrence surfaces, each from an @asFacet field of an
-- input its own arguments take, as graphitron_occurrence_producer_facet_filter states them. A name
-- reached through two of them is kept at the first, argument order then field order, a backstop the
-- walk's duplicate refusal stands in front of.
-- Placed by how many names the occurrence reaches before it, argument first: dense from one, since a
-- name reached earlier is kept at its first place, which comes earlier too.
SELECT k.graph_name,
       k.coordinate,
       k.facet_name,
       CAST(1 + (SELECT COUNT(DISTINCT b.facet_name) FROM graphitron_occurrence_producer_facet_filter b
                  WHERE b.graph_name = k.graph_name AND b.coordinate = k.coordinate
                    AND (b.argument_ordinal, b.facet_ordinal) < (k.argument_ordinal, k.facet_ordinal)) AS INT) AS position,
       k.filter_argument_name,
       k.filter_coordinate,
       k.facet_type_name
  FROM graphitron_occurrence_producer_facet_filter k
 WHERE k.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet_filter e
                    WHERE e.graph_name = k.graph_name AND e.coordinate = k.coordinate
                      AND e.facet_name = k.facet_name
                      AND (e.argument_ordinal, e.facet_ordinal) < (k.argument_ordinal, k.facet_ordinal))

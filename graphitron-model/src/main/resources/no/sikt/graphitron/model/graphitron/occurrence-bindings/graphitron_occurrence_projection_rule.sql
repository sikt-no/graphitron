-- The field occurrences read in a table-bound type's projection, one depth at a time: a top-level
-- field of a table-bound type at depth 0, and below it a field under a nesting field the depth above
-- placed in a projection, read off the same row. The occurrence-bindings stage writes it a depth at a
-- time, the depth ?3, so the second arm reads only what the depth above stated.
SELECT o.graph_name,
       o.coordinate,
       f.type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_tabletype tt ON tt.graph_name = f.graph_name AND tt.type_name = f.type_name
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND (o.kind = 'FIELD' AND o.parent_coordinate IS NULL)
UNION
SELECT o.graph_name,
       o.coordinate,
       p.type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_nesting ns ON ns.graph_name = o.graph_name AND ns.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence_projection p ON p.graph_name = ns.graph_name AND p.coordinate = ns.coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND (o.kind = 'FIELD')

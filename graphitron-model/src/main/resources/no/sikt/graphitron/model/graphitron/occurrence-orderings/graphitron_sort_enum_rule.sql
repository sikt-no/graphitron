-- Sort enum rule: the rows the occurrence-orderings stage writes into graphitron_sort_enum.
-- An enum a client picks an order by: one with a value carrying @order or @index, whichever input
-- type takes it. Stated at the type's grain so every rule asking it reads one row.
SELECT DISTINCT v.graph_name, v.type_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_enum_value v
  JOIN graphql_directive_application w
    ON w.graph_name = v.graph_name AND w.coordinate = v.coordinate AND w.directive_name IN ('order', 'index')
 WHERE v.graph_name = ?1

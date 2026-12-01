-- Node fetcher rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_node.
-- The argument a node fetcher decodes, by name as the Relay contract has it (Alf, 2026-11-19): a
-- query-root field returning the Node interface, which looks up the ids it is handed (a LOOKUP
-- producer by its signature), decodes its argument named id where it returns one node and ids where
-- it returns a list. A node fetcher with no such argument has no row, and is refused.
SELECT p.graph_name,
       p.coordinate,
       p.kind,
       a.coordinate AS argument_coordinate,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence fo ON fo.graph_name = p.graph_name AND fo.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = fo.graph_name AND f.coordinate = fo.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INTERFACE'
  JOIN graphitron_occurrence a
    ON a.graph_name = p.graph_name AND a.parent_coordinate = p.coordinate AND a.kind = 'FIELD_ARGUMENT'
   AND a.name = CASE WHEN f.is_list THEN 'ids' ELSE 'id' END
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT' AND f.named_type = 'Node'

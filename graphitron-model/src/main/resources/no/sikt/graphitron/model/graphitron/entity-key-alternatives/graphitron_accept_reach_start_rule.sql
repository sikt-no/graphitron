-- Reach start rule: the seeds of graphitron_accept_reach at depth 0, each type carrying @accept,
-- reaching itself. DISTINCT, a type carrying it more than once.
SELECT DISTINCT d.graph_name, i.type_name AS accept_type, i.type_name AS type_name, CAST(0 AS INT) AS depth
  FROM graphql_directive_application d
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND d.directive_name = 'accept'

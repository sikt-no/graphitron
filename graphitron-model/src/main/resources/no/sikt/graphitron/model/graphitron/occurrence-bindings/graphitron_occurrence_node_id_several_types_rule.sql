-- Several-types node id rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_node_id_several_types once the key columns are staged. For example
-- Query.filmMarkedBesideThing(thing:), a union of Film and FilmActor, each member decoding the id
-- with its own key.
-- A node id occurrence whose key columns name two node types or more: an interface's or a union's
-- id, each member a node.
SELECT n.graph_name, n.coordinate
  FROM graphitron_occurrence_node_id n
 WHERE n.graph_name = ?1
 GROUP BY n.graph_name, n.coordinate
HAVING COUNT(DISTINCT n.node_type_name) > 1

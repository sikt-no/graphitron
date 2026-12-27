-- The key position a written argMapping path projects out of a node id: the one it names past the id.
-- A projecting landing on a node id of one node binding: one of several, an interface's or a union's,
-- is refused for now. Of a node over a table, the key column the written name reaches on its table.
SELECT l.graph_name,
       l.coordinate,
       l.directive_name,
       l.ordinal,
       l.owner,
       l.target_kind,
       l.target_name,
       l.call_coordinate,
       l.landing_coordinate,
       n.node_type_name,
       n.position
  FROM graphitron_argmapping_landing_occurrence l
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = l.graph_name AND n.coordinate = l.landing_coordinate
  JOIN sql_column_spelling sp
    ON sp.source_name = n.table_source_name AND sp.table_schema = n.table_schema
   AND sp.table_name = n.table_name AND sp.column_name = n.column_name
   AND sp.spelling_upper = UPPER(l.trailing_name)
 WHERE l.graph_name = ?1 AND (l.receives = 'COLUMN'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id m
                    WHERE m.graph_name = n.graph_name AND m.coordinate = n.coordinate
                      AND m.node_type_name <> n.node_type_name))
UNION ALL
-- Of a node a @construct builds, the key slot its @node(keyColumns:) names as the path does.
SELECT l.graph_name,
       l.coordinate,
       l.directive_name,
       l.ordinal,
       l.owner,
       l.target_kind,
       l.target_name,
       l.call_coordinate,
       l.landing_coordinate,
       ct.node_type_name,
       w.position
  FROM graphitron_argmapping_landing_occurrence l
  JOIN graphitron_occurrence_node_id_type_constructed ct
    ON ct.graph_name = l.graph_name AND ct.coordinate = l.landing_coordinate
  JOIN graphitron_node_key_written w
    ON w.graph_name = ct.graph_name AND w.type_name = ct.node_type_name
   AND UPPER(w.spelling) = UPPER(l.trailing_name)
 WHERE l.graph_name = ?1 AND l.receives = 'COLUMN'

-- The column a node id's key position is carried back to on the table its path departs: where the
-- path to the node's table is one foreign-key step, the departing table's column paired with the key
-- column. A filter or a lookup on that table then reads its own column rather than joining the
-- node's table, and so does the table's projection, which packs an output node id down that path
-- from the row's own columns where every key position is carried. A path of several steps, one
-- whose foreign key does not pair the key column, or paths to several types pairing it with
-- different columns, carry nothing back, and state no row.
SELECT n.graph_name,
       n.coordinate,
       n.node_type_name,
       n.bound,
       n.position,
       MIN(sc.from_source_name) AS table_source_name,
       MIN(sc.from_schema) AS table_schema,
       MIN(sc.from_table) AS table_name,
       MIN(sc.from_column) AS column_name
  FROM graphitron_occurrence_node_id n
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = n.graph_name AND sc.coordinate = n.coordinate AND sc.position = 0
   AND sc.to_source_name = n.table_source_name AND sc.to_schema = n.table_schema
   AND sc.to_table = n.table_name AND sc.to_column = n.column_name
 WHERE n.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = sc.graph_name AND s.coordinate = sc.coordinate
                      AND s.target_type = sc.target_type AND s.position > 0))
 GROUP BY n.graph_name, n.coordinate, n.node_type_name, n.bound, n.position
HAVING COUNT(DISTINCT sc.from_source_name || '.' || sc.from_schema || '.' || sc.from_table || '.'
                      || sc.from_column) = 1

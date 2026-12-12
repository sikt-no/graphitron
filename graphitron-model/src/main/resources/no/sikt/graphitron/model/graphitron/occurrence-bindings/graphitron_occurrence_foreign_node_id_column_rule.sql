-- The key columns of each foreign node id, in the order keyColumns was written: each of the
-- element's slots resolved against the bound table by sql_column_spelling, which the binding already
-- required to answer exactly once for every slot. Each position once, however many needs land on the
-- bound table, since the stage table refuses a duplicate key.
SELECT DISTINCT f.graph_name,
       f.coordinate,
       f.bound,
       s.position,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name
  FROM graphitron_occurrence_foreign_node_id f
  JOIN graphitron_occurrence o
    ON o.graph_name = f.graph_name AND o.coordinate = f.coordinate
  JOIN graphitron_element_slot s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
   AND n.landing_schema || '.' || n.landing_table = f.bound
  JOIN sql_column_spelling c
    ON c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
   AND c.table_name = n.landing_table
   AND c.spelling_upper = UPPER(s.spelling) AND c.reach = 1
 WHERE f.graph_name = ?1

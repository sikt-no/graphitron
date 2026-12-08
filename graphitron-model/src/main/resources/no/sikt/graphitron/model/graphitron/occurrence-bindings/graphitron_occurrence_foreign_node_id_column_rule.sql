-- The key columns of each foreign node id, in the order keyColumns was written: each element
-- resolved against the bound table by sql_column_spelling, which the binding already required to
-- answer exactly once for every element. Each position once, however many needs land on the bound
-- table, since the stage table refuses a duplicate key.
SELECT DISTINCT f.graph_name,
       f.coordinate,
       f.bound,
       e.position,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name
  FROM graphitron_occurrence_foreign_node_id f
  JOIN graphitron_occurrence o
    ON o.graph_name = f.graph_name AND o.coordinate = f.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_ast_foreign_node_id_keycolumn_entry e
    ON e.graph_name = da.graph_name AND e.source_name = da.source_name
   AND e.application_line = da.source_line AND e.application_column = da.source_column
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
   AND n.landing_schema || '.' || n.landing_table = f.bound
  JOIN sql_column_spelling c
    ON c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
   AND c.table_name = n.landing_table
   AND c.spelling_upper = UPPER(e.column_ref) AND c.reach = 1
 WHERE f.graph_name = ?1

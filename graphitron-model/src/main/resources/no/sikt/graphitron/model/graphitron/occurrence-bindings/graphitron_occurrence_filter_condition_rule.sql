-- A row input's need from a table the field's rows are on, where the row input's own @condition is
-- applied at the table the need lands on: its join path's target where it writes or infers one,
-- else the need's own landing, which for a row input with no path is its start. A node id's call
-- applied to the start itself, as graphitron_occurrence_applied_table states where no path from the
-- start reaches the node's table, is applied over a need that lands back on its start.
SELECT DISTINCT pn.graph_name,
       pn.coordinate,
       pn.target_type,
       pn.start_source_name AS table_source_name,
       pn.start_schema AS table_schema,
       pn.start_table AS table_name,
       cc.bound
  FROM graphitron_path_need_table pn
  JOIN graphitron_occurrence_row_input ri
    ON ri.graph_name = pn.graph_name AND ri.coordinate = pn.coordinate
   AND ri.table_source_name = pn.start_source_name AND ri.table_schema = pn.start_schema
   AND ri.table_name = pn.start_table
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate AND jp.target_type = pn.target_type
  JOIN graphitron_occurrence_condition cc ON cc.graph_name = pn.graph_name AND cc.coordinate = pn.coordinate
  -- The table the condition's binding binds, whichever binding names it.
  JOIN (SELECT graph_name, coordinate, bound, kind, table_source_name, table_schema, table_name
          FROM graphitron_occurrence_binding_table WHERE graph_name = ?1
        UNION
        SELECT graph_name, coordinate, bound, kind, table_source_name, table_schema, table_name
          FROM graphitron_occurrence_column WHERE graph_name = ?1
        UNION
        SELECT graph_name, coordinate, bound, kind, table_source_name, table_schema, table_name
          FROM graphitron_occurrence_node_id WHERE graph_name = ?1) b
    ON b.graph_name = cc.graph_name AND b.coordinate = cc.coordinate AND b.bound = cc.bound
  JOIN graphitron_occurrence_applied_table a
    ON a.graph_name = cc.graph_name AND a.coordinate = cc.coordinate AND a.bound = cc.bound
 WHERE pn.graph_name = ?1
   AND ((b.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
         AND b.table_schema = COALESCE(jp.target_schema, pn.landing_schema)
         AND b.table_name = COALESCE(jp.target_table, pn.landing_table))
     OR (b.kind = 'NODE_ID'
         AND a.applied_source_name = pn.start_source_name AND a.applied_schema = pn.start_schema
         AND a.applied_table = pn.start_table
         AND COALESCE(jp.target_source_name, pn.landing_source_name) = pn.start_source_name
         AND COALESCE(jp.target_schema, pn.landing_schema) = pn.start_schema
         AND COALESCE(jp.target_table, pn.landing_table) = pn.start_table
         -- Only where the occurrence binds nothing on the start itself, so a need holds one bound:
         -- a participant's need lands on its own node table and takes that call alone.
         AND NOT EXISTS (SELECT 1
                           FROM (SELECT graph_name, coordinate, table_source_name, table_schema, table_name
                                   FROM graphitron_occurrence_binding_table WHERE graph_name = ?1
                                 UNION
                                 SELECT graph_name, coordinate, table_source_name, table_schema, table_name
                                   FROM graphitron_occurrence_column WHERE graph_name = ?1
                                 UNION
                                 SELECT graph_name, coordinate, table_source_name, table_schema, table_name
                                   FROM graphitron_occurrence_node_id WHERE graph_name = ?1) own
                          WHERE own.graph_name = pn.graph_name AND own.coordinate = pn.coordinate
                            AND own.table_source_name = pn.start_source_name
                            AND own.table_schema = pn.start_schema
                            AND own.table_name = pn.start_table)))

-- A row input's need from a table the field's rows are on, where the row input's own @condition is
-- applied at the table the need lands on: its join path's target where it writes or infers one,
-- else the need's own landing, which for a row input with no path is its start. A node id's call
-- whose need lands back on its start, no path from the start reaching the node's table, is applied
-- to the start itself, the id's key handed to it, as graphitron_occurrence_condition_candidate_rule
-- picks its overload.
WITH bound_table (graph_name, coordinate, bound, kind, source_name, schema_name, table_name) AS (
  SELECT graph_name, coordinate, bound, 'TABLE', table_source_name, table_schema, table_name
    FROM graphitron_occurrence_binding_table WHERE graph_name = ?1
  UNION
  SELECT graph_name, coordinate, bound, 'COLUMN', table_source_name, table_schema, table_name
    FROM graphitron_occurrence_column WHERE graph_name = ?1
  UNION
  SELECT graph_name, coordinate, bound, 'NODE_ID', table_source_name, table_schema, table_name
    FROM graphitron_occurrence_node_id WHERE graph_name = ?1
)
SELECT DISTINCT pn.graph_name,
       pn.coordinate,
       pn.target_type,
       pn.start_source_name AS table_source_name,
       pn.start_schema AS table_schema,
       pn.start_table AS table_name,
       cc.bound,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_path_need_table pn
  JOIN graphitron_occurrence_row_input ri
    ON ri.graph_name = pn.graph_name AND ri.coordinate = pn.coordinate
   AND ri.table_source_name = pn.start_source_name AND ri.table_schema = pn.start_schema
   AND ri.table_name = pn.start_table
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate AND jp.target_type = pn.target_type
  JOIN graphitron_occurrence_condition cc ON cc.graph_name = pn.graph_name AND cc.coordinate = pn.coordinate
  JOIN bound_table b ON b.graph_name = cc.graph_name AND b.coordinate = cc.coordinate AND b.bound = cc.bound
 WHERE pn.graph_name = ?1
   AND ((b.source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
         AND b.schema_name = COALESCE(jp.target_schema, pn.landing_schema)
         AND b.table_name = COALESCE(jp.target_table, pn.landing_table))
     OR (b.kind = 'NODE_ID'
         AND COALESCE(jp.target_source_name, pn.landing_source_name) = pn.start_source_name
         AND COALESCE(jp.target_schema, pn.landing_schema) = pn.start_schema
         AND COALESCE(jp.target_table, pn.landing_table) = pn.start_table
         -- Only where the occurrence binds nothing on the start itself, so a need holds one bound:
         -- a participant's need lands on its own node table and takes that call alone.
         AND NOT EXISTS (SELECT 1 FROM bound_table own
                          WHERE own.graph_name = pn.graph_name AND own.coordinate = pn.coordinate
                            AND own.source_name = pn.start_source_name AND own.schema_name = pn.start_schema
                            AND own.table_name = pn.start_table)
         AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table on_node
                           JOIN graphitron_join_path njp
                             ON njp.graph_name = on_node.graph_name AND njp.coordinate = on_node.coordinate
                            AND njp.target_type = on_node.target_type
                          WHERE on_node.graph_name = pn.graph_name AND on_node.coordinate = pn.coordinate
                            AND on_node.start_source_name = pn.start_source_name
                            AND on_node.start_schema = pn.start_schema AND on_node.start_table = pn.start_table
                            AND njp.target_source_name = b.source_name AND njp.target_schema = b.schema_name
                            AND njp.target_table = b.table_name)))

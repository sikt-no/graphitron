-- One rule's node id decisions in graphitron_occurrence_node_id_type_over_table, which its stage writes from
-- each of the decision files in turn; no two of them decide the same occurrence and table.
-- A node type's own id by convention (graphitron_node_own_id_field), where its table has no column
-- of that name: the manual makes that collision an error, the SDL not having said which is meant.
-- Not a write's return, a mutation root over a node's table: that id is the written row's.
SELECT o.graph_name,
       o.coordinate,
       bt.table_schema || '.' || bt.table_name AS bound,
       'OWN_ID_FIELD' AS basis,
       f.type_name AS node_type_name,
       bt.table_source_name,
       bt.table_schema,
       bt.table_name,
       CAST(NULL AS VARCHAR) AS discriminating_container,
       'TABLE' AS backing
  FROM graphitron_occurrence o
  JOIN graphitron_node_own_id_field oi
    ON oi.graph_name = o.graph_name AND oi.coordinate = o.element_coordinate
  JOIN graphitron_field f
    ON f.graph_name = oi.graph_name AND f.coordinate = oi.coordinate
  JOIN graphitron_node n
    ON n.graph_name = f.graph_name AND n.type_name = f.type_name
  JOIN graphitron_tabletype bt
    ON bt.graph_name = n.graph_name AND bt.type_name = n.type_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                    WHERE w.graph_name = o.graph_name AND w.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM sql_column c
                    WHERE c.source_name = bt.table_source_name AND c.table_schema = bt.table_schema
                      AND c.table_name = bt.table_name
                      AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')))

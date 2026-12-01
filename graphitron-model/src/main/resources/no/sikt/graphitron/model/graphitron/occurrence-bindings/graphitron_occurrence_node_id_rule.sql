-- The key columns of each node id decision of this reading: the decided node's, at each position of
-- its key, under the NODE_ID binding written before them.
SELECT t.graph_name,
       t.coordinate,
       t.bound,
       k.position,
       'NODE_ID' AS kind,
       t.basis,
       t.node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_node_id_type t
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = t.graph_name AND k.type_name = t.node_type_name
 WHERE t.graph_name = ?1 AND t.touched_at = ?2

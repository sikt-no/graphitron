-- The NODE_ID binding each node id decision of this reading hangs its key columns under, where the
-- node's key has a column: written after graphitron_occurrence_node_id_type and before the key
-- columns, which reference it. A node whose key resolves to no column binds nothing.
SELECT t.graph_name,
       t.coordinate,
       t.bound,
       'NODE_ID' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_node_id_type t
 WHERE t.graph_name = ?1 AND t.touched_at = ?2
   AND EXISTS (SELECT 1 FROM graphitron_node_keycolumn k
                WHERE k.graph_name = t.graph_name AND k.type_name = t.node_type_name)

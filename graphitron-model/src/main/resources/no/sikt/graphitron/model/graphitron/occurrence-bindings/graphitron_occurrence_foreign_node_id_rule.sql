-- The typeId each FOREIGN_NODE_ID binding encodes under: the claim's, which is the typeId: the
-- author wrote, under every binding the stage wrote for the occurrence in this reading.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       b.kind,
       cl.named AS type_id,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding b
  JOIN graphitron_occurrence o
    ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'FOREIGN_NODE_ID'
 WHERE b.graph_name = ?1 AND b.kind = 'FOREIGN_NODE_ID' AND b.touched_at = ?2

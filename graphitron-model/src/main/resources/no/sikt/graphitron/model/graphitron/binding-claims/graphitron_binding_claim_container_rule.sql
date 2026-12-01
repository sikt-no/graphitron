SELECT cl.graph_name,
       cl.coordinate,
       cl.kind,
       cl.claimer, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_type t
    ON t.graph_name = cl.graph_name AND t.type_name = cl.named AND t.kind IN ('INTERFACE', 'UNION')
 WHERE cl.graph_name = ?1 AND (cl.kind = 'NODE_ID'
   AND NOT EXISTS (SELECT 1 FROM graphitron_node n
                    WHERE n.graph_name = cl.graph_name AND n.type_name = cl.named))

-- What the claim conflict rule weighs at each element: the strongest claims of each family, an
-- overridden claim being no defect; beside them, a @routine a field's written path steps through and
-- no producer claim holds, weighed as the ROUTINE its application writes: a child @routine is a step
-- of the path and never a producer, so its pairing with another claim is judged as a root routine's
-- is, a @lookupKey beside it deferred and a @service a conflict.
SELECT DISTINCT c.graph_name, c.coordinate, c.kind
  FROM graphitron_claim c
  JOIN graphitron_claim_kind k ON k.kind = c.kind
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_claim s
                     JOIN graphitron_claim_kind sk ON sk.kind = s.kind
                    WHERE s.graph_name = c.graph_name AND s.coordinate = c.coordinate
                      AND sk.family = k.family AND s.priority < c.priority))
UNION ALL
SELECT DISTINCT pc.graph_name, pc.element_coordinate, 'ROUTINE'
  FROM graphitron_join_path_claim pc
  JOIN graphitron_ast_path_entry pe
    ON pe.graph_name = pc.graph_name AND pe.source_name = pc.source_name
   AND pe.anchor_line = pc.source_line AND pe.anchor_column = pc.source_column
  JOIN graphitron_ast_routine_entry re
    ON re.graph_name = pe.graph_name AND re.source_name = pe.source_name
   AND re.source_line = pe.element_line AND re.source_column = pe.element_column
 WHERE pc.graph_name = ?1 AND (pc.claim_kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim r
                    WHERE r.graph_name = pc.graph_name AND r.coordinate = pc.element_coordinate
                      AND r.kind = 'ROUTINE'))

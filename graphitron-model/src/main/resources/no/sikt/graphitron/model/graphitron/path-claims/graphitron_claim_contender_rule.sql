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
UNION ALL
-- A @construct claims nothing, running no query of its own, yet its field builds its object from the
-- parent's row and can be nothing else beside, so it contends as CONSTRUCT.
SELECT DISTINCT da.graph_name, da.coordinate, 'CONSTRUCT'
  FROM graphitron_directive_application da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct')
UNION ALL
-- Beside a @construct, a path written on its field contends as REFERENCE and a @splitQuery as
-- SPLIT_QUERY: neither contends anywhere else, so no schema without a @construct gains a contender.
SELECT DISTINCT pc.graph_name, pc.element_coordinate, 'REFERENCE'
  FROM graphitron_join_path_claim pc
 WHERE pc.graph_name = ?1 AND (pc.claim_kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_directive_application da
                WHERE da.graph_name = pc.graph_name AND da.coordinate = pc.element_coordinate
                  AND da.directive_name = 'construct'))
UNION ALL
SELECT DISTINCT sq.graph_name, sq.coordinate, 'SPLIT_QUERY'
  FROM graphitron_directive_application sq
 WHERE sq.graph_name = ?1 AND (sq.directive_name = 'splitQuery'
   AND EXISTS (SELECT 1 FROM graphitron_directive_application da
                WHERE da.graph_name = sq.graph_name AND da.coordinate = sq.coordinate
                  AND da.directive_name = 'construct'))

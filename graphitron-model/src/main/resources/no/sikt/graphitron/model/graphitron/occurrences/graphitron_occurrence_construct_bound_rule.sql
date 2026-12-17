-- Every occurrence directly under an occurrence of a field carrying a @construct: its value is the
-- one the construct's mapping binds to it, not one its own name reads off the parent.
SELECT o.graph_name,
       o.coordinate,
       po.coordinate AS construct_coordinate
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
 WHERE o.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                WHERE bc.graph_name = po.graph_name AND bc.coordinate = po.element_coordinate
                  AND bc.kind = 'CONSTRUCT')

-- The payloads: an object type carrying no @table that a field holding a write's, a routine's or a
-- service's claim returns, not through a connection. One row however many such fields return it.
SELECT DISTINCT pf.graph_name,
       pf.target_type_name AS type_name
  FROM graphitron_field_target pf
  JOIN graphitron_field pff
    ON pff.graph_name = pf.graph_name AND pff.type_name = pf.type_name
   AND pff.field_name = pf.field_name
  JOIN graphitron_claim pc
    ON pc.graph_name = pff.graph_name AND pc.coordinate = pff.coordinate
   AND pc.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE')
 WHERE pf.graph_name = ?1 AND (pf.wrapper_type_name IS NULL
   AND EXISTS (SELECT 1 FROM graphitron_type pt
                WHERE pt.graph_name = pf.graph_name AND pt.type_name = pf.target_type_name
                  AND pt.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application te
                    WHERE te.graph_name = pf.graph_name AND te.coordinate = pf.target_type_name
                      AND te.directive_name = 'table'))

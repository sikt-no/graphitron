-- Ordering key landing rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_landing.
-- A PATH key's whole path, the table its last hop lands on: every element of the path a hop, every
-- hop to-one and no element carrying a condition. A path short of that lands nowhere, and is refused
-- by what stops it.
SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, k.kind,
       h.to_source_name, h.to_schema, h.to_table
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN graphitron_occurrence_ordering_key_hop h
    ON h.graph_name = k.graph_name AND h.coordinate = k.coordinate AND h.choice = k.choice
   AND h.bound = k.bound AND h.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'PATH'
   -- The last hop.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_hop l
                    WHERE l.graph_name = h.graph_name AND l.coordinate = h.coordinate AND l.choice = h.choice
                      AND l.bound = h.bound AND l.position = h.position AND l.hop > h.hop)
   -- Every element a hop.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                    WHERE e.graph_name = fe.graph_name AND e.source_name = fe.source_name
                      AND e.application_line = fe.source_line AND e.application_column = fe.source_column
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_hop eh
                                       WHERE eh.graph_name = k.graph_name AND eh.coordinate = k.coordinate
                                         AND eh.choice = k.choice AND eh.bound = k.bound
                                         AND eh.position = k.position AND eh.hop = e.position))
   -- Every hop to-one.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_hop m
                    WHERE m.graph_name = k.graph_name AND m.coordinate = k.coordinate AND m.choice = k.choice
                      AND m.bound = k.bound AND m.position = k.position AND NOT m.to_one)
   -- No element carrying a condition: a code reference written inside it naming a method.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry ce
                     JOIN graphql_ast_entry ae
                       ON ae.graph_name = ce.graph_name AND ae.source_name = ce.source_name
                      AND ae.parent_line = ce.source_line AND ae.parent_column = ce.source_column
                     JOIN graphitron_ast_code_reference_entry c
                       ON c.graph_name = ae.graph_name AND c.source_name = ae.source_name
                      AND c.source_line = ae.source_line AND c.source_column = ae.source_column
                      AND c.method IS NOT NULL
                    WHERE ce.graph_name = fe.graph_name AND ce.source_name = fe.source_name
                      AND ce.application_line = fe.source_line AND ce.application_column = fe.source_column)

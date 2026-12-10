-- Ordering key hop matched rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_hop_matched.
-- The primary key a MATCHED hop matches the function's result it leaves to: the landing table's, which
-- the element names. A run states the hop ?2, after the hops it states.
SELECT h.graph_name, h.coordinate, h.choice, h.bound, h.position, h.hop, h.kind,
       pk.constraint_source_name, pk.constraint_schema, pk.constraint_table, pk.constraint_name
  FROM graphitron_occurrence_ordering_key_hop h
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = h.graph_name AND ra.coordinate = h.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = h.position
  JOIN graphitron_ast_reference_element_entry e
    ON e.graph_name = fe.graph_name AND e.source_name = fe.source_name
   AND e.application_line = fe.source_line AND e.application_column = fe.source_column
   AND e.position = h.hop
  JOIN graphitron_path_element_key pk
    ON pk.graph_name = e.graph_name AND pk.source_name = e.source_name
   AND pk.source_line = e.source_line AND pk.source_column = e.source_column
   AND pk.kind = 'MATCHED_PRIMARY_KEY'
   AND pk.constraint_source_name = h.to_source_name AND pk.constraint_schema = h.to_schema
   AND pk.constraint_table = h.to_table
 WHERE h.graph_name = ?1 AND h.hop = ?2 AND h.kind = 'MATCHED'

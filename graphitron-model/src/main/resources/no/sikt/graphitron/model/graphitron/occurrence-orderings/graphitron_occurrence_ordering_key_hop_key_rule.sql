-- Ordering key hop key rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_hop_key.
-- The foreign key a KEY hop rides: the one key its element offers joining the two tables the hop does,
-- forward where it leaves the table holding the key, as the hop rule chose it; WRITTEN where the
-- element names it, INFERRED where it names a table. A run states the hop ?2, after the hops it states.
SELECT DISTINCT h.graph_name, h.coordinate, h.choice, h.bound, h.position, h.hop, h.kind,
       rc.source_name AS constraint_source_name, rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table, rc.constraint_name,
       CASE WHEN rc.source_name = h.from_source_name AND rc.table_schema = h.from_schema
             AND rc.table_name = h.from_table THEN 'FORWARD' ELSE 'BACKWARD' END AS direction,
       CASE WHEN pk.kind = 'WRITTEN_FOREIGN_KEY' THEN 'WRITTEN' ELSE 'INFERRED' END AS origin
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
   AND pk.kind IN ('WRITTEN_FOREIGN_KEY', 'INFERRED_FOREIGN_KEY')
  JOIN sql_referential_constraint rc
    ON rc.source_name = pk.constraint_source_name AND rc.table_schema = pk.constraint_schema
   AND rc.table_name = pk.constraint_table AND rc.constraint_name = pk.constraint_name
 WHERE h.graph_name = ?1 AND h.hop = ?2 AND h.kind = 'KEY'
   AND ((rc.source_name = h.from_source_name AND rc.table_schema = h.from_schema AND rc.table_name = h.from_table
         AND rc.referenced_source_name = h.to_source_name AND rc.referenced_schema = h.to_schema
         AND rc.referenced_table = h.to_table)
        OR (rc.referenced_source_name = h.from_source_name AND rc.referenced_schema = h.from_schema
            AND rc.referenced_table = h.from_table
            AND rc.source_name = h.to_source_name AND rc.table_schema = h.to_schema AND rc.table_name = h.to_table
            AND NOT (rc.source_name = h.from_source_name AND rc.table_schema = h.from_schema
                     AND rc.table_name = h.from_table)))

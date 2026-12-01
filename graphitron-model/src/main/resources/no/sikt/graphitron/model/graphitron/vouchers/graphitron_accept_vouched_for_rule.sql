SELECT c.graph_name,
       c.source_name,
       c.source_line,
       c.source_column,
       c.position,
       f.type_name,
       f.field_name
  FROM graphitron_ast_accept_vouched_for_entry c
  JOIN graphql_directive_application d
    ON d.graph_name = c.graph_name AND d.source_name = c.source_name
   AND d.source_line = c.source_line AND d.source_column = c.source_column
  JOIN graphitron_field f
    ON f.graph_name = d.graph_name AND f.type_name = d.coordinate AND f.field_name = c.field_name
 WHERE c.graph_name = ?1 AND (c.nested = FALSE
   -- The voucher field is not a vouched-for field: its value is the voucher itself.
   AND NOT EXISTS (SELECT 1 FROM graphitron_voucher_field v
                    WHERE v.graph_name = f.graph_name AND v.coordinate = f.coordinate)
   -- The first of a field named twice, the second refused.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_accept_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))

SELECT c.graph_name,
       c.source_name,
       c.source_line,
       c.source_column,
       c.position,
       m.type_name,
       m.field_name
  FROM graphitron_ast_issue_vouched_for_entry c
  JOIN graphql_directive_application d
    ON d.graph_name = c.graph_name AND d.source_name = c.source_name
   AND d.source_line = c.source_line AND d.source_column = c.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
  JOIN graphitron_voucher_member m
    ON m.graph_name = i.graph_name AND m.type_name = i.type_name AND m.field_name = c.field_name
 WHERE c.graph_name = ?1 AND (c.nested = FALSE
   -- The first of a field named twice, the second refused.
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_issue_vouched_for_entry e
                    WHERE e.graph_name = c.graph_name AND e.source_name = c.source_name
                      AND e.source_line = c.source_line AND e.source_column = c.source_column
                      AND e.position < c.position AND e.field_name = c.field_name))

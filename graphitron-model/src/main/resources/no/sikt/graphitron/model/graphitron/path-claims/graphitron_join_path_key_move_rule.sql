-- Each claim on a field or an argument, with whether its element reads one row, and the key moves of
-- every element it writes from its first place on.
SELECT c.graph_name,
       c.element_coordinate AS claim_coordinate,
       c.target_type AS claim_target_type,
       e.place - c.first_place AS position,
       rc.source_name AS constraint_source_name,
       rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table,
       rc.constraint_name,
       TRUE AS fk_on_from
  FROM graphitron_join_path_claim c
  JOIN graphitron_ast_path_entry e
    ON e.graph_name = c.graph_name AND e.source_name = c.source_name
   AND e.anchor_line = c.source_line AND e.anchor_column = c.source_column
   AND e.place >= c.first_place
  JOIN graphitron_path_element_key k
    ON k.graph_name = e.graph_name AND k.source_name = e.source_name
   AND k.source_line = e.element_line AND k.source_column = e.element_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = k.constraint_source_name AND rc.table_schema = k.constraint_schema
   AND rc.table_name = k.constraint_table AND rc.constraint_name = k.constraint_name
 WHERE c.graph_name = ?1 AND c.single_valued IS NOT NULL
   AND (NOT CASE WHEN rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
                      AND rc.table_name = rc.referenced_table THEN TRUE ELSE FALSE END
        OR c.single_valued)
UNION ALL
SELECT c.graph_name,
       c.element_coordinate AS claim_coordinate,
       c.target_type AS claim_target_type,
       e.place - c.first_place AS position,
       rc.source_name AS constraint_source_name,
       rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table,
       rc.constraint_name,
       FALSE AS fk_on_from
  FROM graphitron_join_path_claim c
  JOIN graphitron_ast_path_entry e
    ON e.graph_name = c.graph_name AND e.source_name = c.source_name
   AND e.anchor_line = c.source_line AND e.anchor_column = c.source_column
   AND e.place >= c.first_place
  JOIN graphitron_path_element_key k
    ON k.graph_name = e.graph_name AND k.source_name = e.source_name
   AND k.source_line = e.element_line AND k.source_column = e.element_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = k.constraint_source_name AND rc.table_schema = k.constraint_schema
   AND rc.table_name = k.constraint_table AND rc.constraint_name = k.constraint_name
 WHERE c.graph_name = ?1 AND c.single_valued IS NOT NULL
   AND (NOT CASE WHEN rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
                      AND rc.table_name = rc.referenced_table THEN TRUE ELSE FALSE END
        OR NOT c.single_valued)

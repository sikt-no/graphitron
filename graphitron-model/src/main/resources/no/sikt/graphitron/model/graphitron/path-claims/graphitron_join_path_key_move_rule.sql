-- Each claim on a field or an argument, with whether its element reads one row, and the key moves of
-- every element it writes from its first place on.
WITH claim (graph_name, claim_coordinate, claim_target_type, source_name, anchor_line,
            anchor_column, first_place, single_valued) AS (
  SELECT c.graph_name, c.element_coordinate, c.target_type, c.source_name, c.source_line,
         c.source_column, c.first_place, c.single_valued
    FROM graphitron_join_path_claim c
   WHERE c.graph_name = ?1 AND (c.single_valued IS NOT NULL)
),
offered (graph_name, claim_coordinate, claim_target_type, position, single_valued,
         source_name, table_schema, table_name, constraint_name, self) AS (
  SELECT cl.graph_name, cl.claim_coordinate, cl.claim_target_type, e.place - cl.first_place,
         cl.single_valued, rc.source_name, rc.table_schema, rc.table_name, rc.constraint_name,
         CASE WHEN rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
                   AND rc.table_name = rc.referenced_table THEN TRUE ELSE FALSE END
    FROM claim cl
    JOIN graphitron_ast_path_entry e
      ON e.graph_name = cl.graph_name AND e.source_name = cl.source_name
     AND e.anchor_line = cl.anchor_line AND e.anchor_column = cl.anchor_column
     AND e.place >= cl.first_place
    JOIN graphitron_path_element_key k
      ON k.graph_name = e.graph_name AND k.source_name = e.source_name
     AND k.source_line = e.element_line AND k.source_column = e.element_column
    JOIN sql_referential_constraint rc
      ON rc.source_name = k.constraint_source_name AND rc.table_schema = k.constraint_schema
     AND rc.table_name = k.constraint_table AND rc.constraint_name = k.constraint_name
 WHERE cl.graph_name = ?1
)
SELECT graph_name,
       claim_coordinate,
       claim_target_type,
       position,
       source_name AS constraint_source_name,
       table_schema AS constraint_schema,
       table_name AS constraint_table,
       constraint_name,
       TRUE AS fk_on_from, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM offered
 WHERE offered.graph_name = ?1 AND (NOT self OR single_valued)
UNION ALL
SELECT graph_name,
       claim_coordinate,
       claim_target_type,
       position,
       source_name AS constraint_source_name,
       table_schema AS constraint_schema,
       table_name AS constraint_table,
       constraint_name,
       FALSE AS fk_on_from, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM offered
 WHERE offered.graph_name = ?1 AND (NOT self OR NOT single_valued)

-- The tables the claim that took effect names for each occurrence at the depth ?3, by the rule the
-- source written ahead of it records, each referenced as the catalog holds it.
SELECT DISTINCT c.graph_name, c.coordinate, c.table_source_name, c.table_schema, c.table_name, c.kind, c.basis,
       st.source_name AS table_source_ref, st.table_schema AS table_schema_ref,
       st.table_name AS table_name_ref,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_source_claim_table c
  JOIN graphitron_occurrence_source s
    ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate AND s.rule = c.rule
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  LEFT JOIN sql_table st
    ON st.source_name = c.table_source_name AND st.table_schema = c.table_schema
   AND st.table_name = c.table_name
 WHERE c.graph_name = ?1 AND o.depth = ?3

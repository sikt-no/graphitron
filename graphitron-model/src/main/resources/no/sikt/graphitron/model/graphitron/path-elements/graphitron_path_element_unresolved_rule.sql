-- Each name a path element writes that the graph's catalogs do not answer: a key: naming no foreign
-- key and no primary key, a table: naming no table. An element writing both has a row for each that
-- names nothing, so a misspelled one is never passed over for the other. A blank name is no name.
SELECT k.graph_name,
       k.source_name,
       k.source_line,
       k.source_column,
       'KEY' AS part,
       TRIM(k.key_ref) AS spelling
  FROM graphitron_ast_reference_key_step_entry k
 WHERE k.graph_name = ?1 AND TRIM(k.key_ref) <> ''
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_key r
                    WHERE r.graph_name = k.graph_name AND r.source_name = k.source_name
                      AND r.source_line = k.source_line AND r.source_column = k.source_column
                      AND r.kind IN ('WRITTEN_FOREIGN_KEY', 'WRITTEN_PRIMARY_KEY'))
UNION ALL
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       'TABLE' AS part,
       TRIM(t.table_ref) AS spelling
  FROM graphitron_ast_reference_table_step_entry t
 WHERE t.graph_name = ?1 AND TRIM(t.table_ref) <> ''
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_table r
                    WHERE r.graph_name = t.graph_name AND r.source_name = t.source_name
                      AND r.source_line = t.source_line AND r.source_column = t.source_column)

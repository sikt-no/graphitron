-- A TABLE_AMBIGUOUS defect's detail is the spelling its rule matched against graphitron_spelled_table,
-- so its candidates are that spelling's rows and agree with the defect by construction. This reads
-- the detail as the spelling: a change to what that rule writes there changes what this names.
-- A TABLE_AMBIGUOUS defect's detail is the spelling its rule matched against graphitron_spelled_table,
-- so its candidates are that spelling's rows and agree with the defect by construction. This reads
-- the detail as the spelling: a change to what that rule writes there changes what this names.
SELECT d.graph_name,
       d.source_name,
       d.source_line,
       d.source_column,
       d.code,
       CAST(?3 AS VARCHAR) AS stage,
       sp.table_source_name,
       sp.table_schema,
       sp.table_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_entry_defect d
  JOIN graphitron_spelled_table sp
    ON sp.graph_name = d.graph_name AND sp.spelling = d.detail
 WHERE d.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = d.source_name AND pd.source_line = d.source_line AND pd.source_column = d.source_column AND pd.code = d.code AND pd.stage = ?3 AND pd.touched_at = ?2) AND (d.code = 'TABLE_AMBIGUOUS')

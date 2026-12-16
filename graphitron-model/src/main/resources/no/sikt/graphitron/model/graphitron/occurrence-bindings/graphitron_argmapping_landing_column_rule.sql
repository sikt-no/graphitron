-- The column each @construct mapping entry names under each occurrence of its construct field whose
-- row is read from one table, as graphitron_occurrence_source.tables states: the right-hand side looked
-- up in that row, where one name is a column, by sql_column_spelling's precedence, landing where exactly
-- one column answers. A path of several names, a name no column answers or one two answer lands nowhere,
-- and the stage's defect rule refuses it where it is written. A row of several tables lands nothing,
-- and its entries are not judged.
SELECT e.graph_name,
       e.coordinate,
       e.directive_name,
       e.ordinal,
       e.owner,
       e.target_kind,
       e.target_name,
       e.call_coordinate,
       'COLUMN' AS kind,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name,
       c.matched_by
  FROM graphitron_argmapping_entry_call e
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = e.graph_name AND p.coordinate = e.coordinate AND p.directive_name = e.directive_name
   AND p.ordinal = e.ordinal AND p.owner = e.owner AND p.target_kind = e.target_kind
   AND p.target_name = e.target_name
  JOIN graphitron_occurrence_source os
    ON os.graph_name = e.graph_name AND os.coordinate = e.call_coordinate AND os.kind = 'TABLE'
   AND os.tables = 'ONE'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = os.graph_name AND st.coordinate = os.coordinate
  JOIN sql_column_spelling c
    ON c.source_name = st.table_source_name AND c.table_schema = st.table_schema
   AND c.table_name = st.table_name AND c.spelling_upper = UPPER(p.path_head) AND c.reach = 1
 WHERE e.graph_name = ?1 AND (e.directive_name = 'construct' AND p.context = 'ROW' AND p.path_segments = 1
)

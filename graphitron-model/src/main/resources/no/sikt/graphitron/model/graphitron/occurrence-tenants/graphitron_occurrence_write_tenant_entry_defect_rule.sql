-- Write tenant defect rule: the rows the occurrence-tenants stage writes into graphitron_entry_defect
-- for an update of a tenant's table, read against the columns its input binds and their roles.
-- An update of a table holding the tenant column, at the field, whose input names the row by no
-- required value of that column: no input field binding it as a key, a filter or a dropped column of a
-- node id, present on every call and decoded as one node type. The row it updates lies in one tenant's
-- database, and nothing says which. A column it sets routes nothing: it is the value written, not the
-- row's tenant.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'UNROUTED_WRITE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-tenants' AS stage
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = w.graph_name AND tc.source_name = w.table_source_name
   AND tc.table_schema = w.table_schema AND tc.table_name = w.table_name
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                    WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate
                      AND c.column_name = tc.column_name AND c.role IN ('KEY', 'FILTER', 'DROPPED')
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_optional op
                                       WHERE op.graph_name = c.graph_name AND op.coordinate = c.input_coordinate)
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types st
                                       WHERE st.graph_name = c.graph_name AND st.coordinate = c.input_coordinate))
UNION ALL
-- An input field an update sets the tenant column by, at the input field, where no input names the row
-- by that column: a row lives in its tenant's database, so an update cannot move it to another tenant,
-- and the value would name a tenant other than the row's own. A column the input also names the row by
-- is only restated, the value the row was found by. The detail is the column.
SELECT DISTINCT s.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_SETS_TENANT_COLUMN', s.column_name, 'occurrence-tenants'
  FROM graphitron_occurrence_identifying_write_column s
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = s.graph_name AND tc.source_name = s.table_source_name
   AND tc.table_schema = s.table_schema AND tc.table_name = s.table_name AND tc.column_name = s.column_name
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.input_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE s.graph_name = ?1 AND s.role = 'SET'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column k
                    WHERE k.graph_name = s.graph_name AND k.coordinate = s.coordinate
                      AND k.column_name = s.column_name AND k.role = 'KEY')

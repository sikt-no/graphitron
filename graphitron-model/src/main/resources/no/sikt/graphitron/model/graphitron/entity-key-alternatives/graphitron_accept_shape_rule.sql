-- What each @accept vouches for, one row per vouched-for field on a table-bound accepting type: its
-- name, its place as written, and the Java type of the column it reads at its type's table, null where it reads none, which
-- graphitron_entity_key_vouched_for_entry_defect_rule refuses on its own.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.field_name, c.type_name,
       col.binding_type, c.position
  FROM graphitron_voucher_vouched_for c
  -- The accepting side's vouched-for fields alone: an @issue's are the issuer's to read.
  JOIN graphql_ast_directive_application_entry a
    ON a.graph_name = c.graph_name AND a.source_name = c.source_name
   AND a.source_line = c.source_line AND a.source_column = c.source_column AND a.name = 'accept'
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = c.graph_name AND tt.type_name = c.type_name
  LEFT JOIN graphitron_occurrence_column oc
    ON oc.graph_name = f.graph_name AND oc.coordinate = f.coordinate
   AND oc.bound = tt.table_schema || '.' || tt.table_name
  LEFT JOIN sql_column col
    ON col.source_name = oc.table_source_name AND col.table_schema = oc.table_schema
   AND col.table_name = oc.table_name AND col.column_name = oc.column_name
 WHERE c.graph_name = ?1

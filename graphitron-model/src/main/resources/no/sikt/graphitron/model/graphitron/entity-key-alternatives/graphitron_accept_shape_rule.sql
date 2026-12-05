-- What each @accept vouches for, one row per vouched-for field on a table-bound accepting type: its
-- name and the Java type of the column it reads at its type's table, null where it reads none, which
-- graphitron_entity_key_vouched_for_entry_defect_rule refuses on its own.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.field_name, c.type_name,
       col.binding_type
  FROM graphitron_accept_vouched_for c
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

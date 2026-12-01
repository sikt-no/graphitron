SELECT m.graph_name,
       m.type_name,
       m.field_name,
       tt.table_source_name,
       tt.table_schema,
       tt.table_name,
       sp.column_name,
       f.named_type AS scalar_name
  FROM graphitron_voucher_member m
  JOIN graphql_field f
    ON f.graph_name = m.graph_name AND f.type_name = m.type_name AND f.field_name = m.field_name
  JOIN graphitron_tabletype tt
    ON tt.graph_name = m.graph_name AND tt.type_name = m.type_name AND tt.named_type_kind = 'OBJECT'
  LEFT JOIN graphql_directive_application fa
    ON fa.graph_name = m.graph_name AND fa.coordinate = m.coordinate
   AND fa.directive_name = 'field' AND fa.ordinal = 0
  LEFT JOIN graphitron_ast_binding_entry be
    ON be.graph_name = fa.graph_name AND be.source_name = fa.source_name
   AND be.source_line = fa.source_line AND be.source_column = fa.source_column
  JOIN sql_column_spelling sp
    ON sp.source_name = tt.table_source_name AND sp.table_schema = tt.table_schema
   AND sp.table_name = tt.table_name
   AND sp.spelling_upper = UPPER(COALESCE(be.name_ref, m.field_name)) AND sp.reach = 1
 WHERE m.graph_name = ?1 AND (f.is_list = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphql_type t
                    WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                      AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION', 'INPUT_OBJECT')))

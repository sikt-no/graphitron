-- Pivot rule: each occurrence of a field carrying @pivot with the columns its on: and value: name, on the
-- table its path reaches. A spelling is resolved as every other is, by sql_column_spelling, and one
-- reaching no column or several gives no row. For example Film.titleTexts with on: "LANG_CODE" reads
-- lang_code at public.film_translation.
--
-- Only a field returning one plain object has slots to fill: a list, a scalar, a polymorphic type, a
-- table-bound type and an @error type are each a defect of their own.
SELECT o.graph_name, o.coordinate, jp.target_type,
       jp.target_source_name AS table_source_name, jp.target_schema AS table_schema, jp.target_table AS table_name,
       oc.column_name AS on_column_name, vc.column_name AS value_column_name
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column AND d.ordinal = 0
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_join_path jp
    ON jp.graph_name = o.graph_name AND jp.coordinate = o.coordinate AND jp.target_type = f.named_type
  JOIN sql_column_spelling oc
    ON oc.source_name = jp.target_source_name AND oc.table_schema = jp.target_schema
   AND oc.table_name = jp.target_table AND oc.spelling_upper = UPPER(p.on_column) AND oc.reach = 1
  JOIN sql_column_spelling vc
    ON vc.source_name = jp.target_source_name AND vc.table_schema = jp.target_schema
   AND vc.table_name = jp.target_table AND vc.spelling_upper = UPPER(p.value_column) AND vc.reach = 1
 WHERE p.graph_name = ?1 AND f.is_list = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = f.graph_name AND tt.type_name = f.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application er
                    WHERE er.graph_name = f.graph_name AND er.coordinate = f.named_type
                      AND er.directive_name = 'error')

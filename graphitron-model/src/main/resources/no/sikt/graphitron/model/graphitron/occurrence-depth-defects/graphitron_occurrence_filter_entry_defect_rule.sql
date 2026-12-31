-- Filter defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect.
-- An element field of a list of input objects a filter compares that cannot be one cell of the row
-- its element is, at the field's declaration: once per rule it breaks, however many occurrences
-- graphitron_occurrence_list_element_defect states it breaks it at.
SELECT DISTINCT d.graph_name, el.source_name, el.source_line, el.source_column, d.code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_list_element_defect d
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE d.graph_name = ?1 AND d.code <> 'LIST_CONDITION_BELOW_LIST'
UNION ALL
-- A list field's @condition taking a value read per element of the list, at the @condition.
SELECT DISTINCT d.graph_name, da.source_name, da.source_line, da.source_column, d.code,
       CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_list_element_defect d
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'condition'
 WHERE d.graph_name = ?1 AND d.code = 'LIST_CONDITION_BELOW_LIST'
UNION ALL
-- A filter term of one value, not a list, bound to an array column, at the term's declaration: one
-- value is no value of an array, and a list compared with the array whole is the term that means one.
-- A byte[] column holds one binary value and is no array here. A term an override suppresses, or the
-- key of a @lookupKey, is no filter's. The detail is the column.
SELECT DISTINCT ft.graph_name, el.source_name, el.source_line, el.source_column,
       'FILTER_SCALAR_AGAINST_ARRAY_COLUMN', MIN(sc.table_schema || '.' || sc.table_name || '.' || sc.column_name),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = ft.graph_name AND pn.coordinate = ft.coordinate
   AND pn.start_source_name = ft.table_source_name AND pn.start_schema = ft.table_schema
   AND pn.start_table = ft.table_name
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate AND jp.target_type = pn.target_type
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = pn.graph_name AND oc.coordinate = pn.coordinate
   AND oc.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
   AND oc.table_schema = COALESCE(jp.target_schema, pn.landing_schema)
   AND oc.table_name = COALESCE(jp.target_table, pn.landing_table)
  JOIN sql_column sc
    ON sc.source_name = oc.table_source_name AND sc.table_schema = oc.table_schema
   AND sc.table_name = oc.table_name AND sc.column_name = oc.column_name
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE ft.graph_name = ?1 AND LEFT(sc.binding_type, 1) = '[' AND sc.binding_type <> '[B'
   AND COALESCE(a.is_list, f.is_list) = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                     JOIN graphitron_directive_application k
                       ON k.graph_name = ao.graph_name AND k.coordinate = ao.element_coordinate
                      AND k.directive_name = 'lookupKey'
                    WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate)
 GROUP BY ft.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A filter term or a lookup key that is no GraphQL enum, compared with a column a Java enum binds, at
-- the term's declaration: the column holds a closed set of values, and a String or any other scalar
-- lets a client send a value outside it. A term an override suppresses is no filter's. The detail is
-- the column.
SELECT DISTINCT ft.graph_name, el.source_name, el.source_line, el.source_column,
       'FILTER_ENUM_COLUMN_NOT_ENUM', MIN(sc.table_schema || '.' || sc.table_name || '.' || sc.column_name),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  JOIN graphitron_occurrence_column oc ON oc.graph_name = o.graph_name AND oc.coordinate = o.coordinate
  JOIN sql_column sc
    ON sc.source_name = oc.table_source_name AND sc.table_schema = oc.table_schema
   AND sc.table_name = oc.table_name AND sc.column_name = oc.column_name
  JOIN sql_enum_binding eb ON eb.source_name = sc.source_name AND eb.class_fqn = sc.binding_type
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE ft.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_argument a
                     JOIN graphitron_type t ON t.graph_name = a.graph_name AND t.type_name = a.named_type
                    WHERE a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate AND t.kind = 'ENUM')
   AND NOT EXISTS (SELECT 1 FROM graphitron_field f
                     JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
                    WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND t.kind = 'ENUM')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
 GROUP BY ft.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A filter term or a lookup key of a GraphQL enum, compared with a column a Java enum binds, one of
-- whose values names no constant of that enum, at the term's declaration: the value is read as the
-- constant of its @field(name:), else its own name, and Enum.valueOf throws when a client sends it.
-- A term an override suppresses is no filter's. The detail is the first such value.
SELECT DISTINCT ft.graph_name, el.source_name, el.source_line, el.source_column,
       'ENUM_CONSTANT_MISSING', MIN(v.coordinate), 'occurrence-depth-defects'
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  JOIN graphitron_occurrence_column oc ON oc.graph_name = o.graph_name AND oc.coordinate = o.coordinate
  JOIN sql_column sc
    ON sc.source_name = oc.table_source_name AND sc.table_schema = oc.table_schema
   AND sc.table_name = oc.table_name AND sc.column_name = oc.column_name
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate AND it.type_kind = 'ENUM'
  JOIN graphitron_enum_value v ON v.graph_name = it.graph_name AND v.type_name = it.type_name
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE ft.graph_name = ?1
   -- Read as a constant of the column's class, as the binding states.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_column_conversion cv
                WHERE cv.graph_name = oc.graph_name AND cv.coordinate = oc.coordinate
                  AND cv.bound = oc.bound AND cv.conversion = 'ENUM_CONSTANT')
   AND EXISTS (SELECT 1 FROM sql_enum_binding_literal k0
                WHERE k0.source_name = sc.source_name AND k0.class_fqn = sc.binding_type)
   AND NOT EXISTS (SELECT 1 FROM sql_enum_binding_literal k
                    WHERE k.source_name = sc.source_name AND k.class_fqn = sc.binding_type
                      AND k.constant_name = v.runtime_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
 GROUP BY ft.graph_name, el.source_name, el.source_line, el.source_column

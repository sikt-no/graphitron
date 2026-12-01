-- An @assertType on an argument or input field with its component written as a string. A
-- directive definition's argument has no element the generator emits and is not read.
SELECT da.graph_name,
       da.coordinate,
       da.ordinal,
       cv.written_text AS component, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application da
  JOIN graphitron_element el
    ON el.graph_name = da.graph_name AND el.coordinate = da.coordinate
   AND el.element_kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphql_ast_applied_argument_entry ca
    ON ca.graph_name = da.graph_name AND ca.source_name = da.source_name
   AND ca.parent_line = da.source_line AND ca.parent_column = da.source_column
   AND ca.name = 'component'
  JOIN graphql_ast_value_entry cv
    ON cv.graph_name = ca.graph_name AND cv.source_name = ca.source_name
   AND cv.holder_line = ca.source_line AND cv.holder_column = ca.source_column
   AND cv.parent_line IS NULL
 WHERE da.graph_name = ?1 AND (da.directive_name = 'assertType' AND cv.kind = 'STRING')

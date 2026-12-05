-- Node start rule: the roots of graphitron_assert_type_node at depth 0, the type: literal of each
-- requirement graphitron_assert_type_rule states, where it is a condition, with the operator and, for
-- is and implements, the type named. graphitron_assert_type_node_step_rule steps down from these.
SELECT da.graph_name, da.coordinate, da.ordinal, CAST('0' AS VARCHAR) AS node_path,
       CAST(NULL AS VARCHAR) AS parent_path,
       c.operator, c.type_name,
       tv.source_name, tv.source_line, tv.source_column, CAST(0 AS INT) AS depth
  FROM graphql_directive_application da
  JOIN graphitron_element el
    ON el.graph_name = da.graph_name AND el.coordinate = da.coordinate
   AND el.element_kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphql_ast_applied_argument_entry ta
    ON ta.graph_name = da.graph_name AND ta.source_name = da.source_name
   AND ta.parent_line = da.source_line AND ta.parent_column = da.source_column AND ta.name = 'type'
  JOIN graphql_ast_value_entry tv
    ON tv.graph_name = ta.graph_name AND tv.source_name = ta.source_name
   AND tv.holder_line = ta.source_line AND tv.holder_column = ta.source_column
   AND tv.parent_line IS NULL
  JOIN graphitron_assert_type_condition c
    ON c.graph_name = tv.graph_name AND c.source_name = tv.source_name
   AND c.source_line = tv.source_line AND c.source_column = tv.source_column
 WHERE da.graph_name = ?1 AND da.directive_name = 'assertType' AND tv.kind = 'OBJECT'
   -- the requirement itself is a row, its component written as a string
   AND EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry ca
                 JOIN graphql_ast_value_entry cv
                   ON cv.graph_name = ca.graph_name AND cv.source_name = ca.source_name
                  AND cv.holder_line = ca.source_line AND cv.holder_column = ca.source_column
                  AND cv.parent_line IS NULL
                WHERE ca.graph_name = da.graph_name AND ca.source_name = da.source_name
                  AND ca.parent_line = da.source_line AND ca.parent_column = da.source_column
                  AND ca.name = 'component' AND cv.kind = 'STRING')

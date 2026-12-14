-- DML write defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect,
-- for a @mutation write read against the statement graphitron_occurrence_producer_write states for it.
-- A write handing many rows to a field declaring one, at the write's own field: it takes a list
-- argument, one row per element, and the field has room for one of them. A write matching many rows
-- by one input is not this: the one row it hands a single field is the one a match found, or none.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'MANY_KEYS_INTO_ONE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE w.graph_name = ?1 AND w.hands = 'MANY' AND (w.matches IS NULL OR w.matches = 'ONE')
   AND NOT f.is_list AND ft.wrapper_type_name IS NULL
   -- A payload is the many rows' carrier: the field under it holding them is judged on its own.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_result r
                    WHERE r.graph_name = w.graph_name AND r.coordinate = w.coordinate
                      AND r.shape = 'OBJECT')
UNION ALL
-- A @condition on an input field of an input object a write takes, at any depth under its argument, at
-- the @condition: the input holds the values an insert or an update writes and the keys an update or a
-- delete matches its rows by, never a filter, and an insert matches no row at all, so a condition,
-- overriding or not, has no statement to narrow. The input type is the write's whether or not a read
-- takes it too: one row per @condition however many writes and reads take the field.
SELECT DISTINCT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE', 'condition', 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
  JOIN graphql_directive_application dc
    ON dc.graph_name = o.graph_name AND dc.coordinate = o.element_coordinate
   AND dc.directive_name = 'condition'
 WHERE w.graph_name = ?1

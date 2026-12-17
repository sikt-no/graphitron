-- DML write defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect,
-- for a @mutation write read against the statement graphitron_occurrence_producer_write states for it.
-- A write handing many rows to a field declaring one, at the field: one taking a list argument, one row
-- per element, or a delete whose decided match is many, its input covering no key with
-- @mutation(multiRow: true), every row its filter matches; the write's own field, or an ID field of
-- the object it returns, has room for one of them. A write matching one row by each input is not
-- this, whatever multiRow says: the one row it hands a single field is the one its key found, or none.
-- An update matching many is refused for that alone (WRITE_BY_FILTER_UNSUPPORTED), so not here.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'MANY_KEYS_INTO_ONE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence wo ON wo.graph_name = w.graph_name AND wo.coordinate = w.coordinate
  JOIN graphitron_field wf ON wf.graph_name = wo.graph_name AND wf.coordinate = wo.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = wf.graph_name AND el.coordinate = wf.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = wf.graph_name AND ft.type_name = wf.type_name AND ft.field_name = wf.field_name
 WHERE w.graph_name = ?1 AND NOT wf.is_list AND ft.wrapper_type_name IS NULL
   AND (EXISTS (SELECT 1 FROM graphitron_argument a
                 WHERE a.graph_name = wf.graph_name AND a.type_name = wf.type_name
                   AND a.field_name = wf.field_name AND a.is_list)
        OR w.kind = 'DELETE'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_match im
                        WHERE im.graph_name = w.graph_name AND im.coordinate = w.coordinate AND im.matches = 'MANY'))
   -- The write's own field, unless it returns a payload: a payload is the many rows' carrier, and
   -- its fields re-reading the rows are judged on their own.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_result r
                    WHERE r.graph_name = w.graph_name AND r.coordinate = w.coordinate AND r.shape = 'OBJECT')
UNION ALL
-- An ID field of the object the write returns, which has room for one of the rows' ids.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'MANY_KEYS_INTO_ONE', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence wo ON wo.graph_name = w.graph_name AND wo.coordinate = w.coordinate
  JOIN graphitron_field wf ON wf.graph_name = wo.graph_name AND wf.coordinate = wo.element_coordinate
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE w.graph_name = ?1 AND NOT f.is_list AND ft.wrapper_type_name IS NULL AND f.named_type = 'ID'
   AND (EXISTS (SELECT 1 FROM graphitron_argument a
                 WHERE a.graph_name = wf.graph_name AND a.type_name = wf.type_name
                   AND a.field_name = wf.field_name AND a.is_list)
        OR w.kind = 'DELETE'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_match im
                        WHERE im.graph_name = w.graph_name AND im.coordinate = w.coordinate AND im.matches = 'MANY'))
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

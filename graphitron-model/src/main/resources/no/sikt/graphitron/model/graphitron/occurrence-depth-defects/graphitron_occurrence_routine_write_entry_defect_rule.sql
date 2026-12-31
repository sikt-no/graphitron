-- Routine write defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect.
-- A routine write handing back records of a table along no path out of the function's result, at the
-- field: with no first step there is no key to capture and lift the records by, and the write is not
-- generated yet. The detail is the table the records land on.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_LIFT_WITHOUT_STEP_UNSUPPORTED' AS code, res.table_name AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  -- A table-valued function's write: a routine with no table of its own is called, not read in FROM.
  JOIN sql_table fn
    ON fn.source_name = pr.routine_source_name AND fn.table_schema = pr.table_schema
   AND fn.table_name = pr.routine_name
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
   AND res.shape IN ('SINGLE_RECORD', 'RECORD_LIST') AND res.table_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = p.graph_name AND s.coordinate = p.coordinate
                      AND s.target_type = ft.target_type_name AND s.position = 0)
UNION ALL
-- A routine write's object result with a field under it encoding a node id from the returned keys, at
-- the field: the re-read that would encode it is not generated yet. The detail is the field's name.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_NODE_ID_FROM_KEYS_UNSUPPORTED', c.name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  -- A table-valued function's write: a routine with no table of its own is called, not read in FROM.
  JOIN sql_table fn
    ON fn.source_name = pr.routine_source_name AND fn.table_schema = pr.table_schema
   AND fn.table_name = pr.routine_name
  JOIN graphitron_occurrence c
    ON c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD'
  JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
   AND res.shape = 'OBJECT'
   AND ((EXISTS (SELECT 1 FROM graphitron_binding_claim x
                  WHERE x.graph_name = c.graph_name AND x.coordinate = c.element_coordinate AND x.kind = 'NODE_ID')
         AND EXISTS (SELECT 1 FROM graphitron_join_path jp
                      WHERE jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
                        AND jp.target_type = ft.target_type_name AND jp.target_source_name = pr.routine_source_name
                        AND jp.target_schema = pr.table_schema AND jp.target_table = pr.routine_name))
        -- An ID naming no member encodes the written row's id with no @nodeId, as under a @mutation
        -- write, and leads no path anywhere.
        OR (cf.named_type = 'ID'
            AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                             WHERE x.graph_name = c.graph_name AND x.coordinate = c.element_coordinate
                               AND x.kind = 'NODE_ID')
            AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application fd
                             WHERE fd.graph_name = cf.graph_name AND fd.coordinate = cf.coordinate
                               AND fd.directive_name = 'field')))
UNION ALL
-- A routine write's object result re-read by more than one field, at the field: the write captures
-- the keys of one, and several are not generated yet. The detail is the number of fields.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_SEVERAL_RE_READS_UNSUPPORTED', CAST((SELECT COUNT(*) FROM graphitron_occurrence c
           JOIN graphitron_occurrence_source_key k
             ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
          WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD') AS VARCHAR),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  -- A table-valued function's write: a routine with no table of its own is called, not read in FROM.
  JOIN sql_table fn
    ON fn.source_name = pr.routine_source_name AND fn.table_schema = pr.table_schema
   AND fn.table_name = pr.routine_name
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
   AND res.shape = 'OBJECT'
   AND EXISTS (SELECT 1 FROM graphitron_join_path jp
                WHERE jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
                  AND jp.target_type = ft.target_type_name AND jp.target_source_name = pr.routine_source_name
                  AND jp.target_schema = pr.table_schema AND jp.target_table = pr.routine_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence c
                JOIN graphitron_binding_claim x
                  ON x.graph_name = c.graph_name AND x.coordinate = c.element_coordinate AND x.kind = 'NODE_ID'
               WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD')
   AND (SELECT COUNT(*) FROM graphitron_occurrence c
           JOIN graphitron_occurrence_source_key k
             ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
          WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD') > 1
UNION ALL
-- A routine write's object result re-read by one field that is single and non-null, at the field: a
-- re-read finding no row could not answer it, and the write is not generated yet. The detail is the
-- field's name.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_NON_NULL_RE_READ_UNSUPPORTED', c.name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  -- A table-valued function's write: a routine with no table of its own is called, not read in FROM.
  JOIN sql_table fn
    ON fn.source_name = pr.routine_source_name AND fn.table_schema = pr.table_schema
   AND fn.table_name = pr.routine_name
  JOIN graphitron_occurrence c
    ON c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD'
  JOIN graphitron_occurrence_source_key k
    ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
  JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT'
   AND res.shape = 'OBJECT'
   AND EXISTS (SELECT 1 FROM graphitron_join_path jp
                WHERE jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
                  AND jp.target_type = ft.target_type_name AND jp.target_source_name = pr.routine_source_name
                  AND jp.target_schema = pr.table_schema AND jp.target_table = pr.routine_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence c
                JOIN graphitron_binding_claim x
                  ON x.graph_name = c.graph_name AND x.coordinate = c.element_coordinate AND x.kind = 'NODE_ID'
               WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD')
   AND (SELECT COUNT(*) FROM graphitron_occurrence c
           JOIN graphitron_occurrence_source_key k
             ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
          WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD') = 1
   AND NOT cf.is_list AND cf.non_null
UNION ALL
-- A routine write handing back one record whose path rides a key reaching many rows with no condition
-- of its own, at the field: one written row could answer as several. A condition on the step is the
-- author's word that one row is meant, and a step whose rows the catalog cannot judge, a condition's
-- alone or a routine's, is not refused. The detail is the table the first such step arrives at.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_PATH_FANS_OUT', s.to_table, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_join_path_fan_out fo
    ON fo.graph_name = p.graph_name AND fo.coordinate = p.coordinate AND fo.target_type = ft.target_type_name
  JOIN graphitron_join_path_step s
    ON s.graph_name = fo.graph_name AND s.coordinate = fo.coordinate AND s.target_type = fo.target_type
   AND s.position = fo.position
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND NOT f.is_list
UNION ALL
-- A plural identifying mutation behind a routine returning a table, with no default order stated on
-- the routine's result, at the field: the field owes its answer in the order of its input, and the
-- rows of a table have none of their own. The detail is the list argument's name.
SELECT io.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_PLURAL_UNORDERED', a.argument_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_input_order io
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
  JOIN sql_table ft
    ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
   AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
  JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_occurrence ao ON ao.graph_name = io.graph_name AND ao.coordinate = io.argument_coordinate
  JOIN graphitron_argument a ON a.graph_name = ao.graph_name AND a.coordinate = ao.element_coordinate
 WHERE io.graph_name = ?1 AND io.declared_by = 'WRITE_SHAPE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'defaultOrder')
UNION ALL
-- A fields element with a path: in the default order of a plural identifying mutation behind a
-- routine returning a table, at the field: the order is the routine's result's, read by its own
-- columns, and such an element names none of them. The detail is the element's name. One naming a
-- method is SORT_KEY_METHOD's.
SELECT DISTINCT io.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN', fe.name_ref, 'occurrence-depth-defects'
  FROM graphitron_occurrence_input_order io
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
  JOIN sql_table ft
    ON ft.source_name = pr.routine_source_name AND ft.table_schema = pr.table_schema
   AND ft.table_name = pr.routine_name AND ft.table_type = 'FUNCTION'
  JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'defaultOrder'
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = da.graph_name AND oe.source_name = da.source_name
   AND oe.source_line = da.source_line AND oe.source_column = da.source_column
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = oe.graph_name AND fe.source_name = oe.source_name
   AND fe.application_line = oe.source_line AND fe.application_column = oe.source_column
 WHERE io.graph_name = ?1 AND io.declared_by = 'WRITE_SHAPE' AND oe.surface = 'FIELDS' AND fe.shape = 'PATH'

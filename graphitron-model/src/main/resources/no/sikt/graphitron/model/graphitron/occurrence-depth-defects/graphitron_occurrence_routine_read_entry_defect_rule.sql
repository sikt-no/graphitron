-- Routine read payload defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect, for a routine read on the query root whose result is an object, a payload
-- holding the keys its data field re-reads out of the routine's rows.
-- More than one field re-reading the result, at the root field: the read captures the keys of one,
-- and several are not generated yet. The detail is the number of fields.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_READ_SEVERAL_RE_READS_UNSUPPORTED' AS code,
       CAST((SELECT COUNT(*) FROM graphitron_occurrence c
           JOIN graphitron_occurrence_producer_lift k
             ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
          WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD') AS VARCHAR) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT' AND res.shape = 'OBJECT'
   AND (SELECT COUNT(*) FROM graphitron_occurrence c
           JOIN graphitron_occurrence_producer_lift k
             ON k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS'
          WHERE c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD') > 1
UNION ALL
-- A list of payloads, at the root field: the keys the routine's rows hold fill one payload, and how
-- they would be shared out over several is not generated yet.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_READ_PAYLOAD_IN_A_LIST', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT' AND res.shape = 'OBJECT'
   AND f.is_list
UNION ALL
-- A field of the payload that re-reads nothing, at that field: the payload holds the keys its data
-- field re-reads and nothing else, so a scalar, a nested object or an id beside it reads nothing
-- there. An errors field is FIELD_WITHOUT_FETCHER's.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_READ_RESULT_HOLDS_ONLY_KEYS', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  JOIN graphitron_occurrence c
    ON c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD'
  JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = cf.graph_name AND el.coordinate = cf.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT' AND res.shape = 'OBJECT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift k
                    WHERE k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.read = 'COLUMNS')
   -- A field whose path takes a second step re-reads along it, which the arm below refuses.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = c.graph_name AND s.coordinate = c.coordinate AND s.position = 1)
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field e
                    WHERE e.graph_name = cf.graph_name AND e.type_name = cf.type_name
                      AND e.field_name = cf.field_name)
UNION ALL
-- A field re-reading the result along a path of more than one step, at that field: the read captures
-- the keys of the table its first step reaches by name out of the routine's rows, and a re-read
-- walking on from there is not generated yet. The detail is the table the second step arrives at.
-- Decided by the path alone: such a field has no lift, its re-read finding no start on its first hop.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_READ_RE_READ_PATH_UNSUPPORTED', s.to_table, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphitron_occurrence_producer_result res ON res.graph_name = p.graph_name AND res.coordinate = p.coordinate
  JOIN graphitron_occurrence c
    ON c.graph_name = p.graph_name AND c.parent_coordinate = p.coordinate AND c.kind = 'FIELD'
  JOIN graphitron_join_path_step s
    ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate AND s.position = 1
  JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = cf.graph_name AND el.coordinate = cf.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'ROUTINE' AND p.start = 'ROOT' AND res.shape = 'OBJECT'

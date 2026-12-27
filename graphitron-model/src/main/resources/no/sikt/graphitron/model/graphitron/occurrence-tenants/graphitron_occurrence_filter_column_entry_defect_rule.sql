-- Filter column defect rule: a filter's argument or input field that names no column of its table, or of
-- a union's or interface's participants', the rows the occurrence-tenants stage writes into
-- graphitron_entry_defect. For example a filter's argument naming no column of its field's table gives
-- one COLUMN_UNRESOLVED row at the argument.
-- A filter's argument or input field that names no column, at the @field where one is written and at
-- the declaration otherwise: under a field whose rows a filter reads, so no @service or write, and
-- returning a table-bound type or a connection of one, or a @routine's result, which every leaf its
-- parameters do not take filters (graphitron_routine_result), it binds no column or node id,
-- nothing at or under it is taken, by its own @condition among the rest, and no step above it takes
-- it, an overriding condition or a call reading the object; so no predicate compares it and the value
-- a client sends goes nowhere.
-- Its leaves only: an input object is judged by its fields. One built into a class or record is judged
-- member by member. The detail is the spelling.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name) AS source_name,
       COALESCE(da.source_line, el.source_line) AS source_line,
       COALESCE(da.source_column, el.source_column) AS source_column,
       'COLUMN_UNRESOLVED' AS code, MIN(sl.spelling) AS detail, 'occurrence-tenants' AS stage
  FROM graphitron_occurrence o
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  -- Where a written @reference path lands, its join path says, the need's landing staying null.
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate AND jp.target_type = n.target_type
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_field ff ON ff.graph_name = fo.graph_name AND ff.coordinate = fo.element_coordinate
  -- The type the field's rows are of, unwrapped from a connection where it returns one.
  JOIN graphitron_field_target ft
    ON ft.graph_name = ff.graph_name AND ft.type_name = ff.type_name AND ft.field_name = ff.field_name
  LEFT JOIN graphitron_routine_result rr
    ON rr.graph_name = ff.graph_name AND rr.type_name = ff.type_name AND rr.field_name = ff.field_name
  JOIN graphitron_element_slot sl
    ON sl.graph_name = o.graph_name AND sl.coordinate = o.element_coordinate AND sl.position = 0
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   AND (rr.field_name IS NOT NULL
        OR EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence c
                    WHERE c.graph_name = o.graph_name AND c.parent_coordinate = o.coordinate)
   -- A routine reading rows is judged; one writing them, which returns no function's rows, is not.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
                      AND (p.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'UPSERT')
                           OR p.kind = 'ROUTINE' AND rr.field_name IS NULL))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                    WHERE b.graph_name = o.graph_name AND b.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   -- An id of a node a @construct builds is NODE_ID_CONSTRUCTED_UNSUPPORTED's, binding no column.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_constructed ct
                    WHERE ct.graph_name = o.graph_name AND ct.coordinate = o.coordinate)
   -- An overriding condition stands in for a filter's predicate, not for a lookup's join.
   AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                     WHERE ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_directive_application lk
                    WHERE lk.graph_name = o.graph_name AND lk.coordinate = o.element_coordinate
                      AND lk.directive_name = 'lookupKey'))
   -- A @lookupKey argument naming no column is judged here too, a lookup needing a column to drive its
   -- join; one that decodes a node id is the lookup's own node-id rules'.
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application lk
                    WHERE lk.graph_name = o.graph_name AND lk.coordinate = o.element_coordinate
                      AND lk.directive_name = 'lookupKey'
                      AND EXISTS (SELECT 1 FROM graphitron_directive_application ni
                                   WHERE ni.graph_name = lk.graph_name AND ni.coordinate = lk.coordinate
                                     AND ni.directive_name = 'nodeId'))
   -- Nothing takes it, a lookup aside, which needs the column as much as a filter does.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
                      AND t.taken_by <> 'LOOKUP_KEY'
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column)
UNION ALL
-- A filter on a union or an interface whose argument or input field names a column of one
-- participant's table and none of another's, at the @field where one is written and at the
-- declaration otherwise: the filter is compared on each participant's table, read off
-- graphitron_occurrence_column, which holds one row per landing, so on the table lacking it no
-- predicate compares the value and the participant cannot be filtered. The detail is the spelling.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'COLUMN_UNRESOLVED', MIN(sl.spelling), 'occurrence-tenants'
  FROM graphitron_occurrence o
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate AND jp.target_type = n.target_type
  -- The participant the need reaches, a table-bound type.
  JOIN graphitron_tabletype tt ON tt.graph_name = n.graph_name AND tt.type_name = n.target_type
  JOIN graphitron_element_slot sl
    ON sl.graph_name = o.graph_name AND sl.coordinate = o.element_coordinate AND sl.position = 0
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   -- Compared on some landing: a column of another participant's table.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate)
   -- And none on this one.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate
                      AND c.table_source_name = COALESCE(jp.target_source_name, n.landing_source_name)
                      AND c.table_schema = COALESCE(jp.target_schema, n.landing_schema)
                      AND c.table_name = COALESCE(jp.target_table, n.landing_table))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
                      AND p.kind IN ('SERVICE', 'ROUTINE', 'INSERT', 'UPDATE', 'DELETE', 'UPSERT'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   -- An id of a node a @construct builds is NODE_ID_CONSTRUCTED_UNSUPPORTED's, binding no column.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_constructed ct
                    WHERE ct.graph_name = o.graph_name AND ct.coordinate = o.coordinate)
   -- An overriding condition stands in for every participant's predicate.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate)
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column)
UNION ALL
-- A filter on a union or an interface whose argument or input field names a column of no
-- participant's table, at the @field where one is written and at the declaration otherwise: under a
-- field that selects the rows, nothing takes it and no participant's table has it, so no predicate
-- compares the value on any of them. The detail is the spelling.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'COLUMN_UNRESOLVED', MIN(sl.spelling), 'occurrence-tenants'
  FROM graphitron_occurrence o
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate AND jp.target_type = n.target_type
  -- The participant the need reaches, a table-bound type.
  JOIN graphitron_tabletype tt ON tt.graph_name = n.graph_name AND tt.type_name = n.target_type
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_field ff ON ff.graph_name = fo.graph_name AND ff.coordinate = fo.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = ff.graph_name AND ft.type_name = ff.type_name AND ft.field_name = ff.field_name
  JOIN graphitron_element_slot sl
    ON sl.graph_name = o.graph_name AND sl.coordinate = o.element_coordinate AND sl.position = 0
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   -- The field's rows are a union's or an interface's, each participant's table, a field returning one
   -- table-bound type being the filter arm's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ftt
                    WHERE ftt.graph_name = ft.graph_name AND ftt.type_name = ft.target_type_name)
   -- A field that selects the rows, so a filter reads them: a node fetcher looks up the ids it is
   -- handed, and its other arguments are no filter.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                WHERE p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate AND p.kind = 'SELECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence c
                    WHERE c.graph_name = o.graph_name AND c.parent_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                    WHERE b.graph_name = o.graph_name AND b.coordinate = o.coordinate)
   -- A column of no participant's table.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate)
   -- Nothing takes it, itself or a step above it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column)

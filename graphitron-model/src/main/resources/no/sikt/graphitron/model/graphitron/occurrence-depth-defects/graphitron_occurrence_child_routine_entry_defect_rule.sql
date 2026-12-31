-- Child routine defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for a field below the root whose path calls a @routine: a filter on one read
-- inside its parent's query, and a parameter filled along a path no call reads. For example
-- Actor.films(minLength:, title:) over films_for_actor, whose argMapping takes minLength alone, gives
-- one ROUTINE_INLINE_FILTER_UNSUPPORTED row at title.
--
-- A column or node id the field's filter compares, at the argument or input field. A field read in a
-- query of its own, with @splitQuery or as a connection, is a producer and filters the routine's rows;
-- one read inside its parent's query calls the routine and nothing more.
SELECT DISTINCT i.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_INLINE_FILTER_UNSUPPORTED' AS code, CAST(NULL AS VARCHAR) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_join_path_step_routine r
  JOIN graphitron_occurrence a
    ON a.graph_name = r.graph_name AND a.parent_coordinate = r.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_occurrence i ON i.graph_name = a.graph_name AND i.argument_coordinate = a.coordinate
  JOIN graphitron_occurrence_filter_term ft ON ft.graph_name = i.graph_name AND ft.coordinate = i.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = i.graph_name AND el.coordinate = i.element_coordinate
 WHERE r.graph_name = ?1
   -- A @lookupKey argument's keys are no filter, and ROUTINE_LOOKUP_DEFERRED refuses the lookup.
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application lk
                    WHERE lk.graph_name = a.graph_name AND lk.coordinate = a.element_coordinate
                      AND lk.directive_name = 'lookupKey')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = r.graph_name AND p.coordinate = r.coordinate)
UNION ALL
-- A @condition on such a field, or on an argument or input field of it, at the element carrying it. An
-- element whose column the filter compares as well is one row, the arm above's site and code being this
-- one's.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_INLINE_FILTER_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_condition c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE c.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_routine r
                WHERE r.graph_name = o.graph_name AND r.coordinate = COALESCE(o.field_coordinate, o.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_filter_term ft
                    WHERE ft.graph_name = o.graph_name AND ft.coordinate = o.coordinate)
   -- A slot a parameter takes is a conflict of its own, in whichever query the field is read.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_parameter_argument b
                    WHERE b.graph_name = o.graph_name AND b.argument_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = COALESCE(o.field_coordinate, o.coordinate))
UNION ALL
-- A list's first on such a field, at the argument: it limits a query of the field's own, and the
-- parent's holds every parent's rows.
SELECT DISTINCT a.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_INLINE_FILTER_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_routine r
  JOIN graphitron_occurrence a
    ON a.graph_name = r.graph_name AND a.parent_coordinate = r.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_occurrence_taken t
    ON t.graph_name = a.graph_name AND t.coordinate = a.coordinate AND t.taken_by = 'PAGE'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = a.graph_name AND el.coordinate = a.element_coordinate
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = r.graph_name AND p.coordinate = r.coordinate)
UNION ALL
-- A parameter of a child field's routine filled along a path through a list, at the @routine: an array
-- read through a list above the path's last step, where the call copies the list the path ends on and
-- no other, or one value read through any list, which delivers several. In a query of its own or not,
-- the call being the same. A list of node ids is ROUTINE_STEP_NODE_ID_UNSUPPORTED's. The detail is the
-- first such parameter by name.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       CASE WHEN sp.delivery = 'MANY' THEN 'ROUTINE_ARGUMENT_PATH_UNSUPPORTED' ELSE 'PARAMETER_MISMATCH' END,
       MIN(sp.jooq_name), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_parameter_argument b
  JOIN graphitron_join_path_step_routine r
    ON r.graph_name = b.graph_name AND r.coordinate = b.coordinate AND r.target_type = b.target_type
   AND r.position = b.position
  JOIN sql_routine_parameter sp
    ON sp.source_name = r.routine_source_name AND sp.table_schema = r.table_schema
   AND sp.routine_name = r.routine_name AND sp.position = b.parameter_position
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'routine'
 WHERE b.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                WHERE st.graph_name = b.graph_name AND st.coordinate = b.argument_coordinate AND st.is_list
                  AND (sp.delivery <> 'MANY' OR st.step_coordinate <> b.argument_coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_step_parameter n
                    WHERE n.graph_name = b.graph_name AND n.coordinate = b.argument_coordinate)
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column,
          CASE WHEN sp.delivery = 'MANY' THEN 'ROUTINE_ARGUMENT_PATH_UNSUPPORTED' ELSE 'PARAMETER_MISMATCH' END

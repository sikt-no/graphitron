-- Child routine call defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for the call a field below the root makes as a step of its path: a parameter
-- given what it does not take, a name no parameter has, an argument spent on the call and asked to
-- filter as well, a routine's own rows read under what code handed over, an enum value of no constant, and keys on a
-- routine's rows. For example
-- Actor.films(minLength: String) over films_for_actor, whose p_min_length is an integer, gives one
-- PARAMETER_MISMATCH row at the @routine. The root's twins are the occurrence-producers stage's, which
-- reads a producer's call; a step has none.
--
-- A parameter an argument or input field fills, at the @routine, the detail the first by name:
-- an input object, a map where the function takes one value, one value where it takes an array, or a
-- value that arrives as another class than the parameter's, as graphitron_type_arrival states the
-- classes. A path through a list is the filter rule's beside this, a node id the node
-- id slots'.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, x.code, MIN(x.jooq_name) AS detail,
       'occurrence-depth-defects' AS stage
  FROM (SELECT da.graph_name, da.source_name, da.source_line, da.source_column, sp.jooq_name,
               CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'PARAMETER_MISMATCH'
                    WHEN sp.delivery = 'MANY' AND NOT it.is_list THEN 'PARAMETER_MISMATCH'
                    WHEN EXISTS (SELECT 1 FROM graphitron_type_arrival k
                                  WHERE k.graph_name = it.graph_name AND k.type_name = it.type_name
                                    AND k.arrival_kind <> 'UNTYPED')
                     AND NOT EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                                      WHERE ar.graph_name = it.graph_name AND ar.type_name = it.type_name
                                        AND (ar.arrival_class = sp.element_class
                                             OR (ar.arrival_kind = 'ANY_NON_JDK' AND POSITION('.' IN sp.element_class) > 0
                                                 AND LEFT(sp.element_class, 5) <> 'java.')))
                    THEN 'PARAMETER_MISMATCH' END AS code
          FROM graphitron_join_path_step_parameter_argument b
          JOIN graphitron_join_path_step_routine r
            ON r.graph_name = b.graph_name AND r.coordinate = b.coordinate AND r.target_type = b.target_type
           AND r.position = b.position
          JOIN sql_routine_parameter sp
            ON sp.source_name = r.routine_source_name AND sp.table_schema = r.table_schema
           AND sp.routine_name = r.routine_name AND sp.position = b.parameter_position
          JOIN graphitron_occurrence_input_type it
            ON it.graph_name = b.graph_name AND it.coordinate = b.argument_coordinate
          JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
          JOIN graphitron_directive_application_authored da
            ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'routine'
         WHERE b.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                            WHERE st.graph_name = b.graph_name AND st.coordinate = b.argument_coordinate AND st.is_list
                              AND (sp.delivery <> 'MANY' OR st.step_coordinate <> b.argument_coordinate))
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_step_parameter n
                            WHERE n.graph_name = b.graph_name AND n.coordinate = b.argument_coordinate)) x
 WHERE x.code IS NOT NULL
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column, x.code
UNION ALL
-- A parameter a column of the row the step departs fills, of another class than the parameter's, at
-- the @routine: the call passes the column itself, so the two are one class or it does not compile.
-- The detail is the first such parameter by name.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'PARAMETER_MISMATCH', MIN(sp.jooq_name), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_parameter_column b
  JOIN graphitron_join_path_step_routine r
    ON r.graph_name = b.graph_name AND r.coordinate = b.coordinate AND r.target_type = b.target_type
   AND r.position = b.position
  JOIN sql_routine_parameter sp
    ON sp.source_name = r.routine_source_name AND sp.table_schema = r.table_schema
   AND sp.routine_name = r.routine_name AND sp.position = b.parameter_position
  JOIN sql_column c
    ON c.source_name = b.from_source_name AND c.table_schema = b.from_schema
   AND c.table_name = b.from_table AND c.column_name = b.from_column
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'routine'
 WHERE b.graph_name = ?1 AND c.binding_type <> sp.binding_type
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- An argument or input field a parameter takes, carrying @field or @condition, at the @routine: the
-- call spends the value, so the filter the directive asks for is never applied. The detail is the
-- first such parameter by name.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'ROUTINE_BOUND_INPUT_FILTERED', MIN(p.parameter_name), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_parameter_argument b
  JOIN graphitron_join_path_step_parameter p
    ON p.graph_name = b.graph_name AND p.coordinate = b.coordinate AND p.target_type = b.target_type
   AND p.position = b.position AND p.parameter_position = b.parameter_position
  JOIN graphitron_occurrence i ON i.graph_name = b.graph_name AND i.coordinate = b.argument_coordinate
  JOIN graphitron_directive_application d
    ON d.graph_name = i.graph_name AND d.coordinate = i.element_coordinate
   AND d.directive_name IN ('field', 'condition')
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'routine'
 WHERE b.graph_name = ?1
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A name on the @routine's argMapping that no parameter of the routine carries, at the mapping, as a
-- root's is judged. Silent where the generated method was compiled without parameter names, and on a
-- field with several @routine, which MULTIPLE_ROUTINE_NODES refuses. The detail is the first such name.
SELECT pe.graph_name, pe.source_name, pe.source_line, pe.source_column,
       'ARGMAPPING_PARAMETER_UNKNOWN', MIN(pe.target_name), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_routine r
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_argmapping_site site
    ON site.graph_name = o.graph_name AND site.coordinate = o.element_coordinate
   AND site.directive_name = 'routine' AND site.ordinal = 0
  JOIN graphitron_ast_argmapping_pair_entry pe
    ON pe.graph_name = site.graph_name AND pe.source_name = site.source_name
   AND pe.source_line = site.source_line AND pe.source_column = site.source_column
 WHERE r.graph_name = ?1 AND pe.target_kind = 'NAME'
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application d2
                    WHERE d2.graph_name = o.graph_name AND d2.coordinate = o.element_coordinate
                      AND d2.directive_name = 'routine' AND d2.ordinal > 0)
   AND NOT EXISTS (SELECT 1 FROM sql_routine_parameter rp
                    WHERE rp.source_name = r.routine_source_name AND rp.table_schema = r.table_schema
                      AND rp.routine_name = r.routine_name
                      AND (rp.jooq_name = pe.target_name OR REGEXP_LIKE(rp.jooq_name, '^arg[0-9]+$')))
 GROUP BY pe.graph_name, pe.source_name, pe.source_line, pe.source_column
UNION ALL
-- A @routine whose own rows a field returns, as a type with no @table, under what code handed over: an
-- object, or a table's record a @service, an @externalField or an object's member handed over, or a
-- type nested in such a record. At the field. A read of a table past the routine is a query of its own
-- keyed on the handed record, and generated; the routine's own rows are not read under one yet, and
-- the field reads as a member of what was handed. Not where a write hands the parent back, whose
-- payload field returning no table's rows is WRITE_RESULT_HOLDS_ONLY_KEYS. Under an object whose class
-- has a member the field reads, a field returning a @table type is refused too: its rows are the
-- member's, by their keys, and nothing would call the routine. One no member answers is
-- NO_KEY_FROM_PARENT's alone. Judged per place the type is reached at. The detail is the type the field is on.
SELECT DISTINCT da.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_STEP_UNDER_OBJECT_UNSUPPORTED', f.type_name, 'occurrence-depth-defects'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name AND tt.kind = 'OBJECT'
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_source s ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = da.graph_name AND el.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'routine'
   AND (NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                     WHERE b.graph_name = tt.graph_name AND b.type_name = tt.type_name)
        OR s.kind = 'OBJECT'
           AND (EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                         WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate)
                OR EXISTS (SELECT 1 FROM graphitron_result_class rc
                             JOIN code_classpath_class gc
                               ON gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                              AND gc.class_name = rc.class_name
                             JOIN code_read_slot cs
                               ON cs.source_name = gc.source_name AND cs.class_name = gc.class_name
                              AND cs.slot_name = f.bound_name
                            WHERE rc.graph_name = f.graph_name AND rc.type_name = f.type_name)))
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
   AND (s.kind = 'OBJECT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate
                      AND st.basis = 'HANDED'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                      AND pp.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE'))
UNION ALL
-- A GraphQL enum value a parameter of the call takes as a constant of a Java enum that declares none
-- of its name, at the field, as occurrence-producers judges a root's: Enum.valueOf throws when a client
-- sends it. Judged only where the graph read the enum's class. The detail is the first such value, by
-- coordinate.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'ENUM_CONSTANT_MISSING', MIN(v.coordinate), 'occurrence-depth-defects'
  FROM graphitron_occurrence_binding_step_parameter bs
  JOIN graphitron_occurrence_binding_extraction e
    ON e.graph_name = bs.graph_name AND e.coordinate = bs.coordinate AND e.bound = bs.bound AND e.kind = bs.kind
   AND e.extraction = 'ENUM_VALUE_OF'
  JOIN graphitron_join_path_step_routine r
    ON r.graph_name = bs.graph_name AND r.coordinate = bs.step_coordinate AND r.target_type = bs.target_type
   AND r.position = bs.position
  JOIN sql_routine_parameter sp
    ON sp.source_name = r.routine_source_name AND sp.table_schema = r.table_schema
   AND sp.routine_name = r.routine_name AND sp.position = bs.parameter_position
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = bs.graph_name AND it.coordinate = bs.coordinate AND it.type_kind = 'ENUM'
  JOIN graphitron_enum_value v ON v.graph_name = it.graph_name AND v.type_name = it.type_name
  JOIN graphitron_occurrence o ON o.graph_name = bs.graph_name AND o.coordinate = bs.step_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE bs.graph_name = ?1
   AND EXISTS (SELECT 1 FROM code_classpath_class g
                 JOIN code_enum_constant k0 ON k0.source_name = g.source_name AND k0.class_name = g.class_name
                WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                  AND g.class_name = sp.element_class
                  AND NOT EXISTS (SELECT 1 FROM code_enum_constant k
                                   WHERE k.source_name = g.source_name AND k.class_name = g.class_name
                                     AND k.constant_name = v.runtime_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A @lookupKey argument on a field whose path steps through a routine, at the field: the lookup over a
-- routine's rows is not generated yet, inside the parent's query or in one of the field's own, as under
-- a record code handed over or once per tenant. Where the field claims the lookup, with @splitQuery or
-- behind a voucher, the directives' claims refuse it.
SELECT DISTINCT r.graph_name, el.source_name, el.source_line, el.source_column,
       'ROUTINE_LOOKUP_DEFERRED', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_join_path_step_routine r
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_occurrence a
    ON a.graph_name = r.graph_name AND a.parent_coordinate = r.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_directive_application d
    ON d.graph_name = a.graph_name AND d.coordinate = a.element_coordinate AND d.directive_name = 'lookupKey'
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim c
                    WHERE c.graph_name = o.graph_name AND c.coordinate = o.element_coordinate
                      AND c.kind = 'LOOKUP')

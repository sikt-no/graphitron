-- Generated scalar defect rule: where a generated scalar's value cannot be bound, whole rather than as a
-- component, through a list, or at a call not generated yet, the rows the occurrence-tenants stage writes
-- into graphitron_entry_defect. For example a generated scalar's argument read through a list gives one
-- GENERATED_SCALAR_LIST_UNSUPPORTED row at its declaration.
-- A generated scalar's value reaches a call only as a component an argMapping names, which the call
-- decodes and checks: an argument or input field of one bound any other way, at its declaration. The
-- detail is the kind of binder, the first where several bind it.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column, 'GENERATED_SCALAR_BOUND_WHOLE' AS code,
       MIN(w.binder) AS detail, 'occurrence-tenants' AS stage
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_input_type it ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
  JOIN graphitron_scalar_class sc
    ON sc.graph_name = it.graph_name AND sc.type_name = it.type_name AND sc.source = 'GENERATED'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  -- What binds the occurrence other than a call parameter handed one of its components, by the
  -- kind of binder: whatever else takes it (graphitron_occurrence_taken), a call parameter whose fill
  -- came from no pair landing on a component, a routine's pair landing on it whole, or a parameter, a
  -- member or a condition taking an input object above it whole.
  JOIN (SELECT t.graph_name, t.coordinate, t.taken_by
          FROM graphitron_occurrence_taken t
         WHERE t.graph_name = ?1 AND t.taken_by <> 'PARAMETER'
        UNION ALL
        SELECT bp.graph_name, bp.coordinate, 'PARAMETER'
          FROM graphitron_occurrence_binding_parameter bp
         WHERE bp.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_pair pp
                             JOIN graphitron_argmapping_landing_occurrence l
                               ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
                              AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal
                              AND l.owner = pp.owner AND l.target_kind = pp.target_kind
                              AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
                              AND l.receives = 'COMPONENT'
                            WHERE pp.graph_name = bp.graph_name AND pp.coordinate = bp.call_coordinate
                              AND pp.call = bp.call AND pp.position = bp.position
                              AND l.landing_coordinate = bp.coordinate)
        UNION ALL
        SELECT l.graph_name, l.landing_coordinate, 'PARAMETER'
          FROM graphitron_argmapping_landing_occurrence l
         WHERE l.graph_name = ?1 AND l.directive_name = 'routine' AND l.receives <> 'COMPONENT'
        UNION ALL
        SELECT s.graph_name, s.coordinate, t.taken_by
          FROM graphitron_occurrence_argument_step s
          JOIN graphitron_occurrence_taken t
            ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
           AND t.taken_by IN ('PARAMETER', 'MEMBER', 'CONDITION')
         WHERE s.graph_name = ?1 AND s.step_coordinate <> s.coordinate)
       w (graph_name, coordinate, binder)
    ON w.graph_name = o.graph_name AND w.coordinate = o.coordinate
 WHERE o.graph_name = ?1
   -- Judged only where neither read through a list nor taken at a deferred site
   -- (graphitron_argmapping_landing_deferral), each of which is its own deferral and wins over it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.is_list)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                     JOIN graphitron_argmapping_landing_deferral d
                       ON d.graph_name = l.graph_name AND d.coordinate = l.coordinate
                      AND d.directive_name = l.directive_name AND d.ordinal = l.ordinal AND d.owner = l.owner
                      AND d.target_kind = l.target_kind AND d.target_name = l.target_name
                      AND d.call_coordinate = l.call_coordinate
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- An argument or input field of a generated scalar read through a list, its own or an input
-- object's above it, at its declaration: each element would be decoded and checked on its own,
-- which is not supported yet. The detail is the scalar.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column, 'GENERATED_SCALAR_LIST_UNSUPPORTED',
       MIN(it.type_name), 'occurrence-tenants'
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_input_type it ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
  JOIN graphitron_scalar_class sc
    ON sc.graph_name = it.graph_name AND sc.type_name = it.type_name AND sc.source = 'GENERATED'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.is_list)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A generated scalar's component bound at a call the store does not emit yet, at the argMapping
-- string: a @condition's, or a child @routine step's. The detail is the
-- directive.
SELECT pr.graph_name, pr.source_name, pr.source_line, pr.source_column, 'GENERATED_SCALAR_SITE_UNSUPPORTED',
       MIN(d.directive_name), 'occurrence-tenants'
  FROM graphitron_argmapping_landing_deferral d
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = d.graph_name AND pr.coordinate = d.coordinate
   AND pr.directive_name = d.directive_name AND pr.ordinal = d.ordinal AND pr.owner = d.owner
   AND pr.target_kind = d.target_kind AND pr.target_name = d.target_name
 WHERE d.graph_name = ?1
 GROUP BY pr.graph_name, pr.source_name, pr.source_line, pr.source_column

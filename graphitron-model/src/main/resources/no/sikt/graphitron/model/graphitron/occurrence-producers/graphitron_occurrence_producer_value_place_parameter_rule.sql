-- The call parameters a value that is no node id may land on, and the class arriving at each: the
-- class a parameter takes one value as and whether it takes many, as its method states it for a
-- service's parameter and as the catalog does for a root routine's, beside the class of the generated
-- scalar's component the parameter's pair names past it. A node id has no place here, and neither has
-- a service's array parameter, whose element the code family does not state yet, nor an input object
-- filling a routine's parameter, which takes none.
-- The stage's PARAMETER rows of graphitron_occurrence_value_place: the places a service's or a root
-- routine's call, ?2, states, whose @condition places the occurrence-builds stage writes from a file
-- of its own.
SELECT cp.graph_name,
       cp.landing_coordinate AS coordinate,
       'PARAMETER' AS kind,
       cp.call_kind AS stated_by,
       cp.coordinate AS call_coordinate,
       cp.call,
       cp.position,
       CAST(NULL AS VARCHAR) AS bound,
       COALESCE(mp.element_class, mp.erased_class, mp.parameter_type) AS element_class,
       COALESCE(mp.delivery, '') = 'MANY' AS takes_many,
       -- One pair fills a parameter; two are the parameter's own defect, and the class is then either.
       (SELECT MAX(gc.java_class)
          FROM graphitron_occurrence_call_parameter_pair pp
          JOIN graphitron_argmapping_landing l
            ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
           AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
           AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
           AND l.call_coordinate = pp.coordinate
          JOIN graphitron_generated_scalar_component gc
            ON gc.kind = l.component_kind AND gc.component = l.trailing_name
         WHERE pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
           AND pp.position = cp.position) AS component_class
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = cp.position
  JOIN graphitron_occurrence lo ON lo.graph_name = cp.graph_name AND lo.coordinate = cp.landing_coordinate
  JOIN graphitron_occurrence_input_type it ON it.graph_name = lo.graph_name AND it.coordinate = lo.coordinate
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'SERVICE' AND cp.call_kind = ?2
   AND cp.fill = 'ARGUMENT' AND mp.parameter_type NOT LIKE '%[]'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                      AND x.kind = 'NODE_ID')
UNION ALL
SELECT cp.graph_name,
       cp.landing_coordinate,
       'PARAMETER',
       cp.call_kind,
       cp.coordinate,
       cp.call,
       cp.position,
       CAST(NULL AS VARCHAR),
       sp.element_class,
       sp.delivery = 'MANY',
       (SELECT MAX(gc.java_class)
          FROM graphitron_occurrence_call_parameter_pair pp
          JOIN graphitron_argmapping_landing l
            ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
           AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
           AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
           AND l.call_coordinate = pp.coordinate
          JOIN graphitron_generated_scalar_component gc
            ON gc.kind = l.component_kind AND gc.component = l.trailing_name
         WHERE pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
           AND pp.position = cp.position)
  FROM graphitron_occurrence_call_parameter cp
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = cp.graph_name AND pr.coordinate = cp.coordinate
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name AND sp.position = cp.position
  JOIN graphitron_occurrence lo ON lo.graph_name = cp.graph_name AND lo.coordinate = cp.landing_coordinate
  JOIN graphitron_occurrence_input_type it ON it.graph_name = lo.graph_name AND it.coordinate = lo.coordinate
 -- A routine takes no input object, whatever its parameter's class: the routine rule's own arm.
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.call_kind = ?2
   AND cp.fill = 'ARGUMENT' AND it.type_kind <> 'INPUT_OBJECT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                      AND x.kind = 'NODE_ID')

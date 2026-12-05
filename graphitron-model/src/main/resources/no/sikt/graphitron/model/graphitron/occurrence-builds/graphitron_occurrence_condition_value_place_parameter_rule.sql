-- The call parameters a value that is no node id may land on, and the class arriving at each: the
-- class a parameter takes one value as and whether it takes many, as its method states it for a
-- @condition's parameter, beside the class of the generated scalar's component the parameter's pair
-- names past it. A node id has no place here, and neither has an array parameter, whose element the
-- code family does not state yet.
-- The stage's PARAMETER rows of graphitron_occurrence_value_place: the places a @condition's call
-- states, its CONDITION rows, whose service and root routine places the occurrence-producers stage
-- writes from a file of its own.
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
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'CONDITION'
   AND cp.fill = 'ARGUMENT' AND mp.parameter_type NOT LIKE '%[]'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                      AND x.kind = 'NODE_ID')

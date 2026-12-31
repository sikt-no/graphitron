-- The call parameters a value that is no node id may land on, and the class arriving at each: the
-- class a parameter takes one value as, whether it takes many and in what, as the call's declared parameter
-- states it, beside the class of the generated scalar's component the parameter's pair names past it.
-- A node id has no place here, and neither has a parameter whose declaration does not state the
-- element it takes, a service's array parameter, nor an input object filling a parameter that takes
-- none, a routine's.
-- The stage's PARAMETER rows of graphitron_occurrence_value_place: the places a service's or a root
-- routine's call, ?2, states, whose @condition places the occurrence-builds stage writes from a file
-- of its own.
SELECT cp.graph_name,
       cp.coordinate AS coordinate,
       'PARAMETER' AS kind,
       cp.call_kind AS stated_by,
       cp.call_coordinate AS call_coordinate,
       cp.call,
       cp.position,
       CAST(NULL AS VARCHAR) AS bound,
       dc.element_class,
       d.takes_many,
       -- What it gathers its values in, as the declaration states it once.
       d.container,
       -- One pair fills a parameter; two are the parameter's own defect, and the class is then either.
       (SELECT MAX(gc.java_class)
          FROM graphitron_occurrence_call_parameter_pair pp
          JOIN graphitron_argmapping_landing_occurrence l
            ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
           AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
           AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
           AND l.call_coordinate = pp.coordinate
          JOIN graphitron_generated_scalar_component gc
            ON gc.kind = l.component_kind AND gc.component = l.trailing_name
         WHERE pp.graph_name = cp.graph_name AND pp.coordinate = cp.call_coordinate AND pp.call = cp.call
           AND pp.position = cp.position) AS component_class
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = cp.graph_name AND d.coordinate = cp.call_coordinate AND d.call = cp.call
   AND d.position = cp.position
  JOIN graphitron_occurrence_call_declared_parameter_class dc
    ON dc.graph_name = d.graph_name AND dc.coordinate = d.coordinate AND dc.call = d.call
   AND dc.position = d.position
  JOIN graphitron_occurrence lo ON lo.graph_name = cp.graph_name AND lo.coordinate = cp.coordinate
  JOIN graphitron_occurrence_input_type it ON it.graph_name = lo.graph_name AND it.coordinate = lo.coordinate
 WHERE cp.graph_name = ?1 AND cp.call_kind = ?2
   AND dc.element_stated
   AND (d.takes_input_object OR it.type_kind <> 'INPUT_OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                      AND x.kind = 'NODE_ID')

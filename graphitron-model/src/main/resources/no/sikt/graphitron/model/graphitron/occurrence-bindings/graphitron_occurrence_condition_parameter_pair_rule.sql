-- The written argMapping pair a @condition call's fill came from: an ARGUMENT fill whose binding's
-- argument is the pair's landing under the call's occurrence, the pair of the @condition that wrote
-- the call, joined by the key the call carries. A fill a name or a type inferred has none. The occurrence-producers stage
-- writes its own calls' pairs from a rule file of its own.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.position,
       l.coordinate AS pair_coordinate,
       l.directive_name,
       l.ordinal,
       l.owner,
       l.target_kind,
       l.target_name
  FROM graphitron_occurrence_call_parameter c
  -- The parameter as the call declares it, whose name the pair binds.
  JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = c.graph_name AND d.coordinate = c.coordinate AND d.call = c.call
   AND d.position = c.position
  -- The argument the fill's binding takes.
  JOIN graphitron_occurrence_binding_parameter b
    ON b.graph_name = c.graph_name AND b.call_coordinate = c.coordinate AND b.call = c.call
   AND b.position = c.position
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = c.graph_name AND oc.coordinate = c.coordinate AND oc.call = c.call
  JOIN graphitron_argmapping_landing_occurrence l
    ON l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.owner = oc.application_owner
   AND l.target_kind = 'NAME' AND l.target_name = d.parameter_name AND l.call_coordinate = c.coordinate
   AND l.landing_coordinate = b.coordinate
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION'

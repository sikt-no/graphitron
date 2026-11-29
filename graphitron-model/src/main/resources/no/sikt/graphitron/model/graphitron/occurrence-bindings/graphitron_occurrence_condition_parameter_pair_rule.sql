-- The written argMapping pair a @condition call's fill came from: an ARGUMENT fill this reading wrote
-- whose landing is the pair's under the call's occurrence, the pair of the @condition that wrote the
-- call. A fill a name or a type inferred has none. The occurrence-producers stage writes its own
-- calls' pairs from the view graphitron_occurrence_call_parameter_pair_rule.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.position,
       l.coordinate AS pair_coordinate,
       l.directive_name,
       l.ordinal,
       l.owner,
       l.target_kind,
       l.target_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter c
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = c.graph_name AND l.call_coordinate = c.coordinate
   AND l.landing_coordinate = c.landing_coordinate AND l.target_name = c.parameter_name AND l.target_kind = 'NAME'
   AND l.directive_name = 'condition' AND l.owner = 'condition'
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND c.fill = 'ARGUMENT' AND c.touched_at = ?2

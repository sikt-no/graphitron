-- The written argMapping pair a service's or root routine's call of the kind ?3 filled a parameter
-- from: an ARGUMENT fill this reading wrote whose landing is the pair's under the call's occurrence,
-- the pair of the directive that wrote the call. A fill a name or a type inferred has none.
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
   AND ((c.call_kind = 'SERVICE' AND l.directive_name = 'service' AND l.owner = 'service')
        -- A root routine's pairs are those of the application its call came from.
        OR (c.call_kind = 'ROUTINE' AND l.directive_name = 'routine' AND l.owner = 'argMapping'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_call oc
                         WHERE oc.graph_name = c.graph_name AND oc.coordinate = c.coordinate
                           AND oc.call = c.call AND oc.application_ordinal = l.ordinal)))
 WHERE c.graph_name = ?1 AND c.call_kind = ?3 AND c.fill = 'ARGUMENT' AND c.touched_at = ?2

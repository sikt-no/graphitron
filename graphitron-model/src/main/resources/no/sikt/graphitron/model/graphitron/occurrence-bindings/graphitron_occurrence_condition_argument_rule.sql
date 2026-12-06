-- Condition argument rule: the CONDITION rows the occurrence-bindings stage writes into
-- graphitron_occurrence_call_argument, once the condition candidates say which occurrences make a
-- condition call. The elements a condition sees: a field's arguments, or the argument or input field
-- it is on. A connection's paging arguments, which the connection mints for the page rather than the
-- author for the condition, are none of them, as the tenant rule leaves them out. An element is
-- landed where a pair of the condition's argMapping lands on it or inside it, and the element a
-- condition is on is landed by any pair. DISTINCT, an occurrence having several candidates.
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, a.coordinate AS argument_coordinate,
       EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                 JOIN graphitron_occurrence lo
                   ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                WHERE l.graph_name = c.graph_name AND l.coordinate = c.application_coordinate
                  AND l.directive_name = c.application_directive AND l.ordinal = c.application_ordinal
                  AND l.owner = c.application_owner AND l.call_coordinate = c.coordinate
                  AND (lo.argument_coordinate = a.coordinate OR lo.coordinate = a.coordinate)) AS landed
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  JOIN graphitron_occurrence a
    ON a.graph_name = o.graph_name AND a.parent_coordinate = o.coordinate AND a.kind = 'FIELD_ARGUMENT'
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND o.kind = 'FIELD'
   AND NOT (a.name IN ('first', 'last', 'after', 'before')
            AND EXISTS (SELECT 1 FROM graphitron_field f
                          JOIN graphitron_connection_carrier cc
                            ON cc.graph_name = f.graph_name AND cc.type_name = f.type_name
                           AND cc.field_name = f.field_name
                         WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate))
UNION
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, o.coordinate,
       EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                 JOIN graphitron_occurrence lo
                   ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                WHERE l.graph_name = c.graph_name AND l.coordinate = c.application_coordinate
                  AND l.directive_name = c.application_directive AND l.ordinal = c.application_ordinal
                  AND l.owner = c.application_owner AND l.call_coordinate = c.coordinate)
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')

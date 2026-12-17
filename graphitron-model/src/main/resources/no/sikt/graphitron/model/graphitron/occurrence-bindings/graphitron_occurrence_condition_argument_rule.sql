-- Condition argument rule: the CONDITION rows the occurrence-bindings stage writes into
-- graphitron_occurrence_call_argument, once the condition candidates say which occurrences make a
-- condition call. The elements a condition sees: a field's arguments, or the argument or input field
-- it is on. A connection's paging arguments, which the connection mints for the page rather than the
-- author for the condition, are none of them, as the tenant rule leaves them out. DISTINCT, an
-- occurrence having several candidates.
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, a.coordinate AS argument_coordinate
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
SELECT DISTINCT c.graph_name, c.coordinate, c.call_kind, o.coordinate
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')

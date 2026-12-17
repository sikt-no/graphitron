-- Producer call argument rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_argument for the write or root routine calls of the kind ?2, once those
-- calls are stated: each argument of the call's field.
SELECT c.graph_name, c.coordinate, c.call_kind, a.coordinate AS argument_coordinate
  FROM graphitron_occurrence_call c
  JOIN graphitron_occurrence a
    ON a.graph_name = c.graph_name AND a.parent_coordinate = c.coordinate AND a.kind = 'FIELD_ARGUMENT'
 WHERE c.graph_name = ?1 AND c.call_kind = ?2

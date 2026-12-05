-- Where each parameter of a service's or a root routine's call, ?3, of the kind ?2 takes its value:
-- the stage's value slots of that kind and call kind, written ahead of it, with the parameter their
-- place names.
SELECT pl.graph_name,
       pl.call_coordinate,
       pl.call,
       pl.position,
       vs.coordinate,
       vs.kind,
       vs.stated_by
  FROM graphitron_occurrence_value_slot vs
  JOIN graphitron_occurrence_value_place pl
    ON pl.graph_name = vs.graph_name AND pl.coordinate = vs.coordinate AND pl.slot = vs.slot
 WHERE vs.graph_name = ?1 AND vs.kind = ?2 AND vs.stated_by = ?3

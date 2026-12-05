-- Where each member of a class a @condition's call builds, of the kind ?2, takes its
-- value: the stage's CONDITION value slots of that kind, written ahead of it, with the member their
-- place names.
SELECT pl.graph_name,
       pl.coordinate,
       pl.bound,
       vs.kind,
       vs.stated_by
  FROM graphitron_occurrence_value_slot vs
  JOIN graphitron_occurrence_value_place pl
    ON pl.graph_name = vs.graph_name AND pl.coordinate = vs.coordinate AND pl.slot = vs.slot
 WHERE vs.graph_name = ?1 AND vs.kind = ?2 AND vs.stated_by = 'CONDITION'

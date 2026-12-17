-- The values off a service's object whose null makes a field under a @construct absent: each value
-- filling one of the field's slots, its nesting occurrence's parent a service's object, so the
-- construct's fetcher, which no query runs ahead of, decides the field's absence at run time from
-- the same mode rule as a column field's. A field with no value fill takes no part here.
SELECT v.graph_name, v.coordinate, v.position, n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_slot_fill v
  JOIN graphitron_occurrence m ON m.graph_name = v.graph_name AND m.coordinate = v.coordinate
  JOIN graphitron_occurrence_nesting n ON n.graph_name = m.graph_name AND n.coordinate = m.parent_coordinate
 WHERE v.graph_name = ?1 AND (v.kind = 'VALUE' AND m.kind = 'FIELD')

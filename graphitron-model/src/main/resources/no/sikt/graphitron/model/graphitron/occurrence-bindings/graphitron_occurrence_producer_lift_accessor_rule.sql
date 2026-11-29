-- The member an ACCESSOR lift reads through: its one candidate, under the lift the depth wrote first.
SELECT c.graph_name,
       c.coordinate,
       l.read,
       c.slot_source_name,
       c.slot_class_name,
       c.slot_method_name,
       c.slot_descriptor,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer_lift_candidate c
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = c.graph_name AND l.coordinate = c.coordinate AND l.read = 'ACCESSOR'
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_candidate c2
                    WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                      AND (c2.slot_source_name <> c.slot_source_name
                           OR c2.slot_class_name <> c.slot_class_name
                           OR c2.slot_method_name <> c.slot_method_name
                           OR c2.slot_descriptor <> c.slot_descriptor)))

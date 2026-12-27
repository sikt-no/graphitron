-- The member an ACCESSOR source key reads through: its one candidate, under the source key the stage
-- wrote first.
SELECT c.graph_name,
       c.coordinate,
       l.read,
       c.slot_source_name,
       c.slot_class_name,
       c.slot_method_name,
       c.slot_descriptor
  FROM graphitron_occurrence_source_key_candidate c
  JOIN graphitron_occurrence_source_key l
    ON l.graph_name = c.graph_name AND l.coordinate = c.coordinate AND l.read = 'ACCESSOR'
 WHERE c.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c2
                    WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                      AND (c2.slot_source_name <> c.slot_source_name
                           OR c2.slot_class_name <> c.slot_class_name
                           OR c2.slot_method_name <> c.slot_method_name
                           OR c2.slot_descriptor <> c.slot_descriptor)))

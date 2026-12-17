-- Occurrence page resident rule: the rows of graphitron_occurrence_page_resident.
-- A field a joined participant declares whose one path is one step, from the participant's table
-- over the foreign key of its join to a base, with no condition method on it, and lands on that base:
-- the page of the base already holds the row the step reaches. A field with no path, a longer one,
-- a condition on the hop, another key to the base, or a participant with no join there, states none.
SELECT j.graph_name, f.coordinate, j.base_source_name, j.base_schema, j.base_table,
       j.participant_type, jp.target_type
  FROM graphitron_participant_detail_join j
  JOIN graphitron_field f ON f.graph_name = j.graph_name AND f.type_name = j.participant_type
  JOIN graphitron_join_path jp
    ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate
   AND jp.target_source_name = j.base_source_name AND jp.target_schema = j.base_schema
   AND jp.target_table = j.base_table
  JOIN graphitron_join_path_step s
    ON s.graph_name = jp.graph_name AND s.coordinate = jp.coordinate AND s.target_type = jp.target_type
   AND s.position = 0 AND s.from_source_name = j.detail_source_name AND s.from_schema = j.detail_schema
   AND s.from_table = j.detail_table
  JOIN graphitron_join_path_step_key k
    ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.target_type = s.target_type
   AND k.position = s.position AND k.constraint_source_name = j.constraint_source_name
   AND k.constraint_schema = j.constraint_schema AND k.constraint_table = j.constraint_table
   AND k.constraint_name = j.constraint_name
 WHERE j.graph_name = ?1
   -- The one step.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s1
                    WHERE s1.graph_name = s.graph_name AND s1.coordinate = s.coordinate
                      AND s1.target_type = s.target_type AND s1.position > 0)
   -- With no condition.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m
                    WHERE m.graph_name = s.graph_name AND m.coordinate = s.coordinate
                      AND m.target_type = s.target_type AND m.position = s.position)
   -- On the occurrence's one need.
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                    WHERE n.graph_name = f.graph_name AND n.coordinate = f.coordinate
                      AND n.target_type <> jp.target_type)

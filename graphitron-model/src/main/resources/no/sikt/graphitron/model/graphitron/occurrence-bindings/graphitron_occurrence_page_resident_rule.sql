-- Occurrence page resident rule: the rows of graphitron_occurrence_page_resident, a joined
-- participant's scalar or enum field the row of its base's page answers, off one column of the base.
-- Two ways a field is answered there, one arm each; a field answered neither way is read off the
-- participant's own row by its lookup.
--
-- HOP: the field's one path is one step, from the participant's table over the foreign key of its
-- join to the base, with no condition method on it, and lands on that base, where its one column is:
-- the page of the base already holds the row the step reaches. A field with no path, a longer one, a
-- condition on the hop, another key to the base, a participant with no join there, or a field binding
-- no column there or a column elsewhere too, states none.
SELECT j.graph_name, f.coordinate, j.base_source_name, j.base_schema, j.base_table,
       j.participant_type, jp.target_type, 'HOP' AS kind, oc.column_name AS base_column
  FROM graphitron_participant_detail_join j
  JOIN graphitron_field f ON f.graph_name = j.graph_name AND f.type_name = j.participant_type
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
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
  -- The column it reads on the base.
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = f.graph_name AND oc.coordinate = f.coordinate
   AND oc.table_source_name = j.base_source_name AND oc.table_schema = j.base_schema
   AND oc.table_name = j.base_table
 WHERE j.graph_name = ?1
   AND t.kind IN ('SCALAR', 'ENUM')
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
   -- Its one column, the base's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column oc1
                    WHERE oc1.graph_name = oc.graph_name AND oc1.coordinate = oc.coordinate
                      AND oc1.bound <> oc.bound)
UNION ALL
-- JOIN_COLUMN: the field reads a column of the participant's own table with no path, and the
-- foreign key of its join to the base holds that column, pairing it with a column of the base. The
-- two hold one value wherever the participant's row exists, and the base's is on the page where it
-- does not. A column of the participant's table the join does not hold, or a path off its table,
-- states none.
SELECT j.graph_name, f.coordinate, j.base_source_name, j.base_schema, j.base_table,
       j.participant_type, jp.target_type, 'JOIN_COLUMN', bc.column_name
  FROM graphitron_participant_detail_join j
  JOIN graphitron_field f ON f.graph_name = j.graph_name AND f.type_name = j.participant_type
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  -- Its empty path, landing on the participant's own table.
  JOIN graphitron_join_path jp
    ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate
   AND jp.target_source_name = j.detail_source_name AND jp.target_schema = j.detail_schema
   AND jp.target_table = j.detail_table
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = f.graph_name AND oc.coordinate = f.coordinate
   AND oc.table_source_name = j.detail_source_name AND oc.table_schema = j.detail_schema
   AND oc.table_name = j.detail_table
  -- The column among the join's, and the base column the join pairs it with.
  JOIN sql_constraint_column fc
    ON fc.source_name = j.constraint_source_name AND fc.table_schema = j.constraint_schema
   AND fc.table_name = j.constraint_table AND fc.constraint_name = j.constraint_name
   AND fc.column_name = oc.column_name
  JOIN sql_referential_constraint_column rc
    ON rc.source_name = fc.source_name AND rc.table_schema = fc.table_schema
   AND rc.table_name = fc.table_name AND rc.constraint_name = fc.constraint_name
   AND rc.position = fc.position
  JOIN sql_constraint_column bc
    ON bc.source_name = rc.referenced_source_name AND bc.table_schema = rc.referenced_schema
   AND bc.table_name = rc.referenced_table AND bc.constraint_name = rc.referenced_constraint_name
   AND bc.position = rc.referenced_position
 WHERE j.graph_name = ?1
   AND t.kind IN ('SCALAR', 'ENUM')
   -- No step: the participant's own column.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = jp.graph_name AND s.coordinate = jp.coordinate
                      AND s.target_type = jp.target_type)
   -- On the occurrence's one need.
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                    WHERE n.graph_name = f.graph_name AND n.coordinate = f.coordinate
                      AND n.target_type <> jp.target_type)
   -- Its one column, the participant table's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column oc1
                    WHERE oc1.graph_name = oc.graph_name AND oc1.coordinate = oc.coordinate
                      AND oc1.bound <> oc.bound)

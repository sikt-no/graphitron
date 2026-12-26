-- The column of the parent's row filling each slot a field of a nesting type reads, under each nesting
-- occurrence: a column field's column at its slot 0, and each key column a foreign node id field packs at
-- its position, as the field's binding resolved them, under a @construct the one its mapping names. A
-- constructed node's own id binds no column, and its key slots' columns are
-- graphitron_occurrence_slot_fill_constructed_id_rule's. A column reached through a join is no column of
-- the parent's row and fills no slot.
SELECT m.graph_name, m.coordinate, 0 AS position, 'COLUMN' AS kind,
       oc.table_source_name, oc.table_schema, oc.table_name, oc.column_name
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_element_slot s
    ON s.graph_name = m.graph_name AND s.coordinate = m.element_coordinate AND s.position = 0
  JOIN graphitron_occurrence_column oc ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate
 WHERE n.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_join_path_step ps
                                           WHERE ps.graph_name = m.graph_name AND ps.coordinate = m.coordinate))
UNION
SELECT m.graph_name, m.coordinate, fc.position, 'COLUMN' AS kind,
       fc.table_source_name, fc.table_schema, fc.table_name, fc.column_name
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_foreign_node_id_column fc
    ON fc.graph_name = m.graph_name AND fc.coordinate = m.coordinate
 WHERE n.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_join_path_step ps
                                           WHERE ps.graph_name = m.graph_name AND ps.coordinate = m.coordinate))

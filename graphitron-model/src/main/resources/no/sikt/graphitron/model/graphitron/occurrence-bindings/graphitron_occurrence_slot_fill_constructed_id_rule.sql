-- The column of the parent's row filling each key slot of a constructed node's own id, under each
-- nesting occurrence of the field building the node: the id binds no column of its own, so the column
-- is the one filling the slot under that occurrence, as graphitron_construct_slot_column states it.
SELECT m.graph_name, m.coordinate, lc.position, 'COLUMN' AS kind,
       lc.table_source_name, lc.table_schema, lc.table_name, lc.column_name
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_constructed_node_id ci
    ON ci.graph_name = m.graph_name AND ci.coordinate = m.element_coordinate
  JOIN graphitron_construct_slot_column lc
    ON lc.graph_name = m.graph_name AND lc.call_coordinate = n.coordinate
   AND lc.element_coordinate = m.element_coordinate
 WHERE n.graph_name = ?1 AND m.kind = 'FIELD'

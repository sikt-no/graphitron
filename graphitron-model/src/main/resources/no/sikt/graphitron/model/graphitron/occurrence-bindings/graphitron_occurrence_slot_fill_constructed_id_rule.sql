-- The column of the parent's row filling each key slot of a constructed node's own id, under each
-- nesting occurrence of the field building the node: the id binds no column of its own, so the column
-- is the one the pair filling the slot lands on under that occurrence.
SELECT m.graph_name, m.coordinate, cs.position, 'COLUMN' AS kind,
       lc.table_source_name, lc.table_schema, lc.table_name, lc.column_name
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence nf ON nf.graph_name = n.graph_name AND nf.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_constructed_node_id ci
    ON ci.graph_name = m.graph_name AND ci.coordinate = m.element_coordinate
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = m.graph_name AND cs.coordinate = nf.element_coordinate
   AND cs.element_coordinate = m.element_coordinate
  JOIN graphitron_argmapping_landing_column lc
    ON lc.graph_name = cs.graph_name AND lc.coordinate = cs.coordinate AND lc.directive_name = cs.directive_name
   AND lc.ordinal = cs.ordinal AND lc.owner = cs.owner AND lc.target_kind = cs.target_kind
   AND lc.target_name = cs.target_name AND lc.call_coordinate = n.coordinate
 WHERE n.graph_name = ?1 AND m.kind = 'FIELD'

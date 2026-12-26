-- The parent-row columns whose null makes a constructed node's own id absent under a nesting field, a
-- COLUMNS member like the fields graphitron_occurrence_absence_column_rule states: the id binds no
-- column of its own, and is absent where any column filling its key slots is, as
-- graphitron_occurrence_slot_fill_column states them under the occurrence, the encoder answering null
-- on any null key component.
SELECT m.graph_name,
       m.coordinate,
       sf.table_source_name,
       sf.table_schema,
       sf.table_name,
       sf.column_name,
       n.coordinate AS nesting_coordinate
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_constructed_node_id ci ON ci.graph_name = m.graph_name AND ci.coordinate = m.element_coordinate
  JOIN graphitron_occurrence_slot_fill_column sf ON sf.graph_name = m.graph_name AND sf.coordinate = m.coordinate
 WHERE n.graph_name = ?1 AND m.kind = 'FIELD'

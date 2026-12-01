SELECT DISTINCT o.graph_name, o.coordinate, 'inputFieldCopy' AS rule, 'TABLE' AS kind, pt.table_source_name, pt.table_schema, pt.table_name,
       'HANDED' AS basis,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence_source_table pt ON pt.graph_name = p.graph_name AND pt.coordinate = p.coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?4 AND (o.kind = 'INPUT_FIELD')

-- The COLUMN fills of graphitron_field_slot_fill_type: each Java type a nesting field fills a slot of
-- the type it returns with, under any of its nesting occurrences, from the column of the parent's row
-- graphitron_occurrence_slot_fill_column states, typed by the column's binding type, after any
-- converter, which is what the fetcher reads. One row per type, however many occurrences give it.
SELECT DISTINCT n.graph_name, no.element_coordinate AS coordinate, m.element_coordinate, fc.position,
       sc.binding_type AS value_type, 'COLUMN' AS kind
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence no ON no.graph_name = n.graph_name AND no.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_slot_fill_column fc
    ON fc.graph_name = m.graph_name AND fc.coordinate = m.coordinate
  JOIN sql_column sc
    ON sc.source_name = fc.table_source_name AND sc.table_schema = fc.table_schema
   AND sc.table_name = fc.table_name AND sc.column_name = fc.column_name
 WHERE n.graph_name = ?1

-- The table a lift's rows are read off: the table of the type its rows land as, or, for a type bound
-- to no table, the function whose result its rows are or the table a @pivot aggregates.
-- A lift landing as a table's type reads off that table.
SELECT l.graph_name,
       l.coordinate,
       l.landing_type,
       te.table_source_name,
       te.table_schema,
       te.table_name
  FROM graphitron_occurrence_lift l
  JOIN graphitron_tabletype te ON te.graph_name = l.graph_name AND te.type_name = l.landing_type
 WHERE l.graph_name = ?1
UNION ALL
-- A lift landing as the type a table-valued routine's rows are read as, no table's, reads off the
-- function's result, the table its field's path ends at.
SELECT l.graph_name,
       l.coordinate,
       l.landing_type,
       rr.table_source_name,
       rr.table_schema,
       rr.table_name
  FROM graphitron_occurrence_lift l
  JOIN graphitron_occurrence o ON o.graph_name = l.graph_name AND o.coordinate = l.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_routine_result rr
    ON rr.graph_name = f.graph_name AND rr.type_name = f.type_name AND rr.field_name = f.field_name
   AND rr.target_type_name = l.landing_type
 WHERE l.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype te
                    WHERE te.graph_name = l.graph_name AND te.type_name = l.landing_type)
UNION ALL
-- A lift landing as the type a @pivot aggregates into, no table's, reads off the pivot's table, the
-- table its path reaches, whose rows its slots aggregate.
SELECT l.graph_name,
       l.coordinate,
       l.landing_type,
       pv.table_source_name,
       pv.table_schema,
       pv.table_name
  FROM graphitron_occurrence_lift l
  JOIN graphitron_occurrence_pivot pv
    ON pv.graph_name = l.graph_name AND pv.coordinate = l.coordinate AND pv.target_type = l.landing_type
 WHERE l.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype te
                    WHERE te.graph_name = l.graph_name AND te.type_name = l.landing_type)

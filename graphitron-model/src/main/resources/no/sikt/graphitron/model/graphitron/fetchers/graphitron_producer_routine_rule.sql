-- The routine a routine producer calls: its first @routine, in the order the field writes them,
-- resolved by the spelling to the one callable the catalog holds under it.
-- The routine a routine producer calls: its first @routine, in the order the field writes them,
-- resolved by the spelling to the one callable the catalog holds under it.
SELECT p.graph_name,
       p.type_name,
       p.field_name,
       p.kind,
       er.source_name,
       er.source_line,
       er.source_column,
       er.routine_source_name,
       er.table_schema,
       er.routine_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_producer p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_directive_application da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'routine'
   AND da.ordinal = (SELECT MIN(d2.ordinal) FROM graphitron_directive_application d2
                      WHERE d2.graph_name = da.graph_name AND d2.coordinate = da.coordinate
                        AND d2.directive_name = 'routine')
  JOIN graphitron_path_element_routine er
    ON er.graph_name = da.graph_name AND er.source_name = da.source_name
   AND er.source_line = da.source_line AND er.source_column = da.source_column
 WHERE p.graph_name = ?1 AND (p.kind = 'ROUTINE'
   -- the one routine the element names; none or several is a defect at the element
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_routine other
                    WHERE other.graph_name = er.graph_name AND other.source_name = er.source_name
                      AND other.source_line = er.source_line
                      AND other.source_column = er.source_column
                      AND NOT (other.routine_source_name = er.routine_source_name
                               AND other.table_schema = er.table_schema
                               AND other.routine_name = er.routine_name)))

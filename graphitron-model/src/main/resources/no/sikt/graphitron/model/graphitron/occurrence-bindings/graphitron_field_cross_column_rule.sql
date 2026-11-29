-- A scalar field of a table-bound type read one step off its own table: its join path takes one step,
-- from the type's own table to another. The step and the column read there are stored already; this
-- states only that the field is read across it.
SELECT DISTINCT f.graph_name,
       f.type_name,
       f.field_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field f
  JOIN graphitron_tabletype tt ON tt.graph_name = f.graph_name AND tt.type_name = f.type_name
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphitron_join_path jp ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate AND jp.kind = 'JOIN'
 WHERE f.graph_name = ?1 AND (t.kind <> 'OBJECT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype nt WHERE nt.graph_name = f.graph_name AND nt.type_name = f.named_type)
   AND jp.target_table <> tt.table_name
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                WHERE sc.graph_name = jp.graph_name AND sc.coordinate = jp.coordinate
                  AND sc.position = 0 AND sc.from_table = tt.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                    WHERE sc.graph_name = jp.graph_name AND sc.coordinate = jp.coordinate AND sc.position <> 0))

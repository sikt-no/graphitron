-- One step of the session closure, from the types at the depth ?2 binds to the depth ?3 binds: a type
-- one of whose inline calls reaches a type at the depth above, an inline call being a field of a
-- projection reading a row nested in it from a table-bound object type, its own nesting excepted. The
-- stage applies it a depth at a time from the seeds graphitron_tabletype_session_start_rule states
-- until a step reaches nothing new, so the closure is one plain join per step; a type already held at
-- the depth above or nearer is not stated again.
WITH inline_call (graph_name, coordinate, type_name, callee) AS (
  SELECT p.graph_name, p.coordinate, p.type_name, ft.target_type_name
    FROM graphitron_occurrence_projection p
    JOIN graphitron_occurrence_reader r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_field_target ft
      ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
    JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
    JOIN graphitron_type gt
      ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name AND gt.kind = 'OBJECT'
   WHERE p.graph_name = ?1 AND r.reads = 'NESTED'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                      WHERE ns.graph_name = p.graph_name AND ns.coordinate = p.coordinate)
)
-- DISTINCT, a type making several such calls.
SELECT DISTINCT i.graph_name,
       i.type_name,
       CAST(?3 AS INT) AS depth
  FROM inline_call i
  JOIN graphitron_tabletype_session ts ON ts.graph_name = i.graph_name AND ts.type_name = i.callee
 WHERE i.graph_name = ?1 AND ts.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype_session held
                    WHERE held.graph_name = i.graph_name AND held.type_name = i.type_name
                      AND held.depth <= ?2)

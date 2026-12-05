-- One step of the session closure, from the types at the depth ?2 binds to the depth ?3 binds: a type
-- one of whose inline calls reaches a type at the depth above, an inline call being a field of a
-- projection reading a row nested in it from a table-bound object type, its own nesting excepted, as
-- graphitron_occurrence_inline_call states it. The stage applies it a depth at a time from the seeds
-- graphitron_tabletype_session_start_rule states until a step reaches nothing new, so the closure is
-- one plain join per step; a type already held at the depth above or nearer is not stated again.
-- DISTINCT, a type making several such calls.
SELECT DISTINCT i.graph_name,
       p.type_name,
       CAST(?3 AS INT) AS depth
  FROM graphitron_occurrence_inline_call i
  -- The projection the call is made in, whose type it is.
  JOIN graphitron_occurrence_projection p ON p.graph_name = i.graph_name AND p.coordinate = i.coordinate
  JOIN graphitron_tabletype_session ts ON ts.graph_name = i.graph_name AND ts.type_name = i.callee_type_name
 WHERE i.graph_name = ?1 AND ts.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype_session held
                    WHERE held.graph_name = i.graph_name AND held.type_name = p.type_name
                      AND held.depth <= ?2)

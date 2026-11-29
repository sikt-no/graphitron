-- Each EXPRESSION binding whose call pinned a method.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       b.kind,
       c.call_kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding b
  JOIN graphitron_occurrence_call c
    ON c.graph_name = b.graph_name AND c.coordinate = b.coordinate AND c.call = 'expression:' || b.bound
   AND c.call_kind = 'EXPRESSION'
 WHERE b.graph_name = ?1 AND (b.kind = 'EXPRESSION')

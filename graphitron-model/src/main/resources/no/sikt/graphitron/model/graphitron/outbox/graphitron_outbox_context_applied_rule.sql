-- The field's own on: BEGIN an applied context is, the first by ordinal.
SELECT x.graph_name,
       x.coordinate,
       MIN(m.ordinal) AS ordinal
  FROM graphitron_outbox_context x
  JOIN graphitron_outbox_message m
    ON m.graph_name = x.graph_name AND m.coordinate = x.coordinate AND m.outcome = 'BEGIN'
 WHERE x.graph_name = ?1 AND (x.source = 'APPLIED')
 GROUP BY x.graph_name, x.coordinate

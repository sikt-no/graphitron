-- The continuation of a context written first in each transaction a service that owns its
-- transactions opens: the message every later one opens with, under the context's event followed by
-- .cont.
SELECT x.graph_name,
       x.coordinate,
       x.event || '.cont' AS event
  FROM graphitron_outbox_context x
 WHERE x.graph_name = ?1 AND (x.written_in = 'TRANSACTION_START')

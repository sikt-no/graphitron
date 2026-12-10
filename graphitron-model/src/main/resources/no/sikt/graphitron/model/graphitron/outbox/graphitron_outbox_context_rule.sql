-- One context per field with an @outbox in a graph that configures begin messages: the field's own
-- on: BEGIN where it has one, else the configured begin message. An applied context's event and
-- placement are its message's, the first BEGIN by ordinal; a configured one's are decided here as the
-- message rule decides an applied one's, the configured event else the coordinate followed by .begin,
-- first in each transaction a service that owns its transactions opens else first in the field's
-- own, so a change to either is made in both rules.
SELECT c.graph_name,
       c.coordinate,
       CASE WHEN bm.ordinal IS NOT NULL THEN 'APPLIED' ELSE 'CONFIGURED' END AS source,
       COALESCE(bm.event, b.event, c.coordinate || '.begin') AS event,
       COALESCE(bm.written_in,
                CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service ps
                                   WHERE ps.graph_name = c.graph_name AND ps.coordinate = c.coordinate
                                     AND ps.owns_transactions)
                     THEN 'TRANSACTION_START' ELSE 'BEFORE_WRITE' END) AS written_in
  FROM (SELECT DISTINCT m.graph_name, m.coordinate FROM graphitron_outbox_message m
         WHERE m.graph_name = ?1) c
  JOIN store_graph_outbox_begin b ON b.graph_name = c.graph_name
  LEFT JOIN graphitron_outbox_message bm
    ON bm.graph_name = c.graph_name AND bm.coordinate = c.coordinate AND bm.outcome = 'BEGIN'
   AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_message eb
                    WHERE eb.graph_name = bm.graph_name AND eb.coordinate = bm.coordinate
                      AND eb.outcome = 'BEGIN' AND eb.ordinal < bm.ordinal)
 WHERE c.graph_name = ?1

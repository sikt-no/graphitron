-- One context per field that writes a begin message in a graph that configures them: every mutation
-- writer where <fields> says EVERY_MUTATION, and otherwise every one with an @outbox. The field's own
-- on: BEGIN where it has one, else the configured begin message. An applied context's event and
-- placement are its message's, the first BEGIN by ordinal; a configured one's are decided here as the
-- message rule decides an applied one's, the configured event else the coordinate followed by .begin,
-- first in each transaction a service that owns its transactions opens else first in the field's
-- own, so a change to either is made in both rules. A fields value other than the two is a defect of
-- the configuration and reads as WITH_OUTBOX here.
SELECT w.graph_name,
       w.coordinate,
       CASE WHEN bm.ordinal IS NOT NULL THEN 'APPLIED' ELSE 'CONFIGURED' END AS source,
       COALESCE(bm.event, b.event, w.coordinate || '.begin') AS event,
       COALESCE(bm.written_in,
                CASE WHEN w.transaction_owner = 'SERVICE' THEN 'TRANSACTION_START' ELSE 'BEFORE_WRITE' END)
         AS written_in
  FROM graphitron_occurrence_mutation_writer w
  JOIN store_graph_outbox_begin b ON b.graph_name = w.graph_name
  LEFT JOIN graphitron_outbox_message bm
    ON bm.graph_name = w.graph_name AND bm.coordinate = w.coordinate AND bm.outcome = 'BEGIN'
   AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_message eb
                    WHERE eb.graph_name = bm.graph_name AND eb.coordinate = bm.coordinate
                      AND eb.outcome = 'BEGIN' AND eb.ordinal < bm.ordinal)
 WHERE w.graph_name = ?1
   AND (b.fields = 'EVERY_MUTATION'
        OR EXISTS (SELECT 1 FROM graphitron_outbox_message m
                    WHERE m.graph_name = w.graph_name AND m.coordinate = w.coordinate))

-- The defects of begin messages: the context a field's transactions open with.
-- A field whose service owns its transactions writes its begin and continuation messages and its
-- success messages in transactions of their own, which a reader joins by the field execution they
-- belong to: the operation's execution id and the field's response key. The common payload names no
-- key reading one of them, and the detail says which; a faulty entry of a configured payload is
-- reported first, at the same @outbox, and this once it is fixed.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_PAYLOAD_INVALID' AS code,
       CASE WHEN x.execution_id = 0 AND x.response_key = 0
              THEN 'no keys read $scope.executionId and $scope.responseKey'
            WHEN x.execution_id = 0 THEN 'no key reads $scope.executionId'
            ELSE 'no key reads $scope.responseKey' END AS detail,
       'outbox' AS stage
  FROM graphitron_outbox_message m
  JOIN graphitron_outbox_context_continuation n ON n.graph_name = m.graph_name AND n.coordinate = m.coordinate
  JOIN (SELECT g.graph_name,
               (SELECT COUNT(*) FROM graphitron_outbox_payload_key k
                 WHERE k.graph_name = g.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                   AND k.source_path = 'executionId'),
               (SELECT COUNT(*) FROM graphitron_outbox_payload_key k
                 WHERE k.graph_name = g.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                   AND k.source_path = 'responseKey')
          FROM store_graph_outbox g
         WHERE g.graph_name = ?1) x (graph_name, execution_id, response_key)
    ON x.graph_name = m.graph_name
 WHERE m.graph_name = ?1 AND ((x.execution_id = 0 OR x.response_key = 0)
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c
                    WHERE c.graph_name = m.graph_name
                      AND (EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c2
                                    WHERE c2.graph_name = c.graph_name AND c2.key_name = c.key_name
                                      AND (c2.payload <> c.payload OR c2.position <> c.position))
                           OR NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                                           WHERE k.graph_name = c.graph_name AND k.payload = c.payload
                                             AND k.position = c.position))))
UNION ALL
-- A field with more than one on: BEGIN, at each but the first: its transaction opens with one.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_BEGIN_REPEATED',
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (m.outcome = 'BEGIN'
   AND EXISTS (SELECT 1 FROM graphitron_outbox_message o
                WHERE o.graph_name = m.graph_name AND o.coordinate = m.coordinate
                  AND o.outcome = 'BEGIN' AND o.ordinal < m.ordinal))
UNION ALL
-- An on: BEGIN in a graph that configures no begin messages.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_BEGIN_NOT_CONFIGURED',
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (m.outcome = 'BEGIN'
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_begin b WHERE b.graph_name = m.graph_name))

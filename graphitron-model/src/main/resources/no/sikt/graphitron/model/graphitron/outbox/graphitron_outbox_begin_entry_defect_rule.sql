-- The defects of begin messages: the context a field's transactions open with.
-- A field whose service owns its transactions writes its begin and continuation messages and its
-- success messages in transactions of their own, which a reader joins by the execution: the common
-- payload names no key reading $scope.executionId. The detail says what is missing; a faulty entry
-- of a configured payload is reported first, at the same @outbox, and this once it is fixed.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_PAYLOAD_INVALID' AS code,
       'no key reads $scope.executionId' AS detail, 'outbox' AS stage
  FROM graphitron_outbox_message m
  JOIN graphitron_outbox_context_continuation n ON n.graph_name = m.graph_name AND n.coordinate = m.coordinate
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                    WHERE k.graph_name = m.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                      AND k.source_path = 'executionId')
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
UNION ALL
-- An @outbox on a @mutation write in a graph that configures begin messages: the write's transaction
-- body is not yet emitted from the store, so no begin message can be placed in it.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_BEGIN_ON_DML_UNSUPPORTED',
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_outbox_message m
  JOIN graphitron_occurrence_producer_write w
    ON w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref
 WHERE m.graph_name = ?1 AND (EXISTS (SELECT 1 FROM store_graph_outbox_begin b WHERE b.graph_name = m.graph_name))

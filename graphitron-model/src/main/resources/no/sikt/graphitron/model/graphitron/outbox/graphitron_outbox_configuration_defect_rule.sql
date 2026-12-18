-- The faults of the <outbox> block of a graph whose <begin><fields> says EVERY_MUTATION, at the
-- configuration element stating each. Under EVERY_MUTATION every mutation writer writes through the
-- outbox block whether or not a field carries @outbox, so its faults are configuration defects,
-- besides the entry defects this stage raises at each @outbox. Most of the arms read what this stage
-- resolved of the block, its target fault, its payload keys and the continuations it writes. A block
-- naming no target reads only the captured block, and is here as the other outcome of the judgment
-- that finds a target invalid, at the same parameter, as this stage raises both at each @outbox. Each
-- is one defect at its parameter, a row per part of its detail. The comment holds no apostrophe, as
-- the rule plan gate counts bind markers outside quotes over the whole text.
-- A block naming no target, at the block.
SELECT o.graph_name,
       'outboxTarget' AS parameter,
       'OUTBOX_NO_TARGET' AS code,
       'outbox' AS stage,
       0 AS part,
       CAST(NULL AS VARCHAR) AS detail
  FROM store_graph_outbox o
  JOIN store_graph_outbox_begin b ON b.graph_name = o.graph_name AND b.fields = 'EVERY_MUTATION'
 WHERE o.graph_name = ?1
   AND o.table_name IS NULL AND o.function_name IS NULL
UNION ALL
-- A target that does not resolve, at the block, with the fault this stage stated.
SELECT f.graph_name,
       'outboxTarget',
       'OUTBOX_TARGET_INVALID',
       'outbox',
       0,
       f.fault
  FROM graphitron_outbox_target_fault f
  JOIN store_graph_outbox_begin b ON b.graph_name = f.graph_name AND b.fields = 'EVERY_MUTATION'
 WHERE f.graph_name = ?1
UNION ALL
-- Each refused entry of a configured payload, one the payload keys of the graph leave out, at the
-- payload element: a part per entry, in position order. A key both payloads name is refused at the
-- begin payload only, the common entry being kept.
SELECT c.graph_name,
       CASE c.payload WHEN 'COMMON' THEN 'outboxPayload' ELSE 'outboxBeginPayload' END,
       'OUTBOX_PAYLOAD_INVALID',
       'outbox',
       ROW_NUMBER() OVER (PARTITION BY c.payload ORDER BY c.position) - 1,
       c.key_name || ': ' || c.bound_to
  FROM store_graph_outbox_payload_entry c
  JOIN store_graph_outbox_begin b ON b.graph_name = c.graph_name AND b.fields = 'EVERY_MUTATION'
 WHERE c.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                    WHERE k.graph_name = c.graph_name AND k.payload = c.payload AND k.position = c.position)
UNION ALL
-- A common payload with no key reading the execution id, or none reading the response key, where a
-- field whose service owns its transactions writes a continuation, which a reader joins to its begin
-- message by the two. Added only where the common payload refuses no entry, since a refused entry
-- may be the very key.
SELECT b.graph_name,
       'outboxPayload',
       'OUTBOX_PAYLOAD_INVALID',
       'outbox',
       0,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                              WHERE k.graph_name = b.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                                AND k.source_path = 'executionId')
             AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                              WHERE k.graph_name = b.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                                AND k.source_path = 'responseKey')
              THEN 'no keys read $scope.executionId and $scope.responseKey'
            WHEN NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                              WHERE k.graph_name = b.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                                AND k.source_path = 'executionId')
              THEN 'no key reads $scope.executionId'
            ELSE 'no key reads $scope.responseKey' END
  FROM (SELECT n.graph_name FROM graphitron_outbox_context_continuation n
         WHERE n.graph_name = ?1 FETCH FIRST 1 ROW ONLY) n
  JOIN store_graph_outbox_begin b ON b.graph_name = n.graph_name AND b.fields = 'EVERY_MUTATION'
 WHERE (NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                     WHERE k.graph_name = b.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                       AND k.source_path = 'executionId')
        OR NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                        WHERE k.graph_name = b.graph_name AND k.payload = 'COMMON' AND k.fill = 'SCOPE'
                          AND k.source_path = 'responseKey'))
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c
                    WHERE c.graph_name = b.graph_name AND c.payload = 'COMMON'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                                       WHERE k.graph_name = c.graph_name AND k.payload = c.payload
                                         AND k.position = c.position))

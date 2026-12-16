-- What is wrong with the lint block, the session and the outbox block of the graph: disabled ids
-- naming neither a lint rule nor a defect code, disabled ids naming the code of an error, no
-- <sessionState> at all, and the faults of the <outbox> block at the element stating each. Each is one defect at its parameter, a row per part of its detail: each id it is about,
-- numbered by how many of the disabled ids of the graph sort before it, so the parts read in name
-- order, and for the session the remedy, the build having nothing else to say. The ids that may be
-- disabled are no part of the defect; a reader names them where it renders one. The comment holds
-- no apostrophe, as the rule plan gate counts bind markers outside quotes over the whole text.
SELECT r.graph_name,
       'disabledRules' AS parameter,
       'DISABLED_RULE_UNKNOWN' AS code,
       'configuration' AS stage,
       COUNT(b.rule_id) AS part,
       r.rule_id AS detail
  FROM store_graph_lint_disabled_rule r
  LEFT JOIN store_graph_lint_disabled_rule b
    ON b.graph_name = r.graph_name AND b.rule_id < r.rule_id
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM lint_rule l WHERE l.rule_id = r.rule_id)
   AND NOT EXISTS (SELECT 1 FROM graphitron_defect_type t WHERE t.code = r.rule_id)
 GROUP BY r.graph_name, r.rule_id
UNION ALL
SELECT r.graph_name,
       'disabledRules',
       'DISABLED_RULE_NAMES_ERROR',
       'configuration',
       COUNT(b.rule_id),
       r.rule_id
  FROM store_graph_lint_disabled_rule r
  JOIN graphitron_defect_type t ON t.code = r.rule_id
  LEFT JOIN store_graph_lint_disabled_rule b
    ON b.graph_name = r.graph_name AND b.rule_id < r.rule_id
 WHERE r.graph_name = ?1
   AND t.severity = 'error'
 GROUP BY r.graph_name, r.rule_id
UNION ALL
SELECT g.graph_name,
       'sessionState',
       'SESSION_STATE_MISSING',
       'configuration',
       0,
       'add <sessionState/> once the connection source sets identity on each connection it leases, or disable SESSION_STATE_MISSING where the API is meant to run without one'
  FROM store_graph g
 WHERE g.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = g.graph_name)
UNION ALL
-- A <begin><fields> naming neither WITH_OUTBOX nor EVERY_MUTATION, at the element, quoting it.
SELECT b.graph_name,
       'outboxBeginFields',
       'OUTBOX_BEGIN_FIELDS_INVALID',
       'configuration',
       0,
       b.fields
  FROM store_graph_outbox_begin b
 WHERE b.graph_name = ?1
   AND b.fields NOT IN ('WITH_OUTBOX', 'EVERY_MUTATION')
UNION ALL
-- Under EVERY_MUTATION every mutation writer writes through the outbox block whether or not a field
-- carries @outbox, so the faults of the block are reported at the element stating them, besides at
-- each @outbox: a block naming no target, at the block.
SELECT o.graph_name,
       'outboxTarget',
       'OUTBOX_NO_TARGET',
       'configuration',
       0,
       CAST(NULL AS VARCHAR)
  FROM store_graph_outbox o
  JOIN store_graph_outbox_begin b ON b.graph_name = o.graph_name AND b.fields = 'EVERY_MUTATION'
 WHERE o.graph_name = ?1
   AND o.table_name IS NULL AND o.function_name IS NULL
UNION ALL
-- A target that does not resolve, at the block, with the fault the outbox stage stated.
SELECT f.graph_name,
       'outboxTarget',
       'OUTBOX_TARGET_INVALID',
       'configuration',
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
       'configuration',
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
       'configuration',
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

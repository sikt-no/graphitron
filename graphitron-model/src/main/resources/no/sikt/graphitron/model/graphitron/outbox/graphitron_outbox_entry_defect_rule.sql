-- An @outbox that is not on a field writing a table with @mutation, nor on a mutation field a
-- @service answers: no write, no message. A field no occurrence reaches writes nothing either.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_NOT_A_WRITE' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'outbox' AS stage
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                    WHERE w.graph_name = m.graph_name AND w.coordinate = m.occurrence_coordinate_ref)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer op
                     JOIN graphitron_field f
                       ON f.graph_name = m.graph_name AND f.coordinate = m.coordinate
                     JOIN graphql_root_operation ro
                       ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                      AND ro.operation = 'MUTATION'
                    WHERE op.graph_name = m.graph_name AND op.coordinate = m.occurrence_coordinate_ref
                      AND op.kind = 'SERVICE'))
UNION ALL
-- An @outbox in a build that configures no outbox target. The configuration has no SDL position, so
-- the fault is reported at every @outbox it leaves without one.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_NO_TARGET',
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM store_graph_outbox b
                    WHERE b.graph_name = m.graph_name
                      AND (b.table_name IS NOT NULL OR b.function_name IS NOT NULL)))
UNION ALL
-- A configured target that does not resolve, reported at every @outbox it serves, the detail naming
-- why: a role graphitron does not fill, a table with no id or with a column no one fills, or a name
-- that matches no one such table or routine. The table is the one graphitron_outbox_named_table
-- states, which the target rule judges, so the reason can name what the rule refused.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_TARGET_INVALID',
       CASE WHEN b.table_name IS NOT NULL AND b.function_name IS NOT NULL
              THEN 'both <table> and <function> are named, name one'
            WHEN ro.role IS NOT NULL
              THEN CASE ro.kind WHEN 'COLUMN' THEN '<columns>' ELSE '<parameters>' END || ' binds '
                   || ro.role || ', a role graphitron does not fill: a message is its type and its'
                   || ' payload, and a target''s other columns are the database''s'
            WHEN b.table_name IS NULL
              THEN '<function> ' || b.function_name || ' is not one procedure or function of the jOOQ'
                   || ' catalog, no table, whose parameters are the type, text, and the payload, JSON,'
                   || ' JSONB or text'
            -- A table that is not one, or lacks a role's column, is named as such before any finer reason.
            WHEN tn.table_name IS NULL OR NOT EXISTS (SELECT 1 FROM sql_column c
                             WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                               AND c.table_name = tn.table_name
                               AND c.column_name_upper = UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                     WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                       AND x.role = 'type'), 'type')))
                 OR NOT EXISTS (SELECT 1 FROM sql_column c
                             WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                               AND c.table_name = tn.table_name
                               AND c.column_name_upper = UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                     WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                       AND x.role = 'payload'), 'payload')))
              THEN '<table> ' || b.table_name || ' is not one table of the jOOQ catalog with a type column'
                   || ' and a payload column that is JSON, JSONB or text'
            WHEN NOT EXISTS (
                   SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = tn.table_source_name AND pk.table_schema = tn.table_schema
                      AND pk.table_name = tn.table_name)
              THEN '<table> ' || b.table_name || ' has no primary key, so a consumer cannot tell a'
                   || ' message delivered twice from two messages'
            -- The first NOT NULL column of the table with no default that is no role's column.
            WHEN (SELECT MIN(c.column_name) FROM sql_column c
                   WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                     AND c.table_name = tn.table_name AND NOT c.nullable AND NOT c.defaulted
                     AND c.column_name_upper NOT IN (
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'type'), 'type')),
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'payload'), 'payload')))) IS NOT NULL
              THEN '<table> ' || b.table_name || '''s column ' || (SELECT MIN(c.column_name) FROM sql_column c
                   WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                     AND c.table_name = tn.table_name AND NOT c.nullable AND NOT c.defaulted
                     AND c.column_name_upper NOT IN (
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'type'), 'type')),
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'payload'), 'payload'))))
                   || ' is NOT NULL with no default, and graphitron fills only the type and the payload'
            ELSE '<table> ' || b.table_name || ' is not one table of the jOOQ catalog with a type column'
                 || ' and a payload column that is JSON, JSONB or text' END, 'outbox'
  FROM graphitron_outbox_message m
  JOIN store_graph_outbox b ON b.graph_name = m.graph_name
  -- The first role the configuration binds that graphitron does not fill.
  LEFT JOIN (SELECT r.graph_name, MIN(r.kind) AS kind, MIN(r.role) AS role
               FROM store_graph_outbox_role r
              WHERE r.role NOT IN ('type', 'payload')
              GROUP BY r.graph_name) ro ON ro.graph_name = m.graph_name
  -- The one table the name matches, where it matches one.
  LEFT JOIN graphitron_outbox_named_table tn ON tn.graph_name = m.graph_name
 WHERE m.graph_name = ?1 AND ((b.table_name IS NOT NULL OR b.function_name IS NOT NULL)
   AND ((b.table_name IS NOT NULL AND b.function_name IS NOT NULL)
        OR ro.role IS NOT NULL
        OR (b.function_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_target t WHERE t.graph_name = m.graph_name))
        OR (b.table_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_routine_target t
                             WHERE t.graph_name = m.graph_name))))
UNION ALL
-- Two @outbox with one event, at each of the two. A begin message is no part of it: every field's
-- context may carry the configured event, the field telling them apart.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_DUPLICATE_EVENT', m.event, 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (m.outcome <> 'BEGIN'
   AND EXISTS (SELECT 1 FROM graphitron_outbox_message o
                WHERE o.graph_name = m.graph_name AND o.event = m.event AND o.outcome <> 'BEGIN'
                  AND (o.coordinate <> m.coordinate OR o.ordinal <> m.ordinal)))
UNION ALL
-- A key bound twice in one mapping, or also a key of the common payload: one row per @outbox, the
-- first offending key as written; the author fixes it and the next one is reported. An entry of the
-- @outbox's own mapping offends where the mapping binds its key at another position too, or the
-- common payload names it; the first is the one no offending entry precedes, by position, then by
-- where its mapping string sits. An @outbox at the same position is found through its application,
-- whose position a message carries.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_KEY_CONFLICT', p.target_name, 'outbox'
  FROM graphitron_outbox_message m
  JOIN graphitron_argmapping_site s
    ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
   AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
  JOIN graphitron_ast_argmapping_pair_entry p
    ON p.graph_name = s.graph_name AND p.source_name = s.source_name
   AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
 WHERE m.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry p2
                      WHERE p2.graph_name = p.graph_name AND p2.source_name = p.source_name
                        AND p2.source_line = p.source_line AND p2.source_column = p.source_column
                        AND p2.target_name = p.target_name AND p2.target_kind = p.target_kind
                        AND p2.position <> p.position)
          OR EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c
                      WHERE c.graph_name = m.graph_name AND c.payload = 'COMMON'
                        AND c.key_name = p.target_name))
   AND NOT EXISTS (SELECT 1
                     FROM graphql_directive_application ea
                     JOIN graphitron_outbox_message em
                       ON em.graph_name = ea.graph_name AND em.coordinate = ea.coordinate
                      AND em.ordinal = ea.ordinal
                     JOIN graphitron_argmapping_site es
                       ON es.graph_name = em.graph_name AND es.directive_name = 'outbox'
                      AND es.coordinate = em.coordinate AND es.ordinal = em.ordinal
                     JOIN graphitron_ast_argmapping_pair_entry ep
                       ON ep.graph_name = es.graph_name AND ep.source_name = es.source_name
                      AND ep.source_line = es.source_line AND ep.source_column = es.source_column
                      AND ep.target_kind = 'NAME'
                    WHERE ea.graph_name = m.graph_name AND ea.source_name = m.source_name
                      AND ea.source_line = m.source_line AND ea.source_column = m.source_column
                      AND ea.directive_name = 'outbox'
                      AND (ep.position < p.position
                           OR (ep.position = p.position
                               AND (es.source_name < s.source_name
                                    OR (es.source_name = s.source_name
                                        AND (es.source_line < s.source_line
                                             OR (es.source_line = s.source_line
                                                 AND es.source_column < s.source_column))))))
                      AND (EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry ep2
                                    WHERE ep2.graph_name = ep.graph_name AND ep2.source_name = ep.source_name
                                      AND ep2.source_line = ep.source_line
                                      AND ep2.source_column = ep.source_column
                                      AND ep2.target_name = ep.target_name
                                      AND ep2.target_kind = ep.target_kind AND ep2.position <> ep.position)
                           OR EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry ec
                                       WHERE ec.graph_name = em.graph_name AND ec.payload = 'COMMON'
                                         AND ec.key_name = ep.target_name))))
UNION ALL
-- The configured payloads' faults, reported at every @outbox: a key one payload names twice, a key
-- both name, or an entry no fill reaches, which the graph's payload keys leave out. Each is a fact of
-- the graph, so the first offending entry is reported, the common payload's before the begin one's,
-- each by position.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_PAYLOAD_INVALID',
       c.key_name || ': ' || c.bound_to, 'outbox'
  FROM graphitron_outbox_message m
  JOIN store_graph_outbox_payload_entry c ON c.graph_name = m.graph_name
 WHERE m.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c2
                      WHERE c2.graph_name = c.graph_name AND c2.key_name = c.key_name
                        AND (c2.payload <> c.payload OR c2.position <> c.position))
          OR NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key k
                          WHERE k.graph_name = c.graph_name AND k.payload = c.payload
                            AND k.position = c.position))
   AND NOT EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry ec
                    WHERE ec.graph_name = c.graph_name
                      AND ((ec.payload = c.payload AND ec.position < c.position)
                           OR (ec.payload = 'COMMON' AND c.payload = 'BEGIN'))
                      AND (EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry ec2
                                    WHERE ec2.graph_name = ec.graph_name AND ec2.key_name = ec.key_name
                                      AND (ec2.payload <> ec.payload OR ec2.position <> ec.position))
                           OR NOT EXISTS (SELECT 1 FROM graphitron_outbox_payload_key ek
                                           WHERE ek.graph_name = ec.graph_name AND ek.payload = ec.payload
                                             AND ek.position = ec.position))))
UNION ALL
-- A field whose service owns its transactions writes its begin and continuation messages and its
-- success messages in transactions of their own, which a reader joins by the execution: the common
-- payload names no key reading $scope.executionId. The detail says what is missing; a faulty entry
-- of a configured payload is reported first, at the same @outbox, and this once it is fixed.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_PAYLOAD_INVALID',
       'no key reads $scope.executionId', 'outbox'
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

-- The configured table name split into its parts and folded, as the target rule splits it, so the
-- table it names is found through the catalog's folded-name index.
WITH named (graph_name, name_upper, schema_upper) AS (
  SELECT b.graph_name,
         UPPER(CASE WHEN POSITION('.' IN b.table_name) = 0 THEN b.table_name
                    ELSE REGEXP_REPLACE(b.table_name, '^[^.]*\.', '') END),
         CASE WHEN POSITION('.' IN b.table_name) = 0 THEN CAST(NULL AS VARCHAR)
              ELSE UPPER(REGEXP_REPLACE(b.table_name, '\..*$', '')) END
    FROM store_graph_outbox b
   WHERE b.table_name IS NOT NULL
),
-- An entry of an @outbox's own mapping whose key it binds twice, or the common payload also names,
-- with where its mapping string sits so the first one as written is found by position, then site.
key_conflict (graph_name, source_name, source_line, source_column, site_source_name, site_line,
              site_column, position, key_name) AS (
  SELECT m.graph_name, m.source_name, m.source_line, m.source_column, s.source_name, s.source_line,
         s.source_column, p.position, p.target_name
    FROM graphitron_outbox_message m
    JOIN graphitron_argmapping_site s
      ON s.graph_name = m.graph_name AND s.directive_name = 'outbox'
     AND s.coordinate = m.coordinate AND s.ordinal = m.ordinal
    JOIN graphitron_ast_argmapping_pair_entry p
      ON p.graph_name = s.graph_name AND p.source_name = s.source_name
     AND p.source_line = s.source_line AND p.source_column = s.source_column AND p.target_kind = 'NAME'
   WHERE EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry p2
                  WHERE p2.graph_name = p.graph_name AND p2.source_name = p.source_name
                    AND p2.source_line = p.source_line AND p2.source_column = p.source_column
                    AND p2.target_name = p.target_name AND p2.target_kind = p.target_kind AND p2.position <> p.position)
      OR EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c
                  WHERE c.graph_name = m.graph_name AND c.key_name = p.target_name)
),
-- An entry of the common payload, at one @outbox carrying it, that names a key twice or that the
-- message has no key for; the payload's position is its key within the graph.
payload_invalid (graph_name, source_name, source_line, source_column, position, key_name, bound_to) AS (
  SELECT m.graph_name, m.source_name, m.source_line, m.source_column, c.position, c.key_name, c.bound_to
    FROM graphitron_outbox_message m
    JOIN store_graph_outbox_payload_entry c ON c.graph_name = m.graph_name
   WHERE EXISTS (SELECT 1 FROM store_graph_outbox_payload_entry c2
                  WHERE c2.graph_name = c.graph_name AND c2.key_name = c.key_name
                    AND c2.position <> c.position)
      OR NOT EXISTS (SELECT 1 FROM graphitron_outbox_key k
                      WHERE k.graph_name = m.graph_name AND k.coordinate = m.coordinate
                        AND k.ordinal = m.ordinal AND k.key_name = c.key_name)
)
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
-- that matches no one such table or routine. The table is looked up as the target rule looks it up,
-- by name through the graph's own sources, so the reason can name what the rule refused.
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
                             WHERE c.source_name = tn.source_name AND c.table_schema = tn.table_schema
                               AND c.table_name = tn.table_name
                               AND c.column_name_upper = UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                     WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                       AND x.role = 'type'), 'type')))
                 OR NOT EXISTS (SELECT 1 FROM sql_column c
                             WHERE c.source_name = tn.source_name AND c.table_schema = tn.table_schema
                               AND c.table_name = tn.table_name
                               AND c.column_name_upper = UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                     WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                       AND x.role = 'payload'), 'payload')))
              THEN '<table> ' || b.table_name || ' is not one table of the jOOQ catalog with a type column'
                   || ' and a payload column that is JSON, JSONB or text'
            WHEN NOT EXISTS (
                   SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = tn.source_name AND pk.table_schema = tn.table_schema
                      AND pk.table_name = tn.table_name)
              THEN '<table> ' || b.table_name || ' has no primary key, so a consumer cannot tell a'
                   || ' message delivered twice from two messages'
            -- The first NOT NULL column of the table with no default that is no role's column.
            WHEN (SELECT MIN(c.column_name) FROM sql_column c
                   WHERE c.source_name = tn.source_name AND c.table_schema = tn.table_schema
                     AND c.table_name = tn.table_name AND NOT c.nullable AND NOT c.defaulted
                     AND c.column_name_upper NOT IN (
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'type'), 'type')),
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = m.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'payload'), 'payload')))) IS NOT NULL
              THEN '<table> ' || b.table_name || '''s column ' || (SELECT MIN(c.column_name) FROM sql_column c
                   WHERE c.source_name = tn.source_name AND c.table_schema = tn.table_schema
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
  LEFT JOIN (SELECT n.graph_name, MIN(st.source_name) AS source_name,
                    MIN(st.table_schema) AS table_schema, MIN(st.table_name) AS table_name
               FROM named n
               JOIN store_graph_source gs ON gs.graph_name = n.graph_name
               JOIN sql_table st
                 ON st.source_name = gs.source_name AND st.table_name_upper = n.name_upper
                AND (n.schema_upper IS NULL OR st.table_schema_upper = n.schema_upper)
              GROUP BY n.graph_name
             HAVING COUNT(*) = 1) tn ON tn.graph_name = m.graph_name
 WHERE m.graph_name = ?1 AND ((b.table_name IS NOT NULL OR b.function_name IS NOT NULL)
   AND ((b.table_name IS NOT NULL AND b.function_name IS NOT NULL)
        OR ro.role IS NOT NULL
        OR (b.function_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_target t WHERE t.graph_name = m.graph_name))
        OR (b.table_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_routine_target t
                             WHERE t.graph_name = m.graph_name))))
UNION ALL
-- Two @outbox with one event, at each of the two.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column, 'OUTBOX_DUPLICATE_EVENT', m.event, 'outbox'
  FROM graphitron_outbox_message m
 WHERE m.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_outbox_message o
                WHERE o.graph_name = m.graph_name AND o.event = m.event
                  AND (o.coordinate <> m.coordinate OR o.ordinal <> m.ordinal)))
UNION ALL
-- A key bound twice in one mapping, or also a key of the common payload: one row per @outbox, the
-- first offending key as written; the author fixes it and the next one is reported.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'OUTBOX_KEY_CONFLICT', d.key_name, 'outbox'
  FROM key_conflict d
 WHERE d.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM key_conflict e
                    WHERE e.graph_name = d.graph_name AND e.source_name = d.source_name
                      AND e.source_line = d.source_line AND e.source_column = d.source_column
                      AND (e.position < d.position
                           OR (e.position = d.position
                               AND (e.site_source_name < d.site_source_name
                                    OR (e.site_source_name = d.site_source_name
                                        AND (e.site_line < d.site_line
                                             OR (e.site_line = d.site_line
                                                 AND e.site_column < d.site_column))))))))
UNION ALL
-- The configured common payload's faults, reported at every @outbox: a key it names twice, or an
-- entry no message could carry.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'OUTBOX_PAYLOAD_INVALID',
       d.key_name || ': ' || d.bound_to, 'outbox'
  FROM payload_invalid d
 WHERE d.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM payload_invalid e
                    WHERE e.graph_name = d.graph_name AND e.source_name = d.source_name
                      AND e.source_line = d.source_line AND e.source_column = d.source_column
                      AND e.position < d.position))
UNION ALL
-- Each string one of whose entries the stage refuses, once per code, raised from the entries
-- graphitron_outbox_entry_defect_pair_rule states, which the stage stores first.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column, d.code,
       CAST(NULL AS VARCHAR), 'outbox'
  FROM graphitron_argmapping_pair_defect d
 WHERE d.graph_name = ?1 AND d.stage = 'outbox'

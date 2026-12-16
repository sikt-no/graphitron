-- Why the configured outbox target of one graph cannot be used, once for the graph: a role graphitron
-- does not fill, a table with no id or with a column no one fills, a name that matches no one such
-- table or routine, or both targets named. The table is the one graphitron_outbox_named_table states,
-- which the target rule judges, so the reason can name what the rule refused. A block naming no target
-- has no row, that being OUTBOX_NO_TARGET. Read by the defects at each @outbox and at the configuration.
SELECT b.graph_name,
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
                                     WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
                                       AND x.role = 'type'), 'type')))
                 OR NOT EXISTS (SELECT 1 FROM sql_column c
                             WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                               AND c.table_name = tn.table_name
                               AND c.column_name_upper = UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                     WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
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
                                            WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'type'), 'type')),
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'payload'), 'payload')))) IS NOT NULL
              THEN '<table> ' || b.table_name || '''s column ' || (SELECT MIN(c.column_name) FROM sql_column c
                   WHERE c.source_name = tn.table_source_name AND c.table_schema = tn.table_schema
                     AND c.table_name = tn.table_name AND NOT c.nullable AND NOT c.defaulted
                     AND c.column_name_upper NOT IN (
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'type'), 'type')),
                           UPPER(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                            WHERE x.graph_name = b.graph_name AND x.kind = 'COLUMN'
                                              AND x.role = 'payload'), 'payload'))))
                   || ' is NOT NULL with no default, and graphitron fills only the type and the payload'
            ELSE '<table> ' || b.table_name || ' is not one table of the jOOQ catalog with a type column'
                 || ' and a payload column that is JSON, JSONB or text' END AS fault
  FROM store_graph_outbox b
  -- The first role the configuration binds that graphitron does not fill.
  LEFT JOIN (SELECT r.graph_name, MIN(r.kind) AS kind, MIN(r.role) AS role
               FROM store_graph_outbox_role r
              WHERE r.role NOT IN ('type', 'payload')
              GROUP BY r.graph_name) ro ON ro.graph_name = b.graph_name
  -- The one table the name matches, where it matches one.
  LEFT JOIN graphitron_outbox_named_table tn ON tn.graph_name = b.graph_name
 WHERE b.graph_name = ?1 AND ((b.table_name IS NOT NULL OR b.function_name IS NOT NULL)
   AND ((b.table_name IS NOT NULL AND b.function_name IS NOT NULL)
        OR ro.role IS NOT NULL
        OR (b.function_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_target t WHERE t.graph_name = b.graph_name))
        OR (b.table_name IS NULL
            AND NOT EXISTS (SELECT 1 FROM graphitron_outbox_routine_target t
                             WHERE t.graph_name = b.graph_name))))

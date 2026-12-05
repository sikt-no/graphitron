-- The table the configuration names, as graphitron_outbox_named_table states it, where it can take a
-- message.
SELECT x.graph_name,
       x.source_name AS table_source_name,
       x.table_schema,
       x.table_name,
       x.type_column,
       x.payload_column,
       CASE WHEN x.payload_type IN ('ORG.JOOQ.JSON', 'ORG.JOOQ.JSONB') THEN 'JSON' ELSE 'TEXT' END AS payload_kind
  -- The resolved table's type and payload columns, under the names the roles give them or their own.
  FROM (SELECT r.graph_name, r.table_source_name, r.table_schema, r.table_name,
               (SELECT c.column_name FROM sql_column c
                 WHERE c.source_name = r.table_source_name AND c.table_schema = r.table_schema
                   AND c.table_name = r.table_name
                   AND c.column_name_upper = UPPER(COALESCE((SELECT ro.name FROM store_graph_outbox_role ro
                     WHERE ro.graph_name = r.graph_name AND ro.kind = 'COLUMN' AND ro.role = 'type'), 'type'))),
               pc.column_name, UPPER(pc.database_type)
          FROM graphitron_outbox_named_table r
          LEFT JOIN sql_column pc
            ON pc.source_name = r.table_source_name AND pc.table_schema = r.table_schema
           AND pc.table_name = r.table_name
           AND pc.column_name_upper = UPPER(COALESCE((SELECT ro.name FROM store_graph_outbox_role ro
                 WHERE ro.graph_name = r.graph_name AND ro.kind = 'COLUMN' AND ro.role = 'payload'), 'payload'))
         -- The table a configuration names beside no <function>: one naming both has no target.
         WHERE r.graph_name = ?1
           AND EXISTS (SELECT 1 FROM store_graph_outbox b
                        WHERE b.graph_name = r.graph_name AND b.function_name IS NULL))
       x (graph_name, source_name, table_schema, table_name, type_column, payload_column, payload_type)
 WHERE x.graph_name = ?1 AND (x.type_column IS NOT NULL AND x.payload_column IS NOT NULL
   AND x.payload_type IN ('ORG.JOOQ.JSON', 'ORG.JOOQ.JSONB', 'JAVA.LANG.STRING')
   -- A message has an id a consumer drops a second delivery by: the table's primary key.
   AND EXISTS (SELECT 1 FROM sql_primary_key pk
                WHERE pk.source_name = x.source_name AND pk.table_schema = x.table_schema
                  AND pk.table_name = x.table_name)
   -- Every column graphitron does not fill, the database does: none is NOT NULL without a default.
   AND NOT EXISTS (SELECT 1 FROM sql_column c
                    WHERE c.source_name = x.source_name AND c.table_schema = x.table_schema
                      AND c.table_name = x.table_name
                      AND c.column_name NOT IN (x.type_column, x.payload_column)
                      AND NOT c.nullable AND NOT c.defaulted))

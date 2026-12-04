WITH named (graph_name, namespace_part, name_part) AS (
  SELECT b.graph_name,
         CASE WHEN POSITION('.' IN b.table_name) = 0 THEN CAST(NULL AS VARCHAR)
              ELSE REGEXP_REPLACE(b.table_name, '\..*$', '') END,
         CASE WHEN POSITION('.' IN b.table_name) = 0 THEN b.table_name
              ELSE REGEXP_REPLACE(b.table_name, '^[^.]*\.', '') END
    FROM store_graph_outbox b
   WHERE b.graph_name = ?1 AND (b.table_name IS NOT NULL AND b.function_name IS NULL)
),
-- The one table the name meets in the graph's catalogs; a name two tables answer to resolves to none.
resolved (graph_name, source_name, table_schema, table_name) AS (
  SELECT n.graph_name, MIN(st.source_name), MIN(st.table_schema), MIN(st.table_name)
    FROM named n
    JOIN store_graph_source m ON m.graph_name = n.graph_name
    JOIN sql_table st
      ON st.source_name = m.source_name AND st.table_name_upper = UPPER(n.name_part)
     AND (n.namespace_part IS NULL OR st.table_schema_upper = UPPER(n.namespace_part))
 WHERE n.graph_name = ?1
 GROUP BY n.graph_name
  HAVING COUNT(*) = 1
)
SELECT x.graph_name,
       x.source_name AS table_source_name,
       x.table_schema,
       x.table_name,
       x.type_column,
       x.payload_column,
       CASE WHEN x.payload_type IN ('ORG.JOOQ.JSON', 'ORG.JOOQ.JSONB') THEN 'JSON' ELSE 'TEXT' END AS payload_kind
  -- The resolved table's type and payload columns, under the names the roles give them or their own.
  FROM (SELECT r.graph_name, r.source_name, r.table_schema, r.table_name,
               (SELECT c.column_name FROM sql_column c
                 WHERE c.source_name = r.source_name AND c.table_schema = r.table_schema
                   AND c.table_name = r.table_name
                   AND c.column_name_upper = UPPER(COALESCE((SELECT ro.name FROM store_graph_outbox_role ro
                     WHERE ro.graph_name = r.graph_name AND ro.kind = 'COLUMN' AND ro.role = 'type'), 'type'))),
               pc.column_name, UPPER(pc.database_type)
          FROM resolved r
          LEFT JOIN sql_column pc
            ON pc.source_name = r.source_name AND pc.table_schema = r.table_schema
           AND pc.table_name = r.table_name
           AND pc.column_name_upper = UPPER(COALESCE((SELECT ro.name FROM store_graph_outbox_role ro
                 WHERE ro.graph_name = r.graph_name AND ro.kind = 'COLUMN' AND ro.role = 'payload'), 'payload'))
         WHERE r.graph_name = ?1)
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

WITH named (graph_name, namespace_part, name_part) AS (
  SELECT b.graph_name,
         CASE WHEN POSITION('.' IN b.function_name) = 0 THEN CAST(NULL AS VARCHAR)
              ELSE REGEXP_REPLACE(b.function_name, '\..*$', '') END,
         CASE WHEN POSITION('.' IN b.function_name) = 0 THEN b.function_name
              ELSE REGEXP_REPLACE(b.function_name, '^[^.]*\.', '') END
    FROM store_graph_outbox b
   WHERE b.graph_name = ?1 AND (b.function_name IS NOT NULL AND b.table_name IS NULL)
),
-- A routine called through its Configuration-first method: one the catalog has no table for, which is
-- what tells it from a table-valued function. Candidates are counted per graph, so a name that two
-- schemas both declare, or that is not unique, resolves to nothing.
resolved (graph_name, source_name, routine_schema, routine_name) AS (
  SELECT n.graph_name, MIN(sr.source_name), MIN(sr.table_schema), MIN(sr.routine_name)
    FROM named n
    JOIN store_graph_source m ON m.graph_name = n.graph_name
    JOIN sql_routine sr
      ON sr.routine_name_upper = UPPER(n.name_part) AND sr.source_name = m.source_name
     AND (n.namespace_part IS NULL OR UPPER(sr.table_schema) = UPPER(n.namespace_part))
   WHERE n.graph_name = ?1 AND (sr.routines_method_name IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM sql_table st
                      WHERE st.source_name = sr.source_name AND st.table_schema = sr.table_schema
                        AND st.table_name = sr.routine_name))
 GROUP BY n.graph_name
  HAVING COUNT(*) = 1
),
-- One row per role a parameter answers to. A parameter answers to a role by its name with the
-- underscores and the case taken out, so p_payload and pPayload both answer to payload = p_payload.
bound (graph_name, source_name, routine_schema, routine_name, role, position, binding_type) AS (
  SELECT r.graph_name, r.source_name, r.routine_schema, r.routine_name, ro.role, p.position,
         p.binding_type
    FROM resolved r
    CROSS JOIN (VALUES ('type'), ('payload')) ro (role)
    JOIN sql_routine_parameter p
      ON p.source_name = r.source_name AND p.table_schema = r.routine_schema
     AND p.routine_name = r.routine_name
     AND UPPER(REPLACE(p.sql_name, '_', '')) =
         UPPER(REPLACE(COALESCE((SELECT x.name FROM store_graph_outbox_role x
                                  WHERE x.graph_name = r.graph_name AND x.kind = 'PARAMETER'
                                    AND x.role = ro.role), ro.role), '_', ''))
 WHERE r.graph_name = ?1
)
SELECT b.graph_name,
       b.source_name AS routine_source_name,
       b.routine_schema,
       b.routine_name,
       MAX(CASE WHEN b.role = 'type' THEN b.position END) AS type_position,
       MAX(CASE WHEN b.role = 'payload' THEN b.position END) AS payload_position,
       CASE WHEN MAX(CASE WHEN b.role = 'payload' THEN b.binding_type END)
                 IN ('org.jooq.JSON', 'org.jooq.JSONB') THEN 'JSON' ELSE 'TEXT' END AS payload_kind, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM bound b
 WHERE b.graph_name = ?1
 GROUP BY b.graph_name, b.source_name, b.routine_schema, b.routine_name
HAVING MAX(CASE WHEN b.role = 'type' THEN 1 END) = 1
   AND MAX(CASE WHEN b.role = 'payload' THEN 1 END) = 1
   -- Every parameter answers to one role: a routine with another parameter has a value nobody supplies.
   AND COUNT(DISTINCT b.position) =
       (SELECT COUNT(*) FROM sql_routine_parameter sp
         WHERE sp.source_name = b.source_name AND sp.table_schema = b.routine_schema
           AND sp.routine_name = b.routine_name)
   AND MAX(CASE WHEN b.role = 'payload' THEN b.binding_type END)
       IN ('org.jooq.JSON', 'org.jooq.JSONB', 'java.lang.String')
   AND SUM(CASE WHEN b.role <> 'payload' AND b.binding_type <> 'java.lang.String' THEN 1 ELSE 0 END) = 0

WITH RECURSIVE accept_reach (graph_name, accept_type, type_name, path) AS (
  SELECT DISTINCT d.graph_name, i.type_name, i.type_name, '/' || i.type_name || '/'
    FROM graphql_directive_application d
    JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
   WHERE d.graph_name = ?1 AND (d.directive_name = 'accept')
  UNION ALL
  SELECT r.graph_name, r.accept_type, e.target_type_name, r.path || e.target_type_name || '/'
    FROM accept_reach r
    JOIN (SELECT DISTINCT ft.graph_name, ft.type_name, ft.target_type_name
            FROM graphitron_field_target ft
            JOIN graphitron_type t
              ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
             AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION')
           WHERE ft.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                              WHERE cc.graph_name = ft.graph_name AND cc.type_name = ft.type_name
                                AND cc.field_name = ft.field_name)
             AND NOT EXISTS (SELECT 1 FROM graphitron_connection c
                              WHERE c.graph_name = ft.graph_name AND c.type_name = ft.target_type_name)
          UNION
          SELECT m.graph_name, m.container_name, m.member_type_name
            FROM graphitron_type_member m WHERE m.graph_name = ?1) e
      ON e.graph_name = r.graph_name AND e.type_name = r.type_name
   WHERE r.graph_name = ?1 AND (POSITION('/' || e.target_type_name || '/' IN r.path) = 0)
),
-- What each @accept vouches for, one row per vouched-for field: its name and the Java type of the
-- column it reads at its type's table, null where it reads none (refused on its own above).
accept_shape (graph_name, source_name, source_line, source_column, type_name, field_name, binding_type) AS (
  SELECT c.graph_name, c.source_name, c.source_line, c.source_column, c.type_name, c.field_name,
         col.binding_type
    FROM graphitron_accept_vouched_for c
    JOIN graphitron_field f
      ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
    JOIN graphitron_tabletype tt ON tt.graph_name = c.graph_name AND tt.type_name = c.type_name
    LEFT JOIN graphitron_occurrence_column oc
      ON oc.graph_name = f.graph_name AND oc.coordinate = f.coordinate
     AND oc.bound = tt.table_schema || '.' || tt.table_name
    LEFT JOIN sql_column col
      ON col.source_name = oc.table_source_name AND col.table_schema = oc.table_schema
     AND col.table_name = oc.table_name AND col.column_name = oc.column_name
 WHERE c.graph_name = ?1
),
-- The accepting type whose shape the graph's other accepting types are held to: the first by name.
first_accept (graph_name, type_name) AS (
  SELECT graph_name, MIN(type_name) FROM graphitron_accept_vouched_for
 WHERE graphitron_accept_vouched_for.graph_name = ?1
 GROUP BY graph_name
)
-- An @accept's vouchers decode to an authored key this subgraph resolves the type by, and a type with
-- none has nothing for the lookup part to fill. Reported at the @accept.
-- A vouched-for field that does not read one column of the accepting type's own table, the test a key
-- field passes: the voucher's vouched-for values parse into it as one scalar value, as a key field's value does.
-- One row per @accept, the detail the first such field by name.
SELECT c.graph_name, c.source_name, c.source_line, c.source_column, 'VOUCHER_VOUCHED_FOR_NOT_A_COLUMN' AS code,
       MIN(c.field_name) AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_accept_vouched_for c
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = c.graph_name AND tt.type_name = c.type_name
 WHERE c.graph_name = ?1 AND (f.is_list
    OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                    WHERE b.graph_name = f.graph_name AND b.coordinate = f.coordinate
                      AND b.bound = tt.table_schema || '.' || tt.table_name AND b.kind = 'COLUMN'))
 GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column
UNION ALL
-- The graph's vouched connections are keyed by one generated ConnectionKey, so every @accept vouches
-- for values of one shape: the same field names, each reading a column of the same Java type. An
-- @accept whose shape differs from the first accepting type's, a field either has and the other does
-- not, is refused at the @accept.
SELECT e.graph_name, e.source_name, e.source_line, e.source_column, 'VOUCHER_ACCEPT_VOUCHED_FOR_DIFFERS' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_accept_entry e
  JOIN graphql_directive_application d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.source_line AND d.source_column = e.source_column
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
  JOIN first_accept fa ON fa.graph_name = e.graph_name AND fa.type_name <> i.type_name
 WHERE e.graph_name = ?1 AND (EXISTS (SELECT 1 FROM accept_shape x
                WHERE x.graph_name = e.graph_name AND x.source_name = e.source_name
                  AND x.source_line = e.source_line AND x.source_column = e.source_column
                  AND NOT EXISTS (SELECT 1 FROM accept_shape y
                                   WHERE y.graph_name = fa.graph_name AND y.type_name = fa.type_name
                                     AND y.field_name = x.field_name
                                     AND y.binding_type IS NOT DISTINCT FROM x.binding_type))
    OR EXISTS (SELECT 1 FROM accept_shape y
                WHERE y.graph_name = fa.graph_name AND y.type_name = fa.type_name
                  AND NOT EXISTS (SELECT 1 FROM accept_shape x
                                   WHERE x.graph_name = e.graph_name AND x.source_name = e.source_name
                                     AND x.source_line = e.source_line AND x.source_column = e.source_column
                                     AND x.field_name = y.field_name
                                     AND x.binding_type IS NOT DISTINCT FROM y.binding_type)))
UNION ALL
-- A connection below an accepting type, at any depth through the types its subtree reads, whether the
-- walk fetches its page or a @service returns it, does not yet read on the vouched connection: its
-- count and facets resolve the request's own. Refused at the @accept. Every other field below it, the
-- statement's own and a split query, a routine, a polymorphic field or a @service alike, reads on the
-- key the entity row hands down.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column, 'VOUCHER_ACCEPT_NOT_GENERATED' AS code,
       d.coordinate AS detail, 'entity-key-alternatives' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application d
  JOIN graphql_type_element i ON i.graph_name = d.graph_name AND i.type_name = d.coordinate
 WHERE d.graph_name = ?1 AND (d.directive_name = 'accept'
   -- A connection is a field @asConnection expands or one returning a connection type.
   AND EXISTS (SELECT 1 FROM accept_reach r
                 JOIN graphitron_field_target ft ON ft.graph_name = r.graph_name AND ft.type_name = r.type_name
                WHERE r.graph_name = d.graph_name AND r.accept_type = i.type_name
                  AND (EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                                WHERE cc.graph_name = ft.graph_name AND cc.type_name = ft.type_name
                                  AND cc.field_name = ft.field_name)
                       OR EXISTS (SELECT 1 FROM graphitron_connection c
                                   WHERE c.graph_name = ft.graph_name AND c.type_name = ft.target_type_name))))

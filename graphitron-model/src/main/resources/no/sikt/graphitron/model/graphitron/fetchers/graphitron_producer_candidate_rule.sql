-- Which kind of producer each field would be if anything reached it, the candidates
-- graphitron_producer_candidate stores: its one claim where it has exactly one, and otherwise what
-- its position and its target make it. A field with two claims is no candidate here and a defect
-- path-claims raises; @lookupKey with a root @routine is deferred and has no row either. Below the
-- root a @routine is a path step and no claim, so a split child with @lookupKey beside one is a
-- LOOKUP candidate, deferred by path-claims all the same.
-- A type a statement lands on is one with a table, resolved or written, which is one with a @table
-- application: whether @table names a table the catalog holds is its own defect, not a reason the
-- field runs something else, and a type graphitron_tabletype resolves is one whose @table it read.
-- Its one claim, where it has exactly one.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       MIN(c.kind) AS kind
  FROM graphitron_claim c
  JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
  JOIN graphitron_field f ON f.graph_name = c.graph_name AND f.coordinate = c.coordinate
 WHERE c.graph_name = ?1
 GROUP BY f.graph_name, f.type_name, f.field_name
HAVING COUNT(DISTINCT c.kind) = 1
   -- An upsert is claimed and refused at its entry, so it runs nothing yet, and a write whose verb
   -- the decode could not read runs nothing at all.
   AND MIN(c.kind) NOT IN ('UPSERT', 'WRITE')
UNION ALL
SELECT graph_name,
       type_name,
       field_name,
       kind
  FROM (
    SELECT f.graph_name, f.type_name, f.field_name,
           CASE
             -- node and nodes, by their signature: a query-root field returning the Node
             -- interface looks up the ids it is handed. A position and not a claim, so a written
             -- @service takes the field over rather than conflicting with it.
             WHEN f.named_type = 'Node' AND tt.kind = 'INTERFACE'
              AND EXISTS (SELECT 1 FROM graphql_root_operation q
                           WHERE q.graph_name = f.graph_name AND q.type_name = f.type_name
                             AND q.operation = 'QUERY')
               THEN 'LOOKUP'
             -- A query-root field with nothing written selects, where its target lands anywhere. A
             -- type a statement lands on is an object bound itself, or a union or interface with a
             -- bound participant. An interface's own @table does not land a statement: it is read per
             -- participant, so one with no bound participant has nothing to read.
             WHEN ro.operation = 'QUERY' THEN
               CASE WHEN (EXISTS (SELECT 1 FROM graphitron_directive_application b
                                    JOIN graphitron_type t ON t.graph_name = b.graph_name AND t.type_name = b.coordinate
                                   WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                                     AND b.directive_name = 'table'
                                     AND t.kind NOT IN ('INTERFACE', 'UNION'))
                          OR EXISTS (SELECT 1 FROM graphitron_type_member pm
                                       JOIN graphitron_directive_application b ON b.graph_name = pm.graph_name AND b.coordinate = pm.member_type_name
                                          AND b.directive_name = 'table'
                                      WHERE pm.graph_name = f.graph_name AND pm.container_name = ft.target_type_name))
                    THEN 'SELECT' END
             -- Any other root field runs only what is written on it.
             WHEN ro.operation IS NOT NULL THEN NULL
             WHEN EXISTS (SELECT 1 FROM graphitron_field_position fp
                           WHERE fp.graph_name = f.graph_name AND fp.type_name = f.type_name
                             AND fp.field_name = f.field_name AND fp.position = 'TOTAL_COUNT')
              AND EXISTS (
                    SELECT 1 FROM graphitron_field_target w
                     WHERE w.graph_name = f.graph_name AND w.wrapper_type_name = f.type_name)
               THEN 'COUNT'
             WHEN EXISTS (SELECT 1 FROM graphitron_field_position fp
                           WHERE fp.graph_name = f.graph_name AND fp.type_name = f.type_name
                             AND fp.field_name = f.field_name AND fp.position = 'FACETS')
              AND EXISTS (
                    SELECT 1 FROM graphitron_field_target w
                     WHERE w.graph_name = f.graph_name AND w.wrapper_type_name = f.type_name)
               THEN 'FACETS'
             -- The rest of a connection reads the page its producer made: the wrapper's and the
             -- edges' fields, nodes and Edge.node among them, run nothing of their own.
             WHEN EXISTS (SELECT 1 FROM graphitron_field_target w
                           WHERE w.graph_name = f.graph_name AND w.wrapper_type_name = f.type_name)
               OR (NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                                WHERE b.graph_name = f.graph_name AND b.type_name = f.type_name)
                   AND EXISTS (SELECT 1 FROM graphitron_field_target e
                                WHERE e.graph_name = f.graph_name AND e.target_type_name = f.type_name
                                  AND EXISTS (SELECT 1 FROM graphitron_field_target w
                                               WHERE w.graph_name = e.graph_name
                                                 AND w.wrapper_type_name = e.type_name)))
               THEN NULL
             -- The re-read on a payload's data field, over the keys its producer returned: a
             -- RECORDS row, which graphitron_payload_data_field states with this arm's condition.
             WHEN EXISTS (SELECT 1 FROM graphitron_payload_data_field d
                           WHERE d.graph_name = f.graph_name AND d.type_name = f.type_name
                             AND d.field_name = f.field_name AND d.kind = 'RECORDS')
               THEN 'LOOKUP'
             -- Taken out of the parent's statement: split, fanned out across tenants, a child
             -- connection, which is always split, routed by its parent row's tenant, written split
             -- or not, or guarded by a voucher where it reads a table-bound object's rows, read on the
             -- connection its parent's voucher keys; a guarded union or interface is not split, and the
             -- fetchers stage refuses it. A union or an interface with no table-bound participant lands
             -- nowhere, so it runs nothing and the field is left without one.
             WHEN (EXISTS (SELECT 1 FROM graphitron_directive_application s
                            WHERE s.graph_name = f.graph_name AND s.coordinate = f.coordinate
                              AND s.directive_name IN ('splitQuery', 'tenantFanOut'))
                   OR ft.wrapper_type_name IS NOT NULL
                   OR (EXISTS (SELECT 1 FROM graphitron_voucher_guard g
                                WHERE g.graph_name = f.graph_name AND g.coordinate = f.coordinate)
                       AND EXISTS (SELECT 1 FROM graphitron_directive_application b
                                     JOIN graphitron_type t ON t.graph_name = b.graph_name AND t.type_name = b.coordinate
                                    WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                                      AND b.directive_name = 'table' AND t.kind = 'OBJECT'))
                   OR EXISTS (SELECT 1 FROM graphitron_field_tenant_fan_out tf
                               WHERE tf.graph_name = f.graph_name AND tf.element_coordinate = f.coordinate
                                 AND tf.target_type = ft.target_type_name))
              AND (COALESCE(tt.kind, '') NOT IN ('INTERFACE', 'UNION')
                   OR (EXISTS (SELECT 1 FROM graphitron_directive_application b
                                 JOIN graphitron_type t ON t.graph_name = b.graph_name AND t.type_name = b.coordinate
                                WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                                  AND b.directive_name = 'table'
                                  AND t.kind NOT IN ('INTERFACE', 'UNION'))
                       OR EXISTS (SELECT 1 FROM graphitron_type_member pm
                                    JOIN graphitron_directive_application b ON b.graph_name = pm.graph_name AND b.coordinate = pm.member_type_name
                                       AND b.directive_name = 'table'
                                   WHERE pm.graph_name = f.graph_name AND pm.container_name = ft.target_type_name)))
               THEN 'SELECT'
             -- A union or an interface with a table-bound participant runs a statement of its own
             -- per participant, batched or not.
             WHEN tt.kind IN ('INTERFACE', 'UNION')
              AND (EXISTS (SELECT 1 FROM graphitron_directive_application b
                             JOIN graphitron_type t ON t.graph_name = b.graph_name AND t.type_name = b.coordinate
                            WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                              AND b.directive_name = 'table'
                              AND t.kind NOT IN ('INTERFACE', 'UNION'))
                   OR EXISTS (SELECT 1 FROM graphitron_type_member pm
                                JOIN graphitron_directive_application b ON b.graph_name = pm.graph_name AND b.coordinate = pm.member_type_name
                                   AND b.directive_name = 'table'
                               WHERE pm.graph_name = f.graph_name AND pm.container_name = ft.target_type_name))
               THEN 'SELECT'
             -- A table-bound child of a record-backed parent re-reads by the keys the object
             -- carries, a table's record or a key-shaped one: moving from a result back into the
             -- tables always refetches, never reading the handed record as the row.
             WHEN EXISTS (SELECT 1 FROM graphitron_directive_application b
                           WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                             AND b.directive_name = 'table')
              AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application b
                               WHERE b.graph_name = f.graph_name AND b.coordinate = f.type_name
                                 AND b.directive_name = 'table')
              AND EXISTS (SELECT 1 FROM graphitron_type_backing tb
                           WHERE tb.graph_name = f.graph_name AND tb.type_name = f.type_name
                             AND tb.declared_via IN ('PRODUCER', 'ACCESSOR'))
               THEN 'LOOKUP'
           END AS kind
      FROM graphitron_field f
      JOIN graphitron_type pt
        ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name AND pt.kind = 'OBJECT'
      JOIN graphitron_field_target ft
        ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
       AND ft.field_name = f.field_name
      LEFT JOIN graphitron_type tt
        ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
      -- The operation a root type serves; a type serving two answers with one.
      LEFT JOIN (SELECT r.graph_name, r.type_name, MIN(r.operation) AS operation
                   FROM graphql_root_operation r
                  WHERE r.graph_name = ?1
                  GROUP BY r.graph_name, r.type_name) ro
        ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
     -- Otherwise what its position and its target make it, where it has no claim.
     WHERE NOT EXISTS (SELECT 1 FROM graphitron_claim c
                         JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                        WHERE c.graph_name = ?1 AND c.graph_name = f.graph_name
                          AND c.coordinate = f.coordinate)
  ) unclaimed
 WHERE unclaimed.graph_name = ?1 AND (kind IS NOT NULL)

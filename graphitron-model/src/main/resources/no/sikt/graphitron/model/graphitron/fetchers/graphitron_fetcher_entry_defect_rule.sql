-- Where the messages of a graph go: the configured outbox table resolved against the catalog.
-- The @outbox applications of a field, stated once, each as the message its field's call writes.
-- The fetchers stage's own defects: what a write, an errors field, an outcome or a result's shape
-- breaks, and a field nothing fetches, decided from the producers, readers, errors fields, outcomes
-- and results the stage has just written. The detail is NULL; the code says why.
-- A field routed by its parent row's tenant and written inline, at the field, a @service and a child
-- connection being split already: it is a producer of its own, grouping its parents by the tenant they name, which the generator emits only split until its
-- producer is emitted from the store.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'TENANT_FAN_OUT_INLINE_UNSUPPORTED' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field_tenant_fan_out tf
  JOIN graphql_ast_element_entry el
    ON el.graph_name = tf.graph_name AND el.coordinate = tf.element_coordinate
  JOIN graphitron_field f ON f.graph_name = tf.graph_name AND f.coordinate = tf.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE tf.graph_name = ?1 AND (ft.wrapper_type_name IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application s
                    WHERE s.graph_name = tf.graph_name AND s.coordinate = tf.element_coordinate
                      AND s.directive_name IN ('splitQuery', 'service')))
UNION ALL
-- A @tenantFanOut on a field a @service answers, at the marker, root or child and whatever the graph
-- configures: the marker reads every tenant the request may see with a statement graphitron writes,
-- and a service is one call on one connection, which no frame runs once per tenant yet. Refused so
-- the marker is never taken as a route a service does not run on.
-- And one on a field with a @lookupKey argument, root or child alike, TENANT_FAN_OUT_ON_LOOKUP: a
-- lookup answers one row per key, and read once per tenant it answers up to one per tenant per key.
-- Keyed on the argument rather than the LOOKUP producer, which a table-bound child of a record-backed
-- parent is too. One arm for both, the rule's chain being as deep as it may nest.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_producer p
                          WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                            AND p.field_name = f.field_name AND p.kind = 'SERVICE')
            THEN 'TENANT_FAN_OUT_ON_SERVICE' ELSE 'TENANT_FAN_OUT_ON_LOOKUP' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'tenantFanOut'
   AND (EXISTS (SELECT 1 FROM graphitron_producer p
                 WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                   AND p.field_name = f.field_name AND p.kind = 'SERVICE')
        OR EXISTS (SELECT 1 FROM graphitron_argument a
                     JOIN graphitron_directive_application k
                       ON k.graph_name = a.graph_name AND k.coordinate = a.coordinate
                      AND k.directive_name = 'lookupKey'
                    WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                      AND a.field_name = f.field_name)))
UNION ALL
-- A paginated return on an insert, update or delete, at its @mutation: the write's rows are re-read
-- by the keys it returned, which is not a page, as a @routine write's are.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONNECTION_RETURN' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
  JOIN graphitron_connection ce
    ON ce.graph_name = f.graph_name AND ce.type_name = f.named_type
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation' AND da.ordinal = 0 AND da.source_name IS NOT NULL)
UNION ALL
-- A type a result reaches as a row and as an object, at its declarations: one kind per field is the
-- rule, and every field of the type would be fetched both ways. A row beside an object of classes
-- graphitron reads by accessor is the one mix it serves, each field dispatching on which it was
-- handed; an object of no class is not, and neither is an object whose class is a jOOQ record of any
-- catalog (code_graph_class.is_jooq_record), the graph's own tables' records among them, since the
-- fetcher takes any Record it is handed for the row. A class whose chain leaves what the graph reads
-- is CLASS_SUPERTYPE_NOT_READ's below. Two objects break it too: a write's payload, which graphitron
-- builds and holds no class, returned by a @service as well, whose object is a class of its own, so
-- the payload's fields would read two different objects. Where the type is also a row, the mix above
-- is what is judged.
-- Each declaration is tested by its own graph and name, every read keyed on both, rather than joined to
-- a derived list of the conflicting types, which H2 re-evaluated per declaration once the stage's graph
-- filter was pushed in, or tested against the list, whose own reads then narrowed to no graph.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'RESULT_SHAPES_CONFLICT' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_ast_type_declaration_entry d
 WHERE d.graph_name = ?1 AND (((SELECT COUNT(*) FROM graphitron_result r
          WHERE r.graph_name = d.graph_name AND r.type_name = d.name) > 1
        AND NOT (EXISTS (SELECT 1 FROM graphitron_result_class rc
                          WHERE rc.graph_name = d.graph_name AND rc.type_name = d.name)
                 AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                                   JOIN code_graph_class k
                                     ON k.graph_name = rc.graph_name AND k.class_name = rc.class_name
                                  WHERE rc.graph_name = d.graph_name AND rc.type_name = d.name
                                    AND k.is_jooq_record = TRUE)))
    OR (EXISTS (SELECT 1 FROM graphitron_field wf
                  JOIN graphitron_producer w
                    ON w.graph_name = wf.graph_name AND w.type_name = wf.type_name AND w.field_name = wf.field_name
                 WHERE wf.graph_name = d.graph_name AND wf.named_type = d.name
                   AND w.kind IN ('INSERT', 'UPDATE', 'DELETE'))
        AND EXISTS (SELECT 1 FROM graphitron_field sf
                      JOIN graphitron_producer sp
                        ON sp.graph_name = sf.graph_name AND sp.type_name = sf.type_name
                       AND sp.field_name = sf.field_name
                     WHERE sf.graph_name = d.graph_name AND sf.named_type = d.name AND sp.kind = 'SERVICE')
        AND EXISTS (SELECT 1 FROM graphitron_result_class rc
                     WHERE rc.graph_name = d.graph_name AND rc.type_name = d.name)
        AND NOT EXISTS (SELECT 1 FROM graphitron_result x
                         WHERE x.graph_name = d.graph_name AND x.type_name = d.name AND x.shape = 'ROW')))
UNION ALL
-- A producer handing over an object of a class whose supertype chain reaches a class the graph reads
-- no copy of, at the field: whether the object's fields are read through the Record API or by its
-- getters turns on whether the class is a jOOQ record, which code_graph_class cannot say for it. The
-- detail is the least such supertype name, the one the classpath lacks. A class the graph reads no
-- copy of at all has no row there and is not judged here. One row per field, however many classes
-- its type holds.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'CLASS_SUPERTYPE_NOT_READ' AS code, MIN(k.unread_supertype_name) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_producer p
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_result_class rc
    ON rc.graph_name = ft.graph_name AND rc.type_name = ft.target_type_name
  JOIN code_graph_class k
    ON k.graph_name = rc.graph_name AND k.class_name = rc.class_name
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND (k.is_jooq_record IS NULL)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A field nothing fetches, at its declaration: a query or mutation root field, or a field of a type
-- holding one result, with neither a producer nor a reader. A field claiming two kinds or an upsert,
-- the fields of a type holding two shapes, and a field returning a type nobody declared carry their
-- own defect instead.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'FIELD_WITHOUT_FETCHER' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field f
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE f.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM graphql_root_operation ro
                 WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                   AND ro.operation IN ('QUERY', 'MUTATION'))
        OR (SELECT COUNT(*) FROM graphitron_result r
             WHERE r.graph_name = f.graph_name AND r.type_name = f.type_name) = 1)
   AND NOT EXISTS (SELECT 1 FROM graphitron_fetcher fe
                    WHERE fe.graph_name = f.graph_name AND fe.type_name = f.type_name
                      AND fe.field_name = f.field_name)
   AND (SELECT COUNT(DISTINCT c.kind) FROM graphitron_claim c
         JOIN graphitron_claim_kind k ON k.kind = c.kind AND k.family = 'PRODUCER'
         WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate) < 2
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim c
                      JOIN graphitron_claim_kind k ON k.kind = c.kind AND k.family = 'PRODUCER'
                    WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate
                      AND c.kind IN ('UPSERT', 'WRITE')))
UNION ALL
-- A @splitQuery on a field returning a table-bound type where its rows arrive from a query of their
-- own anyway, at the written @splitQuery: under a type a Java object backs, whose record is handed to
-- the field, which opens a DataLoader-backed scope of its own; and on a payload's data field, which
-- re-reads its producer's records by their keys. The directive changes nothing there and is admitted
-- with this warning (Alf, 2026-11-19). The object's parent holds an instance of a class
-- (graphitron_result_class), and only that: a type graphitron also reads as a row elsewhere is no such
-- parent. A field with its own @service or @routine is a producer of its own, and its @splitQuery is
-- that producer's.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SPLIT_QUERY_REDUNDANT' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'splitQuery' AND da.origin = 'AUTHORED' AND da.source_name IS NOT NULL
   AND ft.wrapper_type_name IS NULL
   AND (EXISTS (SELECT 1 FROM graphitron_result_class rc
                 WHERE rc.graph_name = f.graph_name AND rc.type_name = f.type_name)
        AND NOT EXISTS (SELECT 1 FROM graphitron_result r
                         WHERE r.graph_name = f.graph_name AND r.type_name = f.type_name
                           AND r.shape = 'ROW')
        OR EXISTS (SELECT 1 FROM graphitron_payload_data_field pd
                    WHERE pd.graph_name = f.graph_name AND pd.type_name = f.type_name
                      AND pd.field_name = f.field_name AND pd.kind = 'RECORDS'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = da.graph_name AND p.coordinate = da.coordinate
                      AND p.directive_name IN ('service', 'routine')))
UNION ALL
-- A @splitQuery on a child connection, at the written @splitQuery: each parent pages its own rows,
-- which one statement shared with the parent cannot do, so a child connection is fetched in a query of
-- its own whether the directive is written or not (Alf, 2026-11-25). The directive changes nothing
-- there and is admitted with this warning. The target is read off the field's target alone, so a
-- function's result type bound to no table is reached as a table's is. A field with its own @service
-- is a producer of its own and its @splitQuery is that producer's; a @routine's child connection is
-- split all the same. The arm above leaves connections to this one.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SPLIT_QUERY_REDUNDANT' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'splitQuery' AND da.origin = 'AUTHORED' AND da.source_name IS NOT NULL
   AND ft.wrapper_type_name IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = ft.graph_name AND ro.type_name = ft.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = da.graph_name AND p.coordinate = da.coordinate
                      AND p.directive_name = 'service'))

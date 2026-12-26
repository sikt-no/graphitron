-- Where the messages of a graph go: the configured outbox table resolved against the catalog.
-- The @outbox applications of a field, stated once, each as the message its field's call writes.
-- The fetchers stage's own defects: what a write, an errors field, an outcome or a result's shape
-- breaks, and a field nothing fetches, decided from the producers, readers, errors fields, outcomes
-- and results the stage has just written. The detail is NULL; the code says why.
-- A field routed by its parent row's tenant and written inline, at the field, a @service and a child
-- connection being split already: it is a producer of its own, grouping its parents by the tenant they name, which the generator emits only split until its
-- producer is emitted from the store.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'TENANT_FAN_OUT_INLINE_UNSUPPORTED' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_field_tenant_fan_out tf
  JOIN graphql_ast_element_entry el
    ON el.graph_name = tf.graph_name AND el.coordinate = tf.element_coordinate
  JOIN graphitron_field f ON f.graph_name = tf.graph_name AND f.coordinate = tf.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE tf.graph_name = ?1 AND (ft.wrapper_type_name IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored s
                    WHERE s.graph_name = tf.graph_name AND s.coordinate = tf.element_coordinate
                      AND s.directive_name IN ('splitQuery', 'service')))
UNION ALL
-- A @tenantFanOut on a field a @service answers, at the marker, root or child and whatever the graph
-- configures: the marker reads every tenant the request may see with a statement graphitron writes,
-- and a service is one call on one connection, which no frame runs once per tenant yet. Refused so
-- the marker is never taken as a route a service does not run on. A @mutation insert, update or delete is
-- one statement on the one connection its input routes it to, and is refused beside it under the same
-- code: a write fanned out over every tenant the request may see is not generated.
-- And one on a field with a @lookupKey argument, root or child alike, TENANT_FAN_OUT_ON_LOOKUP: a
-- lookup answers one row per key, and read once per tenant it answers up to one per tenant per key.
-- Keyed on the argument rather than the LOOKUP producer, which a table-bound child of a record-backed
-- parent is too. One arm for both, the rule's chain being as deep as it may nest.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_producer p
                          WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                            AND p.field_name = f.field_name AND p.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE'))
            THEN 'TENANT_FAN_OUT_ON_SERVICE' ELSE 'TENANT_FAN_OUT_ON_LOOKUP' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'tenantFanOut'
   AND (EXISTS (SELECT 1 FROM graphitron_producer p
                 WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                   AND p.field_name = f.field_name AND p.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE'))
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
       'CONNECTION_RETURN' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
  JOIN graphitron_connection ce
    ON ce.graph_name = f.graph_name AND ce.type_name = f.named_type
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation')
UNION ALL
-- A type a result reaches as a row and as an object, at its declarations: one kind per field is the
-- rule, and every field of the type would be fetched both ways. A row beside an object of classes
-- graphitron reads by accessor is the one mix it serves, each field dispatching on which it was
-- handed; an object of no class is not, and neither is an object whose class is a jOOQ record of any
-- catalog (code_classpath_class.is_jooq_record), the graph's own tables' records among them, since the
-- fetcher takes any Record it is handed for the row. A class whose chain leaves what the graph reads
-- is CLASS_SUPERTYPE_NOT_READ's below. Two producers break it too: a write's payload, holding the
-- records of the table the write writes, returned by a @service as well, whose object is a class of its
-- own: the payload's fields are rendered once, for the write or for the service, and
-- graphitron_result_class names no class for the write's records to tell the two apart by. Where the
-- type is also a row, the mix above is what is judged. And an object of no table a root insert,
-- update, delete or routine hands its records to, returned by a field another producer fetches as
-- well: the store renders its fields as children of the records those root producers hand, each
-- field's fetcher picking the occurrence it is reached through, and a field reached through another
-- producer has no occurrence there to pick. A field no producer fetches is FIELD_WITHOUT_FETCHER's.
-- A type only @construct fields return is not judged: its fields read the slots the construct fills,
-- one type each across every parent (graphitron_construct_component), so only the construct field sees
-- what its parent hands it, and a construct field handed both a row and an object is
-- CONSTRUCT_SOURCE_UNSUPPORTED's.
-- Each declaration is tested by its own graph and name, every read keyed on both, rather than joined to
-- a derived list of the conflicting types, which H2 re-evaluated per declaration once the stage's graph
-- filter was pushed in, or tested against the list, whose own reads then narrowed to no graph.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'RESULT_SHAPES_CONFLICT' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
  FROM graphql_ast_type_declaration_entry d
 WHERE d.graph_name = ?1 AND (((SELECT COUNT(*) FROM graphitron_result r
          WHERE r.graph_name = d.graph_name AND r.type_name = d.name) > 1
        AND NOT (EXISTS (SELECT 1 FROM graphitron_constructed_type ct
                         WHERE ct.graph_name = d.graph_name AND ct.type_name = d.name)
                 AND NOT EXISTS (SELECT 1 FROM graphitron_field nf
                                  WHERE nf.graph_name = d.graph_name AND nf.named_type = d.name
                                    AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim oc
                                                     WHERE oc.graph_name = nf.graph_name
                                                       AND oc.coordinate = nf.coordinate
                                                       AND oc.kind = 'CONSTRUCT')))
        AND NOT (EXISTS (SELECT 1 FROM graphitron_result_class rc
                          WHERE rc.graph_name = d.graph_name AND rc.type_name = d.name)
                 AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                                   JOIN code_classpath_class k
                                     ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND k.class_name = rc.class_name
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
                         WHERE x.graph_name = d.graph_name AND x.type_name = d.name AND x.shape = 'ROW'))
    OR (EXISTS (SELECT 1 FROM graphitron_field hf
                  JOIN graphitron_producer hp
                    ON hp.graph_name = hf.graph_name AND hp.type_name = hf.type_name
                   AND hp.field_name = hf.field_name AND hp.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
                  JOIN graphql_root_operation hr
                    ON hr.graph_name = hf.graph_name AND hr.type_name = hf.type_name
                 WHERE hf.graph_name = d.graph_name AND hf.named_type = d.name)
        AND EXISTS (SELECT 1 FROM graphitron_result ho
                     WHERE ho.graph_name = d.graph_name AND ho.type_name = d.name AND ho.shape = 'OBJECT')
        AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ht
                         WHERE ht.graph_name = d.graph_name AND ht.type_name = d.name)
        AND EXISTS (SELECT 1 FROM graphitron_field xf
                      JOIN graphitron_producer xp
                        ON xp.graph_name = xf.graph_name AND xp.type_name = xf.type_name
                       AND xp.field_name = xf.field_name
                     WHERE xf.graph_name = d.graph_name AND xf.named_type = d.name
                       AND NOT (xp.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
                                AND EXISTS (SELECT 1 FROM graphql_root_operation xr
                                             WHERE xr.graph_name = xf.graph_name
                                               AND xr.type_name = xf.type_name)))))
UNION ALL
-- A producer handing over an object of a class whose supertype chain reaches a class the graph reads
-- no copy of, at the field: whether the object's fields are read through the Record API or by its
-- getters turns on whether the class is a jOOQ record, which code_classpath_class cannot say for it. The
-- detail is the least such supertype name, the one the classpath lacks. A class the graph reads no
-- copy of at all has no row there and is not judged here. One row per field, however many classes
-- its type holds.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'CLASS_SUPERTYPE_NOT_READ' AS code, MIN(k.unread_supertype_name) AS detail, 'fetchers' AS stage
  FROM graphitron_producer p
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_result_class rc
    ON rc.graph_name = ft.graph_name AND rc.type_name = ft.target_type_name
  JOIN code_classpath_class k
    ON k.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND k.class_name = rc.class_name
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
       'FIELD_WITHOUT_FETCHER' AS code, CAST(NULL AS VARCHAR) AS detail, 'fetchers' AS stage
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
-- A field marker on a field no split can take: no table-bound target, a scalar read off the entity's
-- own row say, which has no query of its own to read it on the connection the voucher keys. Reported at
-- the marker; a union, an interface or a @service of its own is the deferral below instead. A marker the
-- vouchers stage refuses (non-null, no @accept, both modes) may draw this one too.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_NOT_SPLITTABLE',
       g.coordinate, 'fetchers'
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphitron_directive_application_authored s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher'
 WHERE g.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_candidate c
                    WHERE c.graph_name = f.graph_name AND c.type_name = f.type_name
                      AND c.field_name = f.field_name AND c.kind IN ('SELECT', 'LOOKUP'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_target ft
                     JOIN graphitron_type t ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
                    WHERE ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                      AND ft.field_name = f.field_name AND t.kind IN ('INTERFACE', 'UNION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_candidate c
                    WHERE c.graph_name = f.graph_name AND c.type_name = f.type_name
                      AND c.field_name = f.field_name AND c.kind = 'SERVICE')
UNION ALL
-- A field marker on a field graphitron does not yet read on the connection the voucher keys: one
-- returning a union or an interface, whose participants run statements of their own, or one a @service
-- of its own answers, whose call the voucher does not reach. A connection over an interface a
-- discriminator tells apart on a table of its own is read by the store's keyed page and its lookups,
-- every statement on the connection the voucher keys, so it is not refused here; one the page does not
-- take is refused by the occurrence-routes stage, where the facts deciding that are written. Reported
-- at the marker, whatever else the vouchers stage refuses there.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column, 'VOUCHER_GUARD_TARGET_UNSUPPORTED',
       g.coordinate, 'fetchers'
  FROM graphitron_voucher_guard g
  JOIN graphitron_field f ON f.graph_name = g.graph_name AND f.coordinate = g.coordinate
  JOIN graphitron_directive_application_authored s
    ON s.graph_name = g.graph_name AND s.coordinate = g.coordinate
   AND s.directive_name = 'requiresVoucher'
 WHERE g.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_field_target ft
                  JOIN graphitron_type t ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
                 WHERE ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                   AND ft.field_name = f.field_name AND t.kind IN ('INTERFACE', 'UNION')
                   AND NOT (t.kind = 'INTERFACE' AND ft.wrapper_type_name IS NOT NULL
                            AND EXISTS (SELECT 1 FROM graphitron_table_shaped_type it
                                         WHERE it.graph_name = t.graph_name AND it.type_name = t.type_name)
                            AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                                         WHERE d.graph_name = t.graph_name AND d.coordinate = t.type_name
                                           AND d.directive_name = 'discriminate')))
        OR EXISTS (SELECT 1 FROM graphitron_producer_candidate c
                    WHERE c.graph_name = f.graph_name AND c.type_name = f.type_name
                      AND c.field_name = f.field_name AND c.kind = 'SERVICE'))

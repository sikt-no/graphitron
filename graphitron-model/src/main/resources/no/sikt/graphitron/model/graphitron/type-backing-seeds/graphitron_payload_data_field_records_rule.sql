-- The RECORDS fields a payload's producer hands its values down to, staged and merged before the
-- OBJECT and NODE_ID ones: a field has one data-field kind, and a passthrough candidate the re-read
-- takes is RECORDS, which graphitron_payload_data_field_rule reads off these rows.
-- graphitron_producer_candidate_rule's re-read arm, each field for which it yields LOOKUP: a field of
-- a type with no table of its own that a write, a routine or a service returns, that field holding no
-- other producer claim, and the field's target bound: a type a statement lands on, one with a @table
-- application, resolved or not.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       'RECORDS' AS kind
  FROM graphitron_field f
  JOIN graphitron_type pt
    ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name AND pt.kind = 'OBJECT'
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
   AND ft.field_name = f.field_name
 WHERE f.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_field_target pf
                 JOIN graphitron_field pff
                   ON pff.graph_name = pf.graph_name AND pff.type_name = pf.type_name
                  AND pff.field_name = pf.field_name
                 JOIN graphitron_claim pc
                   ON pc.graph_name = pff.graph_name AND pc.coordinate = pff.coordinate
                  AND pc.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE')
                 JOIN graphitron_claim_kind pck ON pck.kind = pc.kind AND pck.family = 'PRODUCER'
                WHERE pf.graph_name = f.graph_name AND pf.target_type_name = f.type_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_claim pc2
                                    JOIN graphitron_claim_kind pck2
                                      ON pck2.kind = pc2.kind AND pck2.family = 'PRODUCER'
                                   WHERE pc2.graph_name = pc.graph_name
                                     AND pc2.coordinate = pc.coordinate
                                     AND pc2.kind <> pc.kind))
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type pb
                    WHERE pb.graph_name = f.graph_name AND pb.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM graphitron_directive_application b
                WHERE b.graph_name = f.graph_name AND b.coordinate = ft.target_type_name
                  AND b.directive_name = 'table')
   -- Where the arm is reached at all: the producer rule asks only of a field with no producer
   -- claim of its own, and the arms ahead of it take a root type's fields and a connection's
   -- wrapper's and edges' fields.
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim c
                     JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                    WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_target w
                    WHERE w.graph_name = f.graph_name AND w.wrapper_type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_target e
                    WHERE e.graph_name = f.graph_name AND e.target_type_name = f.type_name
                      AND EXISTS (SELECT 1 FROM graphitron_field_target w
                                   WHERE w.graph_name = e.graph_name
                                     AND w.wrapper_type_name = e.type_name)))

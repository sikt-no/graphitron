-- The fields a payload's producer hands its values down to, each kind stating the condition of the
-- reader it was taken from. A payload with two such fields has a row for each; a reader wanting
-- exactly one counts.
-- A type a statement lands on, resolved or written, as graphitron_producer_candidate_rule's bound
-- states it.
WITH bound (graph_name, type_name) AS (
  SELECT graph_name, type_name FROM graphitron_tabletype
 WHERE graphitron_tabletype.graph_name = ?1
  UNION
  SELECT graph_name, coordinate FROM graphitron_directive_application WHERE graphitron_directive_application.graph_name = ?1 AND (directive_name = 'table')
),
-- graphitron_type_backing_rule's passthrough, its payload: an object type carrying no @table that a
-- field holding a write's, a routine's or a service's claim returns, not through a connection.
payload (graph_name, type_name) AS (
  SELECT DISTINCT pf.graph_name, pf.target_type_name
    FROM graphitron_field_target pf
    JOIN graphitron_field pff
      ON pff.graph_name = pf.graph_name AND pff.type_name = pf.type_name
     AND pff.field_name = pf.field_name
    JOIN graphitron_claim pc
      ON pc.graph_name = pff.graph_name AND pc.coordinate = pff.coordinate
     AND pc.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE')
   WHERE pf.graph_name = ?1 AND (pf.wrapper_type_name IS NULL
     AND EXISTS (SELECT 1 FROM graphitron_type pt
                  WHERE pt.graph_name = pf.graph_name AND pt.type_name = pf.target_type_name
                    AND pt.kind = 'OBJECT')
     AND NOT EXISTS (SELECT 1 FROM graphql_directive_application te
                      WHERE te.graph_name = pf.graph_name AND te.coordinate = pf.target_type_name
                        AND te.directive_name = 'table'))
)
-- graphitron_producer_candidate_rule's re-read arm, each field for which it yields LOOKUP: a field of
-- a type with no table of its own that a write, a routine or a service returns, that field holding no
-- other producer claim, and the field's target bound.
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                    WHERE pb.graph_name = f.graph_name AND pb.type_name = f.type_name)
   AND EXISTS (SELECT 1 FROM bound b
                WHERE b.graph_name = f.graph_name AND b.type_name = ft.target_type_name)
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
UNION ALL
-- graphitron_type_backing_rule's passthrough, its candidate data field: a payload's field whose type
-- is an object carrying no @table. Which of these the passthrough takes, the one a service's class
-- has no member for, is the passthrough's own. A field the re-read arm takes is RECORDS instead: its
-- target is bound to a table, resolved or minted, with no @table written, so the producer rule already
-- re-reads it by key, and a field has one data-field kind, the one its rows are read by.
SELECT d.graph_name,
       d.type_name,
       d.field_name,
       'OBJECT' AS kind
  FROM payload p
  JOIN graphitron_field_target d
    ON d.graph_name = p.graph_name AND d.type_name = p.type_name
 WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type dt
                WHERE dt.graph_name = d.graph_name AND dt.type_name = d.target_type_name
                  AND dt.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application te
                    WHERE te.graph_name = d.graph_name AND te.coordinate = d.target_type_name
                      AND te.directive_name = 'table')
   -- A field the re-read arm takes.
   AND NOT EXISTS (SELECT 1
                    FROM graphitron_field f
                    JOIN graphitron_type pt
                      ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name AND pt.kind = 'OBJECT'
                    JOIN graphitron_field_target ft
                      ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                     AND ft.field_name = f.field_name
                   WHERE f.graph_name = d.graph_name AND f.type_name = d.type_name
                     AND f.field_name = d.field_name AND (EXISTS (SELECT 1 FROM graphitron_field_target pf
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
                     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                                      WHERE pb.graph_name = f.graph_name AND pb.type_name = f.type_name)
                     AND EXISTS (SELECT 1 FROM bound b
                                  WHERE b.graph_name = f.graph_name AND b.type_name = ft.target_type_name)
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
                                                       AND w.wrapper_type_name = e.type_name)))))
UNION ALL
-- An ID a payload's producer encodes its records' keys into: a payload's field of named type ID
-- carrying @nodeId, as its NODE_ID binding claim states. An id with no @nodeId written has no claim.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       'NODE_ID' AS kind
  FROM payload p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name
 WHERE p.graph_name = ?1 AND (f.named_type = 'ID'
   AND EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                WHERE bc.graph_name = f.graph_name AND bc.coordinate = f.coordinate
                  AND bc.kind = 'NODE_ID'))

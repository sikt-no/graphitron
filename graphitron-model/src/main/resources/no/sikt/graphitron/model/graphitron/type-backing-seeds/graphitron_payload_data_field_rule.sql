-- The fields a payload's producer hands its values down to, each kind stating the condition of the
-- reader it was taken from. A payload with two such fields has a row for each; a reader wanting
-- exactly one counts. The RECORDS fields are graphitron_payload_data_field_records_rule's, merged
-- before this rule runs; these are the OBJECT and NODE_ID ones.
-- graphitron_type_backing_rule's passthrough, its candidate data field: a field of a
-- graphitron_payload_type whose type is an object carrying no @table. Which of these the passthrough
-- takes, the one a service's class has no member for, is the passthrough's own. A field the re-read
-- arm takes is RECORDS instead: its target is bound to a table, resolved or minted, with no @table
-- written, so the producer rule already re-reads it by key, and a field has one data-field kind, the
-- one its rows are read by.
SELECT d.graph_name,
       d.type_name,
       d.field_name,
       'OBJECT' AS kind
  FROM graphitron_payload_type p
  JOIN graphitron_field_target d
    ON d.graph_name = p.graph_name AND d.type_name = p.type_name
 WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type dt
                WHERE dt.graph_name = d.graph_name AND dt.type_name = d.target_type_name
                  AND dt.kind = 'OBJECT')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application te
                    WHERE te.graph_name = d.graph_name AND te.coordinate = d.target_type_name
                      AND te.directive_name = 'table')
   -- A @construct field builds its object from its parent's values, so its type is no data element the
   -- producer's object passes through to, whatever members the class has.
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                    WHERE bc.graph_name = d.graph_name AND bc.coordinate = d.type_name || '.' || d.field_name
                      AND bc.kind = 'CONSTRUCT')
   -- A field the re-read arm takes, written ahead of this rule.
   AND NOT EXISTS (SELECT 1 FROM graphitron_payload_data_field r
                    WHERE r.graph_name = d.graph_name AND r.type_name = d.type_name
                      AND r.field_name = d.field_name AND r.kind = 'RECORDS'))
UNION ALL
-- An ID a payload's producer encodes its records' keys into: a field of a graphitron_payload_type of
-- named type ID carrying @nodeId, as its NODE_ID binding claim states. An id with no @nodeId written
-- has no claim.
SELECT f.graph_name,
       f.type_name,
       f.field_name,
       'NODE_ID' AS kind
  FROM graphitron_payload_type p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name
 WHERE p.graph_name = ?1 AND (f.named_type = 'ID'
   AND EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                WHERE bc.graph_name = f.graph_name AND bc.coordinate = f.coordinate
                  AND bc.kind = 'NODE_ID'))

-- Single lookup defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect for a lookup below the root that returns one value and is read in a query of
-- its own with no @splitQuery written. For example actorByKey(actor_id: Int! @lookupKey): Actor on the
-- type of a film's record a @service hands over gives one LOOKUP_SINGLE_SPLIT_UNSUPPORTED row at the
-- field.
--
-- The batched lookup answering one value per parent is not generated yet, whatever puts the field in a
-- query of its own: a record a @service or an @externalField handed over, which no statement of
-- graphitron's selected, or a voucher the field is guarded by. Under a row its parent's
-- query selects the value is read inline. A written @splitQuery is the field-targets stage's, records a
-- member hands over, or several a producer does, LOOKUP_KEY_UNDER_OBJECT's, a return over participants LOOKUP_KEY_ON_UNBOUND_TYPE's or
-- LOOKUP_DISCRIMINATED_UNSUPPORTED's, a lookup over a routine's rows ROUTINE_LOOKUP_DEFERRED's, one read
-- once per tenant TENANT_FAN_OUT_ON_LOOKUP's, one on a write's payload WRITE_DATA_FIELD_DIRECTIVE's and one
-- on a routine's LOOKUP_KEY_UNDER_OBJECT's or MANY_KEYS_INTO_ONE's, a routine's rows being many.
-- At the field, once however many places it is reached at, the detail the type returned.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_SINGLE_SPLIT_UNSUPPORTED' AS code, f.named_type AS detail, 'occurrence-lookup-keys' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate AND r.shape = 'SINGLE_RECORD'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                      AND d.directive_name IN ('splitQuery', 'routine', 'tenantFanOut'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer w
                    WHERE w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate
                      AND w.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = p.graph_name AND k.coordinate = p.coordinate
                      AND (k.read = 'ACCESSOR' OR k.arity = 'MANY'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate)

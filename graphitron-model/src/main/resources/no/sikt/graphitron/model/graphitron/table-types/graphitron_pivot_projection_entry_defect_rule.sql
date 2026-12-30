-- Pivot defect rule: the rows the table-types stage writes into graphitron_entry_defect for a pivot's
-- projection type and its slots, which are judged only where the type is no table's. For example a slot
-- declared String! on the type a @pivot field returns gives one PIVOT_SLOT_NON_NULL row at the slot.
-- A field with a @service is left alone, the two being a CLAIMS_CONFLICT.
-- A pivot returning a type that is a table's row or an @error, at the field: its fields read that row
-- or that exception, and a slot reads an aggregate. A type a @service also hands back is no such type,
-- its fields being read off whichever object or row reached them. Beside a @routine on the
-- field itself the two are a CLAIMS_CONFLICT. The detail is the type.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_PROJECTION_BOUND' AS code, f.named_type AS detail, 'table-types' AS stage
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                 WHERE ts.graph_name = t.graph_name AND ts.type_name = t.type_name)
        OR EXISTS (SELECT 1 FROM graphql_directive_application de
                    WHERE de.graph_name = t.graph_name AND de.coordinate = t.type_name
                      AND de.directive_name = 'error'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application ro
                    WHERE ro.graph_name = d.graph_name AND ro.coordinate = d.coordinate
                      AND ro.directive_name = 'routine')
UNION ALL
-- A slot of a pivot's projection type that is non-null, at the slot: no row may carry its token, and its
-- aggregate is null then. Reported once however many pivots return the type, the detail the least of
-- their fields. The type itself is no defect where only a nesting field reaches it.
SELECT s.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_SLOT_NON_NULL', MIN(d.coordinate), 'table-types'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field s ON s.graph_name = t.graph_name AND s.type_name = t.type_name AND s.non_null
  JOIN graphql_ast_element_entry el ON el.graph_name = s.graph_name AND el.coordinate = s.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = t.graph_name AND ts.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application de
                    WHERE de.graph_name = t.graph_name AND de.coordinate = t.type_name
                      AND de.directive_name = 'error')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
 GROUP BY s.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A slot that is a list, or of a type that is no scalar, at the slot: each slot is one aggregate of the
-- pivot's value column. Reported once, the detail as above.
SELECT s.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_SLOT_NOT_SCALAR', MIN(d.coordinate), 'table-types'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field s ON s.graph_name = t.graph_name AND s.type_name = t.type_name
  JOIN graphitron_type st ON st.graph_name = s.graph_name AND st.type_name = s.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = s.graph_name AND el.coordinate = s.coordinate
 WHERE p.graph_name = ?1 AND (s.is_list OR st.kind <> 'SCALAR')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = t.graph_name AND ts.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application de
                    WHERE de.graph_name = t.graph_name AND de.coordinate = t.type_name
                      AND de.directive_name = 'error')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
 GROUP BY s.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- Slots of one projection type declared as different scalars, at every slot, so the report depends on
-- no order: every slot reads the pivot's one value column. A slot that is no single scalar is the arm
-- above's and is not counted. The detail is the slot and its scalar.
SELECT s.graph_name, el.source_name, el.source_line, el.source_column,
       'PIVOT_SLOT_TYPES_DIFFER', MIN(s.field_name || ': ' || s.named_type), 'table-types'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field s ON s.graph_name = t.graph_name AND s.type_name = t.type_name AND NOT s.is_list
  JOIN graphitron_type st ON st.graph_name = s.graph_name AND st.type_name = s.named_type AND st.kind = 'SCALAR'
  JOIN graphql_ast_element_entry el ON el.graph_name = s.graph_name AND el.coordinate = s.coordinate
 WHERE p.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_field o
                 JOIN graphitron_type ot
                   ON ot.graph_name = o.graph_name AND ot.type_name = o.named_type AND ot.kind = 'SCALAR'
                WHERE o.graph_name = s.graph_name AND o.type_name = s.type_name AND NOT o.is_list
                  AND o.named_type <> s.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = t.graph_name AND ts.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application de
                    WHERE de.graph_name = t.graph_name AND de.coordinate = t.type_name
                      AND de.directive_name = 'error')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
 GROUP BY s.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A slot carrying a graphitron directive that says what it reads, how it is fetched or what guards it,
-- at the directive: a slot reads the pivot's aggregate, so nothing would act on it. @field is none of these,
-- naming only the name the slot is read by. Each application once, however many pivots return the
-- type; the detail is the least of their fields.
SELECT s.graph_name, sd.source_name, sd.source_line, sd.source_column,
       'PIVOT_SLOT_DIRECTIVE', MIN(d.coordinate), 'table-types'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_field f ON f.graph_name = d.graph_name AND f.coordinate = d.coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field s ON s.graph_name = t.graph_name AND s.type_name = t.type_name
  JOIN graphql_directive_application sd
    ON sd.graph_name = s.graph_name AND sd.coordinate = s.coordinate
   AND sd.directive_name IN ('asConnection', 'condition', 'construct', 'defaultOrder', 'externalField',
                             'mutation', 'nodeId', 'outbox', 'pivot', 'reference', 'referenceFor',
                             'requiresVoucher', 'routine', 'service', 'splitQuery', 'tenantFanOut')
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                    WHERE ts.graph_name = t.graph_name AND ts.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application de
                    WHERE de.graph_name = t.graph_name AND de.coordinate = t.type_name
                      AND de.directive_name = 'error')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application sv
                    WHERE sv.graph_name = d.graph_name AND sv.coordinate = d.coordinate
                      AND sv.directive_name = 'service')
 GROUP BY s.graph_name, sd.source_name, sd.source_line, sd.source_column

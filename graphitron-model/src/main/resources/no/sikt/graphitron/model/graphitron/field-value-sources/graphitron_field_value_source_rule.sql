-- What the schema states each output field's value comes from, whatever holds its parent at an
-- occurrence: one row per field of an object or an interface, its kind the first that holds.
-- PRODUCER where the field holds a producer claim, and EXPRESSION where it holds an expression claim:
-- a path the field also writes is how the producer or the expression reaches its rows, no second
-- source. A field holding both claims has no row, the claim conflict being its defect. PATH where
-- the field writes a path and claims neither, a child @routine being a step of it. Otherwise the
-- field states nothing of its own: COLUMN where its parent is bound to a table, whose row it is read
-- off; LIFT where its target is bound to a table whose record class a producer hands its parent
-- back as, the producer handing back the field's own records, so the field is the lift and never a
-- member of the record named like it; NONE otherwise, the field read off whatever holds its parent.
SELECT f.graph_name, f.type_name, f.field_name,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_claim c
                           JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                          WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate)
            THEN 'PRODUCER'
            WHEN EXISTS (SELECT 1 FROM graphitron_claim e
                          WHERE e.graph_name = f.graph_name AND e.coordinate = f.coordinate
                            AND e.kind = 'EXPRESSION')
            THEN 'EXPRESSION'
            WHEN EXISTS (SELECT 1 FROM graphitron_join_path_claim pc
                          WHERE pc.graph_name = f.graph_name AND pc.element_coordinate = f.coordinate
                            AND pc.claim_kind = 'FIELD')
            THEN 'PATH'
            WHEN EXISTS (SELECT 1 FROM graphitron_table_shaped_type pt
                          WHERE pt.graph_name = f.graph_name AND pt.type_name = f.type_name)
            THEN 'COLUMN'
            -- The parent's producer class is the target table's record class.
            WHEN EXISTS (SELECT 1 FROM graphitron_tabletype tt
                           JOIN sql_table t
                             ON t.source_name = tt.table_source_name AND t.table_schema = tt.table_schema
                            AND t.table_name = tt.table_name
                           JOIN graphitron_type_backing pb
                             ON pb.graph_name = tt.graph_name AND pb.type_name = f.type_name
                            AND pb.class_name = t.record_class_fqn AND pb.declared_via = 'PRODUCER'
                          WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
            THEN 'LIFT'
            ELSE 'NONE' END AS kind
  FROM graphitron_field f
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE f.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type pt
                WHERE pt.graph_name = f.graph_name AND pt.type_name = f.type_name
                  AND pt.kind IN ('OBJECT', 'INTERFACE'))
   -- Both claims: no source the schema can state, CLAIMS_CONFLICT at the field.
   AND NOT (EXISTS (SELECT 1 FROM graphitron_claim c
                      JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                     WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate)
            AND EXISTS (SELECT 1 FROM graphitron_claim e
                         WHERE e.graph_name = f.graph_name AND e.coordinate = f.coordinate
                           AND e.kind = 'EXPRESSION')))

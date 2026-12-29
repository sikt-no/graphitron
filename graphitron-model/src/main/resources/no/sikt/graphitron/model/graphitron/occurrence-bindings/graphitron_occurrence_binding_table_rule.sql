-- The table an occurrence's rows or value land on: the TABLE subtype of the binding, one row per
-- occurrence and table, beside the COLUMN and NODE_ID bindings that land on a table too, which the
-- stage merges first. The binding each row hangs under is derived from these rows once staged.
-- Each arm states the binding's columns itself, united distinct, so the graph filters every one.
-- Where an occurrence's need lands, read by the first and last arms: its join path's target where a
-- path was walked, else the need's own landing, none where a written path stopped.
-- A field below a source whose values are a table's rows: each table-bound type it reaches, where
-- its need lands.
SELECT n.graph_name,
       n.coordinate,
       COALESCE(jp.target_schema, n.landing_schema) || '.' || COALESCE(jp.target_table, n.landing_table) AS bound,
       'TABLE' AS kind,
       COALESCE(jp.target_source_name, n.landing_source_name) AS table_source_name,
       COALESCE(jp.target_schema, n.landing_schema) AS table_schema,
       COALESCE(jp.target_table, n.landing_table) AS table_name
  FROM graphitron_path_need_table n
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate AND jp.target_type = n.target_type
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_tabletype tt ON tt.graph_name = n.graph_name AND tt.type_name = n.target_type
 WHERE n.graph_name = ?1 AND o.kind = 'FIELD' AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
UNION
-- A field reading the records a member of its parent's object hands over: the field's own table, whose
-- rows they are. The object is no table's row, so the field's need starts at none and lands nowhere.
SELECT c.graph_name,
       c.coordinate,
       c.table_schema || '.' || c.table_name AS bound,
       'TABLE' AS kind,
       c.table_source_name,
       c.table_schema,
       c.table_name
  FROM graphitron_occurrence_source_key_candidate c
 WHERE c.graph_name = ?1 AND c.key_of = 'TARGET'
UNION
-- A root field, which has no source and so no need: a service's the table its result's records
-- are rows of, which the lift reaches; any other's each participant's table, and its type's where
-- every participant is one a discriminator tells apart, the type a connection carries for a field
-- returning one, or a routine's function where neither is. A discriminated root thus lands on the
-- table its participants share, whose page it reads and orders, and on each participant's own table
-- where its columns sit apart, which its lookup reads and its read scope counts.
SELECT o.graph_name,
       o.coordinate,
       r.table_schema || '.' || r.table_name AS bound,
       'TABLE' AS kind,
       r.table_source_name AS table_source_name,
       r.table_schema AS table_schema,
       r.table_name AS table_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND p.start = 'ROOT' AND p.kind = 'SERVICE' AND r.table_name IS NOT NULL
UNION
SELECT o.graph_name,
       o.coordinate,
       pt.table_schema || '.' || pt.table_name AS bound,
       'TABLE' AS kind,
       pt.table_source_name AS table_source_name,
       pt.table_schema AS table_schema,
       pt.table_name AS table_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
  JOIN graphitron_occurrence_participant pt ON pt.graph_name = o.graph_name AND pt.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND p.start = 'ROOT' AND p.kind <> 'SERVICE'
UNION
SELECT o.graph_name,
       o.coordinate,
       tt.table_schema || '.' || tt.table_name AS bound,
       'TABLE' AS kind,
       tt.table_source_name AS table_source_name,
       tt.table_schema AS table_schema,
       tt.table_name AS table_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND p.start = 'ROOT' AND p.kind <> 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                    WHERE pt.graph_name = o.graph_name AND pt.coordinate = o.coordinate
                      AND pt.recognized_by <> 'DISCRIMINATOR')
UNION
-- A root routine whose type is no table's and has no participants: the function its rows are
-- the result of.
SELECT o.graph_name,
       o.coordinate,
       rr.table_schema || '.' || rr.table_name AS bound,
       'TABLE' AS kind,
       rr.table_source_name AS table_source_name,
       rr.table_schema AS table_schema,
       rr.table_name AS table_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_routine_result rr
    ON rr.graph_name = f.graph_name AND rr.type_name = f.type_name AND rr.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND p.start = 'ROOT' AND p.kind = 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = rr.graph_name AND tt.type_name = rr.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                    WHERE pt.graph_name = o.graph_name AND pt.coordinate = o.coordinate)
UNION
-- A routine below the root whose type is no table's and has no participants: the function its
-- rows are the result of, as a root routine's are.
SELECT o.graph_name,
       o.coordinate,
       rr.table_schema || '.' || rr.table_name AS bound,
       'TABLE' AS kind,
       rr.table_source_name AS table_source_name,
       rr.table_schema AS table_schema,
       rr.table_name AS table_name
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_routine_result rr
    ON rr.graph_name = f.graph_name AND rr.type_name = f.type_name AND rr.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.start = 'ROOT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = rr.graph_name AND tt.type_name = rr.target_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                    WHERE pt.graph_name = o.graph_name AND pt.coordinate = o.coordinate)
UNION
-- An argument or input field no column or node id takes, where its need lands: an input object,
-- whose fields filter there, or a scalar a @condition takes.
SELECT n.graph_name,
       n.coordinate,
       COALESCE(jp.target_schema, n.landing_schema) || '.' || COALESCE(jp.target_table, n.landing_table) AS bound,
       'TABLE' AS kind,
       COALESCE(jp.target_source_name, n.landing_source_name) AS table_source_name,
       COALESCE(jp.target_schema, n.landing_schema) AS table_schema,
       COALESCE(jp.target_table, n.landing_table) AS table_name
  FROM graphitron_path_need_table n
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate AND jp.target_type = n.target_type
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
 WHERE n.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                    WHERE b.graph_name = o.graph_name AND b.coordinate = o.coordinate
                      AND b.kind IN ('COLUMN', 'NODE_ID'))
   AND (t.kind = 'INPUT_OBJECT'
        OR EXISTS (SELECT 1 FROM graphitron_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'condition'))

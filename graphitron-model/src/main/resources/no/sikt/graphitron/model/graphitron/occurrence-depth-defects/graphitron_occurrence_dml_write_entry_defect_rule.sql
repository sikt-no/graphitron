-- DML write defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect,
-- for a @mutation write read against the statement graphitron_occurrence_producer_write states for it.
-- How many rows a write answers is graphitron_occurrence_producer_cardinality's. A field answering it
-- is judged against that count, for every verb: a single value over a write answering several is
-- MANY_KEYS_INTO_ONE, and a list over a write answering at most one is LIST_OVER_ONE_VALUE.
-- The write's own field is judged unless it returns a payload, an object type bound to no table: a mutation answers one payload, a
-- wrapper whose fields carry the rows, and a list of payloads is the result shape rule's.
SELECT DISTINCT c.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN c.many THEN 'MANY_KEYS_INTO_ONE' ELSE 'LIST_OVER_ONE_VALUE' END AS code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM (SELECT w.graph_name, w.coordinate, wf.type_name, wf.field_name, wf.coordinate AS field_coordinate,
               wf.is_list, w.cardinality = 'MANY' AS many
          FROM graphitron_occurrence_producer_cardinality w
          JOIN graphitron_occurrence wo ON wo.graph_name = w.graph_name AND wo.coordinate = w.coordinate
          JOIN graphitron_field wf ON wf.graph_name = wo.graph_name AND wf.coordinate = wo.element_coordinate
         WHERE w.graph_name = ?1) c
  JOIN graphql_ast_element_entry el ON el.graph_name = c.graph_name AND el.coordinate = c.field_coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = c.graph_name AND ft.type_name = c.type_name AND ft.field_name = c.field_name
 WHERE c.graph_name = ?1 AND c.is_list <> c.many AND ft.wrapper_type_name IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
             JOIN graphitron_field pf ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
             JOIN graphitron_field_target pt
               ON pt.graph_name = pf.graph_name AND pt.type_name = pf.type_name AND pt.field_name = pf.field_name
              AND pt.wrapper_type_name IS NULL
             JOIN graphitron_type py
               ON py.graph_name = pt.graph_name AND py.type_name = pt.target_type_name AND py.kind = 'OBJECT'
            WHERE po.graph_name = c.graph_name AND po.coordinate = c.coordinate
              AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                               WHERE pb.graph_name = pt.graph_name AND pb.type_name = pt.target_type_name))
UNION ALL
-- An ID field of the payload the write returns, which encodes the written rows' ids: one where the
-- write answers at most one row, a list where it answers several.
SELECT DISTINCT c.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN c.many THEN 'MANY_KEYS_INTO_ONE' ELSE 'LIST_OVER_ONE_VALUE' END,
       CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM (SELECT w.graph_name, w.coordinate, w.cardinality = 'MANY' AS many
          FROM graphitron_occurrence_producer_cardinality w
         WHERE w.graph_name = ?1
           AND EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphitron_field pf ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                     JOIN graphitron_field_target pt
                       ON pt.graph_name = pf.graph_name AND pt.type_name = pf.type_name AND pt.field_name = pf.field_name
                      AND pt.wrapper_type_name IS NULL
                     JOIN graphitron_type py
                       ON py.graph_name = pt.graph_name AND py.type_name = pt.target_type_name AND py.kind = 'OBJECT'
                    WHERE po.graph_name = w.graph_name AND po.coordinate = w.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pb
                                       WHERE pb.graph_name = pt.graph_name AND pb.type_name = pt.target_type_name))) c
  JOIN graphitron_occurrence o
    ON o.graph_name = c.graph_name AND o.parent_coordinate = c.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE c.graph_name = ?1 AND f.named_type = 'ID' AND f.is_list <> c.many AND ft.wrapper_type_name IS NULL
UNION ALL
-- A data field of the payload the write returns re-reading the written rows themselves, its lift's
-- origin TARGET, a list where the write answers at most one row. The other direction, one value over
-- several rows, is the lift's MANY_KEYS_INTO_ONE, which every lift draws.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE', CAST(NULL AS VARCHAR), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_cardinality w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = o.graph_name AND l.coordinate = o.coordinate AND l.origin = 'TARGET'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE w.graph_name = ?1 AND w.cardinality = 'ONE' AND f.is_list AND ft.wrapper_type_name IS NULL
UNION ALL
-- A @condition on an input field of an input object a write takes, at any depth under its argument, at
-- the @condition: the input holds the values an insert or an update writes and the keys an update or a
-- delete matches its rows by, never a filter, and an insert matches no row at all, so a condition,
-- overriding or not, has no statement to narrow. The input type is the write's whether or not a read
-- takes it too: one row per @condition however many writes and reads take the field.
SELECT DISTINCT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE', 'condition', 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
  JOIN graphql_directive_application dc
    ON dc.graph_name = o.graph_name AND dc.coordinate = o.element_coordinate
   AND dc.directive_name = 'condition'
 WHERE w.graph_name = ?1

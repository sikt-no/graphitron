-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: its arms share the WITH RECURSIVE they read, and H2 keeps a parsed copy of a union at every level of its nesting.
-- The manual's @condition reference, How the method's parameters are bound: the table parameter
-- takes the table the call is applied to; any other takes, first that applies, a $session pair, a
-- pair's path, an element of its name, a contextArguments key of its name, then by type in three
-- steps that pair only where nothing else could be meant. The candidates are the occurrence's
-- CONDITION calls, each at the occurrence it is made at. An element's Java type is a List of its class
-- for a list, none for an enum or an input object, and it opens into an input object a search may
-- enter where it is one and not a list.
WITH RECURSIVE
-- The elements a condition sees: a field's arguments, or the argument or input field it is on. A
-- connection's paging arguments, which the connection mints for the page rather than the author for
-- the condition, are none of them, as the tenant rule leaves them out.
slot (graph_name, coordinate, slot_coordinate, name) AS (
  SELECT DISTINCT c.graph_name, c.coordinate, a.coordinate, a.name
    FROM graphitron_occurrence_call_candidate c
    JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
    JOIN graphitron_occurrence a
      ON a.graph_name = o.graph_name AND a.parent_coordinate = o.coordinate AND a.kind = 'FIELD_ARGUMENT'
   WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND o.kind = 'FIELD'
     AND NOT (a.name IN ('first', 'last', 'after', 'before')
              AND EXISTS (SELECT 1 FROM graphitron_field f
                            JOIN graphitron_connection_carrier cc
                              ON cc.graph_name = f.graph_name AND cc.type_name = f.type_name
                             AND cc.field_name = f.field_name
                           WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate))
  UNION
  SELECT DISTINCT c.graph_name, c.coordinate, o.coordinate, o.name
    FROM graphitron_occurrence_call_candidate c
    JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
   WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
),
-- Every input object reachable from an element without passing a list.
reached (graph_name, slot_coordinate, coordinate) AS (
  SELECT DISTINCT s.graph_name, s.slot_coordinate, s.slot_coordinate
    FROM slot s
    JOIN graphitron_occurrence t ON t.graph_name = s.graph_name AND t.coordinate = s.slot_coordinate
    JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
   WHERE ti.type_kind = 'INPUT_OBJECT' AND NOT ti.is_list
  UNION ALL
  SELECT r.graph_name, r.slot_coordinate, t.coordinate
    FROM reached r
    JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
    JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
   WHERE ti.type_kind = 'INPUT_OBJECT' AND NOT ti.is_list
),
-- Each candidate's parameters but its table ones.
parameter (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
           parameter_type) AS (
  SELECT c.graph_name, c.coordinate, c.call, c.call_kind, c.method_descriptor, p.position,
         p.parameter_name, p.parameter_type
    FROM graphitron_occurrence_call_candidate c
    JOIN graphitron_occurrence co ON co.graph_name = c.graph_name AND co.coordinate = c.coordinate
    JOIN code_method_parameter p
      ON p.source_name = c.method_source_name AND p.class_name = c.method_class_name
     AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
   WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND NOT EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                      WHERE pt.graph_name = c.graph_name AND pt.fit <> 'RECORD'
                        AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                        AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                        AND pt.position = p.position)
),
-- The parameters by type may pair: named, and nothing written, no element and no key named for them.
open_parameter (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
                parameter_type) AS (
  SELECT p.*
    FROM parameter p
   WHERE p.parameter_name IS NOT NULL
     -- Nothing written for it: no argMapping pair under its @condition, no contextArguments key.
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence wo
                       JOIN graphitron_argmapping_pair w
                         ON w.graph_name = wo.graph_name AND w.coordinate = wo.element_coordinate
                      WHERE wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate
                        AND w.directive_name = 'condition' AND w.owner = 'condition'
                        AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ko
                       JOIN graphitron_call_context_key k
                         ON k.graph_name = ko.graph_name AND k.coordinate = ko.element_coordinate
                      WHERE ko.graph_name = p.graph_name AND ko.coordinate = p.coordinate
                        AND k.directive_name = 'condition' AND k.owner = 'condition' AND k.written_once
                        AND k.parameter_name = p.parameter_name)
     AND NOT EXISTS (SELECT 1 FROM slot e WHERE e.graph_name = p.graph_name
                        AND e.coordinate = p.coordinate AND e.name = p.parameter_name)
),
-- The elements by type may pair: no parameter of the candidate is named for them, and no pair's
-- path lands on them or inside them.
open_slot (graph_name, coordinate, call, method_descriptor, slot_coordinate, java_type, kind) AS (
  SELECT DISTINCT c.graph_name, c.coordinate, c.call, c.method_descriptor, s.slot_coordinate,
         CASE WHEN ti.java_class IS NULL THEN NULL WHEN ti.is_list THEN 'java.util.List<' || ti.java_class || '>' ELSE ti.java_class END,
         ti.type_kind
    FROM graphitron_occurrence_call_candidate c
    JOIN graphitron_occurrence co ON co.graph_name = c.graph_name AND co.coordinate = c.coordinate
    JOIN slot s ON s.graph_name = c.graph_name AND s.coordinate = c.coordinate
    JOIN graphitron_occurrence t ON t.graph_name = s.graph_name AND t.coordinate = s.slot_coordinate
    JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
   WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND NOT EXISTS (SELECT 1 FROM parameter p
                      WHERE p.graph_name = c.graph_name AND p.coordinate = c.coordinate
                        AND p.call = c.call AND p.method_descriptor = c.method_descriptor
                        AND p.parameter_name = s.name)
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                       JOIN graphitron_occurrence lo
                         ON lo.graph_name = l.graph_name AND lo.coordinate = l.landing_coordinate
                      WHERE l.graph_name = c.graph_name AND l.call_coordinate = c.coordinate
                        AND l.directive_name = 'condition' AND l.owner = 'condition'
                        AND (s.slot_coordinate = c.coordinate
                             OR lo.argument_coordinate = s.slot_coordinate
                             OR lo.coordinate = s.slot_coordinate))
),
-- Step one: one parameter and one element left, the element an input object or an enum, the
-- parameter no scalar's class, and no field inside the element of the parameter's type.
by_one (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
        slot_coordinate) AS (
  SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
         p.parameter_name, e.slot_coordinate
    FROM open_parameter p
    JOIN open_slot e
      ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
     AND e.method_descriptor = p.method_descriptor
   WHERE e.kind IN ('INPUT_OBJECT', 'ENUM')
     AND NOT EXISTS (SELECT 1 FROM graphitron_scalar_class j
                      WHERE j.graph_name = p.graph_name AND j.java_class = p.parameter_type)
     -- A field inside the element, at any depth, of the parameter's type.
     AND NOT EXISTS (SELECT 1 FROM reached r
                       JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
                       JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
                      WHERE r.graph_name = e.graph_name AND r.slot_coordinate = e.slot_coordinate
                        AND CASE WHEN ti.java_class IS NULL THEN NULL WHEN ti.is_list THEN 'java.util.List<' || ti.java_class || '>' ELSE ti.java_class END = p.parameter_type)
     AND NOT EXISTS (SELECT 1 FROM open_parameter q
                      WHERE q.graph_name = p.graph_name AND q.coordinate = p.coordinate
                        AND q.call = p.call AND q.method_descriptor = p.method_descriptor
                        AND q.position <> p.position)
     AND NOT EXISTS (SELECT 1 FROM open_slot f
                      WHERE f.graph_name = e.graph_name AND f.coordinate = e.coordinate
                        AND f.call = e.call AND f.method_descriptor = e.method_descriptor
                        AND f.slot_coordinate <> e.slot_coordinate)
),
-- Step two: a Java type once among the parameters and once among the elements, no field inside an
-- element having it too.
by_type (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
         slot_coordinate) AS (
  SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
         p.parameter_name, e.slot_coordinate
    FROM open_parameter p
    JOIN open_slot e
      ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
     AND e.method_descriptor = p.method_descriptor AND e.java_type = p.parameter_type
   WHERE NOT EXISTS (SELECT 1 FROM open_parameter q
                      WHERE q.graph_name = p.graph_name AND q.coordinate = p.coordinate
                        AND q.call = p.call AND q.method_descriptor = p.method_descriptor
                        AND q.position <> p.position AND q.parameter_type = p.parameter_type)
     AND NOT EXISTS (SELECT 1 FROM open_slot f
                      WHERE f.graph_name = e.graph_name AND f.coordinate = e.coordinate
                        AND f.call = e.call AND f.method_descriptor = e.method_descriptor
                        AND f.slot_coordinate <> e.slot_coordinate AND f.java_type = e.java_type)
     -- A field inside an element, at any depth, of the parameter's type.
     AND NOT EXISTS (SELECT 1 FROM open_slot f
                       JOIN reached r ON r.graph_name = f.graph_name AND r.slot_coordinate = f.slot_coordinate
                       JOIN graphitron_occurrence t ON t.graph_name = r.graph_name AND t.parent_coordinate = r.coordinate
                       JOIN graphitron_occurrence_input_type ti ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
                      WHERE f.graph_name = p.graph_name AND f.coordinate = p.coordinate
                        AND f.call = p.call AND f.method_descriptor = p.method_descriptor
                        AND CASE WHEN ti.java_class IS NULL THEN NULL WHEN ti.is_list THEN 'java.util.List<' || ti.java_class || '>' ELSE ti.java_class END = p.parameter_type)
),
-- Step three: a parameter still unbound takes the one field, one level inside an element, of its
-- name and its type.
by_field (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
          field_coordinate) AS (
  SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
         p.parameter_name, t.coordinate
    FROM open_parameter p
    JOIN open_slot e
      ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.call = p.call
     AND e.method_descriptor = p.method_descriptor
    JOIN graphitron_occurrence se ON se.graph_name = e.graph_name AND se.coordinate = e.slot_coordinate
    JOIN graphitron_occurrence_input_type sei
      ON sei.graph_name = se.graph_name AND sei.coordinate = se.coordinate
     AND sei.type_kind = 'INPUT_OBJECT' AND NOT sei.is_list
    JOIN graphitron_occurrence t
      ON t.graph_name = e.graph_name AND t.parent_coordinate = e.slot_coordinate AND t.name = p.parameter_name
    JOIN graphitron_occurrence_input_type ti
      ON ti.graph_name = t.graph_name AND ti.coordinate = t.coordinate
     AND CASE WHEN ti.java_class IS NULL THEN NULL WHEN ti.is_list THEN 'java.util.List<' || ti.java_class || '>' ELSE ti.java_class END = p.parameter_type
   WHERE NOT EXISTS (SELECT 1 FROM by_one b
                      WHERE b.graph_name = p.graph_name AND b.coordinate = p.coordinate
                        AND b.call = p.call AND b.method_descriptor = p.method_descriptor
                        AND b.position = p.position)
     AND NOT EXISTS (SELECT 1 FROM by_type b
                      WHERE b.graph_name = p.graph_name AND b.coordinate = p.coordinate
                        AND b.call = p.call AND b.method_descriptor = p.method_descriptor
                        AND b.position = p.position)
     AND NOT EXISTS (SELECT 1 FROM open_slot f
                       JOIN graphitron_occurrence fs ON fs.graph_name = f.graph_name AND fs.coordinate = f.slot_coordinate
                       JOIN graphitron_occurrence_input_type fsi
                         ON fsi.graph_name = fs.graph_name AND fsi.coordinate = fs.coordinate
                        AND fsi.type_kind = 'INPUT_OBJECT' AND NOT fsi.is_list
                       JOIN graphitron_occurrence u
                         ON u.graph_name = f.graph_name AND u.parent_coordinate = f.slot_coordinate
                        AND u.name = p.parameter_name
                       JOIN graphitron_occurrence_input_type ui
                         ON ui.graph_name = u.graph_name AND ui.coordinate = u.coordinate
                        AND CASE WHEN ui.java_class IS NULL THEN NULL WHEN ui.is_list THEN 'java.util.List<' || ui.java_class || '>' ELSE ui.java_class END = p.parameter_type
                      WHERE f.graph_name = p.graph_name AND f.coordinate = p.coordinate
                        AND f.call = p.call AND f.method_descriptor = p.method_descriptor
                        AND u.coordinate <> t.coordinate)
),
-- The fills, every way a parameter of a pinned method is bound, before the record table and the
-- coercion each argument's parameter takes are read beside them.
fill (graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name, fill, landing_coordinate, context_key, session_member) AS (
(
(
-- A table parameter takes the table the condition is applied to, the call's bound table.
SELECT c.graph_name, c.coordinate, c.call, c.call_kind, c.method_descriptor, p.position,
       p.parameter_name, 'TABLE', CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_candidate c
  JOIN graphitron_occurrence co ON co.graph_name = c.graph_name AND co.coordinate = c.coordinate
  JOIN code_method_parameter p
    ON p.source_name = c.method_source_name AND p.class_name = c.method_class_name
   AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
 WHERE c.graph_name = ?1 AND c.call_kind = 'CONDITION' AND EXISTS (SELECT 1 FROM graphitron_call_parameter_table pt
                WHERE pt.graph_name = c.graph_name AND pt.fit <> 'RECORD'
                  AND pt.source_name = p.source_name AND pt.class_name = p.class_name
                  AND pt.method_name = p.method_name AND pt.descriptor = p.descriptor
                  AND pt.position = p.position)
UNION ALL
-- $session, or one member of it, named by a pair.
SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
       p.parameter_name,
       CASE WHEN w.bound_to = '$session' THEN 'SESSION' ELSE 'SESSION_MEMBER' END,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CASE WHEN w.bound_to <> '$session' THEN SUBSTRING(w.bound_to, 10) END
  FROM parameter p
  JOIN graphitron_occurrence wo ON wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate
  JOIN graphitron_argmapping_pair w
    ON w.graph_name = wo.graph_name AND w.coordinate = wo.element_coordinate
   AND w.directive_name = 'condition' AND w.owner = 'condition' AND w.target_kind = 'NAME'
   AND w.target_name = p.parameter_name
 WHERE (w.bound_to = '$session' OR w.bound_to LIKE '$session.%')
)
UNION ALL
(
-- The argument path a pair names, where it lands under this occurrence of the condition.
SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
       p.parameter_name, 'ARGUMENT', l.landing_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM parameter p
  JOIN graphitron_occurrence c ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = c.graph_name AND l.coordinate = c.element_coordinate
   AND l.directive_name = 'condition' AND l.owner = 'condition'
   AND l.target_name = p.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = c.coordinate
UNION ALL
-- An element of the parameter's name, where nothing is written for it.
SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
       p.parameter_name, 'ARGUMENT', e.slot_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM parameter p
  JOIN slot e ON e.graph_name = p.graph_name AND e.coordinate = p.coordinate AND e.name = p.parameter_name
 WHERE NOT EXISTS (SELECT 1 FROM graphitron_occurrence wo
                    JOIN graphitron_argmapping_pair w
                      ON w.graph_name = wo.graph_name AND w.coordinate = wo.element_coordinate
                   WHERE wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate
                     AND w.directive_name = 'condition' AND w.owner = 'condition'
                     AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
)
)
UNION ALL
(
(
-- A contextArguments key of its name, where nothing is written for it and no element has its name.
SELECT p.graph_name, p.coordinate, p.call, p.call_kind, p.method_descriptor, p.position,
       p.parameter_name, 'CONTEXT_KEY', CAST(NULL AS VARCHAR), k.context_key, CAST(NULL AS VARCHAR)
  FROM parameter p
  JOIN graphitron_occurrence ko ON ko.graph_name = p.graph_name AND ko.coordinate = p.coordinate
  JOIN graphitron_call_context_key k
    ON k.graph_name = ko.graph_name AND k.coordinate = ko.element_coordinate
   AND k.directive_name = 'condition' AND k.owner = 'condition' AND k.written_once
   AND k.parameter_name = p.parameter_name
 WHERE NOT EXISTS (SELECT 1 FROM graphitron_occurrence wo
                    JOIN graphitron_argmapping_pair w
                      ON w.graph_name = wo.graph_name AND w.coordinate = wo.element_coordinate
                   WHERE wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate
                     AND w.directive_name = 'condition' AND w.owner = 'condition'
                     AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name)
   AND NOT EXISTS (SELECT 1 FROM slot e WHERE e.graph_name = p.graph_name
                      AND e.coordinate = p.coordinate AND e.name = p.parameter_name)
UNION ALL
SELECT graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
       'ARGUMENT', slot_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM by_one
)
UNION ALL
(
SELECT graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
       'ARGUMENT', slot_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM by_type
UNION ALL
SELECT graph_name, coordinate, call, call_kind, method_descriptor, position, parameter_name,
       'ARGUMENT', field_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM by_field
)
)
)
SELECT f.graph_name, f.coordinate, f.call, f.call_kind, f.position, f.parameter_name, f.fill,
       f.landing_coordinate, f.context_key, f.session_member,
       st.source_name AS record_source_name, st.table_schema AS record_schema, st.table_name AS record_table,
       st.source_name AS record_source_ref, st.table_schema AS record_schema_ref,
       st.table_name AS record_table_ref,
       mp.extraction, COALESCE(mp.element_class, mp.erased_class, mp.parameter_type) AS value_class
  FROM fill f
  -- The fills of the method the call pinned.
  JOIN graphitron_occurrence_call_method made
    ON made.graph_name = f.graph_name AND made.coordinate = f.coordinate AND made.call = f.call
   AND made.method_descriptor = f.method_descriptor
  -- The parameter an argument is coerced into, and the table, in the graph's catalog, whose
  -- generated record it takes.
  LEFT JOIN code_method_parameter mp
    ON mp.source_name = made.method_source_name AND mp.class_name = made.method_class_name
   AND mp.method_name = made.method_name AND mp.descriptor = made.method_descriptor
   AND mp.position = f.position AND f.fill = 'ARGUMENT'
  LEFT JOIN (sql_table st
             JOIN store_graph_source gs ON gs.graph_name = ?1 AND gs.source_name = st.source_name)
    ON st.record_class_fqn = COALESCE(mp.element_class, mp.erased_class)
   AND st.record_class_fqn <> 'org.jooq.Record' AND gs.graph_name = f.graph_name
 WHERE f.graph_name = ?1

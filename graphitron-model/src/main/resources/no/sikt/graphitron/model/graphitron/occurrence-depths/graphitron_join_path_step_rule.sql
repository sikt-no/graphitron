-- The moves one written element of each claim allows at the position ?4, from where each need of an
-- occurrence at the depth ?3 that this reading stated stands: its start at position 0, the step it
-- took at the position before after that, each with the claim it follows. A move departs that table,
-- or any table where it names none; the element's own row, with no destination, is what a stop
-- reports.
-- An output field's needs, each with the field it is an occurrence of.
WITH need (graph_name, coordinate, target_type, element_coordinate, type_name, field_name) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, f.coordinate, f.type_name, f.field_name
    FROM graphitron_path_need n
    JOIN graphitron_occurrence o
      ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
    JOIN graphitron_field f
      ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
   WHERE n.graph_name = ?1 AND o.depth = ?3
),
-- An argument's or input field's needs, each with the element it is an occurrence of.
slot_need (graph_name, coordinate, target_type, element_coordinate) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, o.element_coordinate
    FROM graphitron_path_need n
    JOIN graphitron_occurrence o
      ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
     AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   WHERE n.graph_name = ?1 AND o.depth = ?3
),
-- Each claim an interface's same-named field makes for a need of an implementation: its
-- @referenceFor naming the need's type first, else its field claim where that walks to the type,
-- the type itself or a member of the single-table interface it targets. Only where the field's own
-- declaration claims nothing covering the need.
inherited (graph_name, coordinate, target_type, interface_name, claim_coordinate,
           claim_target_type) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, ii.interface_name,
         COALESCE(irf.element_coordinate, ifc.element_coordinate),
         COALESCE(irf.target_type, ifc.target_type)
    FROM need n
    JOIN graphql_implements_interface ii
      ON ii.graph_name = n.graph_name AND ii.type_name = n.type_name
    JOIN graphitron_field inf
      ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
     AND inf.field_name = n.field_name
    LEFT JOIN graphitron_join_path_claim irf
      ON irf.graph_name = inf.graph_name AND irf.element_coordinate = inf.coordinate
     AND irf.claim_kind = 'REFERENCE_FOR' AND irf.target_type = n.target_type
    LEFT JOIN graphitron_join_path_claim ifc
      ON ifc.graph_name = inf.graph_name AND ifc.element_coordinate = inf.coordinate
     AND ifc.claim_kind = 'FIELD'
     AND (ifc.target_type = n.target_type
          OR EXISTS (SELECT 1 FROM graphitron_tabletype it
                       JOIN graphql_implements_interface im
                         ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                      WHERE it.graph_name = ifc.graph_name AND it.type_name = ifc.target_type
                        AND im.type_name = n.target_type))
   WHERE (irf.graph_name IS NOT NULL OR ifc.graph_name IS NOT NULL)
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim own
                      WHERE own.graph_name = n.graph_name
                        AND own.element_coordinate = n.element_coordinate
                        AND (own.claim_kind <> 'REFERENCE_FOR' OR own.target_type = n.target_type))
),
-- The claim each need follows, one row per need of an occurrence at the depth ?3 that a claim covers
-- and walks to.
claimed (graph_name, coordinate, target_type, claim_coordinate, claim_target_type, origin) AS (
  -- The field's own @referenceFor naming the need's type.
  SELECT n.graph_name, n.coordinate, n.target_type, rf.element_coordinate, rf.target_type, 'WRITTEN'
    FROM need n
    JOIN graphitron_join_path_claim rf
      ON rf.graph_name = n.graph_name AND rf.element_coordinate = n.element_coordinate
     AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type
  UNION ALL
  -- Else its own field claim, where it walks to the need's type: the field's target itself, or a
  -- member of the single-table interface it targets. On a union or a multi-table interface it covers
  -- the members and walks to none.
  SELECT n.graph_name, n.coordinate, n.target_type, fc.element_coordinate, fc.target_type, 'WRITTEN'
    FROM need n
    JOIN graphitron_join_path_claim fc
      ON fc.graph_name = n.graph_name AND fc.element_coordinate = n.element_coordinate
     AND fc.claim_kind = 'FIELD'
   WHERE (fc.target_type = n.target_type
          OR EXISTS (SELECT 1 FROM graphitron_tabletype it
                       JOIN graphql_implements_interface im
                         ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                      WHERE it.graph_name = fc.graph_name AND it.type_name = fc.target_type
                        AND im.type_name = n.target_type))
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                      WHERE rf.graph_name = n.graph_name AND rf.element_coordinate = n.element_coordinate
                        AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type)
  UNION ALL
  -- Else the one claim inherited: an interface extending another overrides it, and two interfaces
  -- neither extending the other leave none, which INHERITED_PATH_AMBIGUOUS reports.
  SELECT i.graph_name, i.coordinate, i.target_type, MIN(i.claim_coordinate),
         MIN(i.claim_target_type), 'INHERITED'
    FROM inherited i
   WHERE NOT EXISTS (SELECT 1 FROM inherited j
                       JOIN graphql_implements_interface x
                         ON x.graph_name = j.graph_name AND x.type_name = j.interface_name
                        AND x.interface_name = i.interface_name
                      WHERE j.graph_name = i.graph_name AND j.coordinate = i.coordinate
                        AND j.target_type = i.target_type)
   GROUP BY i.graph_name, i.coordinate, i.target_type
  HAVING COUNT(*) = 1
  UNION ALL
  -- An argument's or input field's own @referenceFor naming the need's type. Nothing is inherited at
  -- an argument or input field.
  SELECT s.graph_name, s.coordinate, s.target_type, rf.element_coordinate, rf.target_type, 'WRITTEN'
    FROM slot_need s
    JOIN graphitron_join_path_claim rf
      ON rf.graph_name = s.graph_name AND rf.element_coordinate = s.element_coordinate
     AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = s.target_type
  UNION ALL
  -- Else its own @reference, matched by the element alone: that claim reaches the declared type, a
  -- scalar or an input type, and not the type the need reaches.
  SELECT s.graph_name, s.coordinate, s.target_type, c.element_coordinate, c.target_type, 'WRITTEN'
    FROM slot_need s
    JOIN graphitron_join_path_claim c
      ON c.graph_name = s.graph_name AND c.element_coordinate = s.element_coordinate
     AND c.claim_kind IN ('ARGUMENT', 'INPUT_FIELD')
   WHERE NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                      WHERE rf.graph_name = s.graph_name AND rf.element_coordinate = s.element_coordinate
                        AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = s.target_type)
),
-- Where each need stands before the position ?4: its start at position 0, and the step it took at the
-- position before after that.
departure (graph_name, coordinate, target_type, source_name, table_schema, table_name) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, n.start_source_name, n.start_schema, n.start_table
    FROM graphitron_path_need_table n
   WHERE n.graph_name = ?1 AND n.touched_at = ?2 AND 0 = ?4
  UNION ALL
  SELECT s.graph_name, s.coordinate, s.target_type, s.to_source_name, s.to_schema, s.to_table
    FROM graphitron_join_path_step s
   WHERE s.graph_name = ?1 AND s.touched_at = ?2 AND s.position + 1 = ?4
),
-- Each claim on a field or an input field: where it was written, which of its places the path starts at, a
-- root field's leading @routine being its producer's call and so no step, whether the field reads
-- one row, which is the way a key from a table to itself is ridden, and whether it is a mutation's,
-- which never takes the step after a routine: the write's statement holds its locks, so nothing is
-- joined onward in it, and what the write returns is lifted onto its table's rows, or read off by a
-- payload's data field, in a statement of its own. The flags are CASE expressions rather than bare
-- EXISTS: H2 pushes a predicate onto a view's boolean column and writes one over a bare EXISTS it
-- cannot parse back.
claim (graph_name, claim_coordinate, claim_target_type, source_name, anchor_line,
            anchor_column, first_place, single_valued, on_mutation) AS (
  SELECT c.graph_name, c.element_coordinate, c.target_type, c.source_name, c.source_line,
         c.source_column, c.first_place, c.single_valued,
         CASE WHEN ro.operation = 'MUTATION' THEN TRUE ELSE FALSE END
    FROM graphitron_join_path_claim c
    LEFT JOIN graphitron_field f
      ON f.graph_name = c.graph_name AND f.coordinate = c.element_coordinate
    LEFT JOIN graphql_root_operation ro ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
   WHERE c.graph_name = ?1 AND c.single_valued IS NOT NULL
),
-- Each written element from the path's first place on, at the position its step takes, with
-- whether it is the claim's only element and whether it names a key or a table.
element (graph_name, claim_coordinate, claim_target_type, position, place, source_name,
         element_line, element_column, as_name, single_valued, last_element, sole, has_key,
         has_table) AS (
  SELECT cl.graph_name, cl.claim_coordinate, cl.claim_target_type, e.place - cl.first_place,
         e.place, e.source_name, e.element_line, e.element_column, e.as_name, cl.single_valued,
         CASE WHEN NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry e1
                                WHERE e1.graph_name = e.graph_name AND e1.source_name = e.source_name
                                  AND e1.anchor_line = e.anchor_line
                                  AND e1.anchor_column = e.anchor_column AND e1.place = e.place + 1)
              THEN TRUE ELSE FALSE END,
         CASE WHEN e.place = 0
                   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry e1
                                    WHERE e1.graph_name = e.graph_name AND e1.source_name = e.source_name
                                      AND e1.anchor_line = e.anchor_line
                                      AND e1.anchor_column = e.anchor_column AND e1.place = 1)
              THEN TRUE ELSE FALSE END,
         CASE WHEN EXISTS (SELECT 1 FROM graphitron_path_element_key k
                            WHERE k.graph_name = e.graph_name AND k.source_name = e.source_name
                              AND k.source_line = e.element_line AND k.source_column = e.element_column)
                OR EXISTS (SELECT 1 FROM graphitron_path_element_primary_key pk
                            WHERE pk.graph_name = e.graph_name AND pk.source_name = e.source_name
                              AND pk.source_line = e.element_line
                              AND pk.source_column = e.element_column)
              THEN TRUE ELSE FALSE END,
         CASE WHEN EXISTS (SELECT 1 FROM graphitron_path_element_table t
                            WHERE t.graph_name = e.graph_name AND t.source_name = e.source_name
                              AND t.source_line = e.element_line AND t.source_column = e.element_column)
              THEN TRUE ELSE FALSE END
    FROM claim cl
    JOIN graphitron_ast_path_entry e
      ON e.graph_name = cl.graph_name AND e.source_name = cl.source_name
     AND e.anchor_line = cl.anchor_line AND e.anchor_column = cl.anchor_column
     AND e.place >= cl.first_place
),
-- The moves each element allows.
-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: its arms share the WITH they read, and H2 keeps a parsed copy of a union at every level of its nesting.
move (graph_name, claim_coordinate, claim_target_type, position, element_place,
      element_source_name, element_line, element_column, as_name, resolved, last_element,
      from_source_name, from_schema, from_table, to_source_name, to_schema, to_table, move,
      constraint_source_name, constraint_schema, constraint_table, constraint_name, fk_on_from,
      routine_source_name, routine_schema, routine_name) AS (
(
(
-- The element itself, with no destination, whether or not it allows a move: what a stop reports,
-- with whether the element names anything. A @routine moves from wherever the path stands, so one
-- with no move names no routine with a generated call.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name,
       CASE WHEN el.has_key OR el.has_table
              OR EXISTS (SELECT 1 FROM graphitron_path_element_method m
                          WHERE m.graph_name = el.graph_name AND m.source_name = el.source_name
                            AND m.source_line = el.element_line
                            AND m.source_column = el.element_column)
            THEN TRUE ELSE FALSE END,
       el.last_element,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
UNION ALL
-- A written key's moves, as graphitron_join_path_key_move states them: away from its declaring table
-- or toward it, a key from a table to itself by whether the field reads one row or many.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       CASE WHEN m.fk_on_from THEN rc.source_name ELSE rc.referenced_source_name END,
       CASE WHEN m.fk_on_from THEN rc.table_schema ELSE rc.referenced_schema END,
       CASE WHEN m.fk_on_from THEN rc.table_name ELSE rc.referenced_table END,
       CASE WHEN m.fk_on_from THEN rc.referenced_source_name ELSE rc.source_name END,
       CASE WHEN m.fk_on_from THEN rc.referenced_schema ELSE rc.table_schema END,
       CASE WHEN m.fk_on_from THEN rc.referenced_table ELSE rc.table_name END, 'KEY',
       rc.source_name, rc.table_schema, rc.table_name, rc.constraint_name, m.fk_on_from,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_join_path_key_move m
    ON m.graph_name = el.graph_name AND m.claim_coordinate = el.claim_coordinate
   AND m.claim_target_type = el.claim_target_type AND m.position = el.position
  JOIN sql_referential_constraint rc
    ON rc.source_name = m.constraint_source_name AND rc.table_schema = m.constraint_schema
   AND rc.table_name = m.constraint_table AND rc.constraint_name = m.constraint_name
)
UNION ALL
(
-- A table's own primary key, joining each row to itself: the claim's only element, on a field
-- reading one row.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       pk.table_source_name, pk.table_schema, pk.table_name,
       pk.table_source_name, pk.table_schema, pk.table_name, 'PRIMARY_KEY',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_path_element_primary_key pk
    ON pk.graph_name = el.graph_name AND pk.source_name = el.source_name
   AND pk.source_line = el.element_line AND pk.source_column = el.element_column
 WHERE el.sole AND el.single_valued
UNION ALL
-- A table, reached over each foreign key it declares toward the table the path stands at.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       rc.referenced_source_name, rc.referenced_schema, rc.referenced_table,
       t.table_source_name, t.table_schema, t.table_name, 'INFERRED_KEY',
       rc.source_name, rc.table_schema, rc.table_name, rc.constraint_name, FALSE,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = t.table_source_name AND rc.table_schema = t.table_schema
   AND rc.table_name = t.table_name
 WHERE NOT el.has_key
   AND (NOT (rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
             AND rc.table_name = rc.referenced_table)
        OR NOT el.single_valued)
)
)
UNION ALL
(
(
-- A table, reached over each foreign key the table the path stands at declares toward it.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       rc.source_name, rc.table_schema, rc.table_name,
       t.table_source_name, t.table_schema, t.table_name, 'INFERRED_KEY',
       rc.source_name, rc.table_schema, rc.table_name, rc.constraint_name, TRUE,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_referential_constraint rc
    ON rc.referenced_source_name = t.table_source_name AND rc.referenced_schema = t.table_schema
   AND rc.referenced_table = t.table_name
 WHERE NOT el.has_key
   AND (NOT (rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
             AND rc.table_name = rc.referenced_table)
        OR el.single_valued)
UNION ALL
-- A table, reached from a function's derived table by the named table's primary key, its columns
-- matched by name among the derived table's.
SELECT DISTINCT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       n.source_name, n.table_schema, n.table_name,
       t.table_source_name, t.table_schema, t.table_name, 'MATCHED_KEY',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_name_matched_key_column n
    ON n.to_source_name = t.table_source_name AND n.to_schema = t.table_schema
   AND n.to_table = t.table_name
 WHERE NOT el.has_key
)
UNION ALL
(
-- A @routine: a call made from whichever table the path stands at, landing on its function's
-- derived table, one move per routine the element names.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       fn.source_name, fn.table_schema, fn.table_name, 'ROUTINE',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), er.routine_source_name, er.table_schema, er.routine_name
  FROM element el
  JOIN graphitron_path_element_routine er
    ON er.graph_name = el.graph_name AND er.source_name = el.source_name
   AND er.source_line = el.element_line AND er.source_column = el.element_column
  JOIN sql_table fn
    ON fn.source_name = er.routine_source_name AND fn.table_schema = er.table_schema
   AND fn.table_name = er.routine_name
UNION ALL
(
-- A condition alone: its method's second parameter names where it lands, one move per table it
-- names, and its first, where it names a table, is the only table it departs; a first parameter
-- naming no table departs any.
SELECT DISTINCT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       d.source_name, d.table_schema, d.table_name,
       arrives.source_name, arrives.table_schema, arrives.table_name, 'METHOD',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM element el
  JOIN graphitron_path_element_method pm
    ON pm.graph_name = el.graph_name AND pm.source_name = el.source_name
   AND pm.source_line = el.element_line AND pm.source_column = el.element_column
  JOIN code_method_parameter ap
    ON ap.source_name = pm.method_source_name AND ap.class_name = pm.method_class_name
   AND ap.method_name = pm.method_name AND ap.descriptor = pm.method_descriptor AND ap.position = 1
  JOIN store_graph_source am ON am.graph_name = el.graph_name
  JOIN sql_table arrives ON arrives.source_name = am.source_name AND arrives.class_fqn = ap.erased_class
  LEFT JOIN code_method_parameter dp
    ON dp.source_name = pm.method_source_name AND dp.class_name = pm.method_class_name
   AND dp.method_name = pm.method_name AND dp.descriptor = pm.method_descriptor AND dp.position = 0
  LEFT JOIN sql_table d ON d.source_name = am.source_name AND d.class_fqn = dp.erased_class
 WHERE NOT el.has_key AND NOT el.has_table
UNION ALL
-- The step no element writes: where a read's written path has ended on a function's derived table
-- and the claim reaches a @table type, from the derived table to that table by its primary key's
-- columns matched by name. A derived table exposing none of them leaves the path on the function.
SELECT DISTINCT cl.graph_name, cl.claim_coordinate, cl.claim_target_type,
       e.place + 1 - cl.first_place, CAST(NULL AS INT), CAST(NULL AS VARCHAR), CAST(NULL AS INT),
       CAST(NULL AS INT), CAST(NULL AS VARCHAR), CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       n.source_name, n.table_schema, n.table_name,
       b.table_source_name, b.table_schema, b.table_name, 'MATCHED_KEY',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM claim cl
  JOIN graphitron_ast_path_entry e
    ON e.graph_name = cl.graph_name AND e.source_name = cl.source_name
   AND e.anchor_line = cl.anchor_line AND e.anchor_column = cl.anchor_column
  JOIN graphitron_tabletype b
    ON b.graph_name = cl.graph_name AND b.type_name = cl.claim_target_type
  JOIN sql_name_matched_key_column n
    ON n.to_source_name = b.table_source_name AND n.to_schema = b.table_schema
   AND n.to_table = b.table_name
 WHERE NOT cl.on_mutation
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry nx
                    WHERE nx.graph_name = e.graph_name AND nx.source_name = e.source_name
                      AND nx.anchor_line = e.anchor_line AND nx.anchor_column = e.anchor_column
                      AND nx.place = e.place + 1)
)
)
)
)
SELECT d.coordinate AS need_coordinate, d.target_type AS need_target_type, r.graph_name,
       r.claim_coordinate, r.claim_target_type, r.position, r.element_place, r.element_source_name,
       r.element_line, r.element_column, r.as_name, r.resolved, r.last_element, r.from_source_name,
       r.from_schema, r.from_table, r.to_source_name, r.to_schema, r.to_table, r.move,
       r.constraint_source_name, r.constraint_schema, r.constraint_table, r.constraint_name,
       r.fk_on_from, r.routine_source_name, r.routine_schema, r.routine_name
  FROM departure d
  JOIN claimed cr
    ON cr.graph_name = d.graph_name AND cr.coordinate = d.coordinate AND cr.target_type = d.target_type
  JOIN move r
    ON r.graph_name = cr.graph_name AND r.claim_coordinate = cr.claim_coordinate
   AND r.claim_target_type = cr.claim_target_type AND r.position = ?4
   AND (r.from_table IS NULL
        OR r.from_source_name = d.source_name AND r.from_schema = d.table_schema
           AND r.from_table = d.table_name)
 WHERE d.graph_name = ?1

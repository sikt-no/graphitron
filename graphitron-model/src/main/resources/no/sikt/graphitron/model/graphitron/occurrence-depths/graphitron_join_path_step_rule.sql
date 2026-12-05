-- The moves one written element of each claim allows at the position ?3, from where each need of an
-- occurrence at the depth ?2 stands: its start at position 0, the step it took at the position before
-- after that, each with the claim it follows, as graphitron_path_need_followed_claim states it. A move
-- departs that table, or any table where it names none; the element's own row, with no destination,
-- is what a stop reports.
SELECT d.coordinate AS need_coordinate, d.target_type AS need_target_type, r.graph_name,
       r.claim_coordinate, r.claim_target_type, r.position, r.element_place, r.element_source_name,
       r.element_line, r.element_column, r.as_name, r.resolved, r.last_element, r.from_source_name,
       r.from_schema, r.from_table, r.to_source_name, r.to_schema, r.to_table, r.move,
       r.constraint_source_name, r.constraint_schema, r.constraint_table, r.constraint_name,
       r.fk_on_from, r.routine_source_name, r.routine_schema, r.routine_name
  -- Where each need stands before the position ?3: its start at position 0, and the step it took at
  -- the position before after that.
  FROM (SELECT n.graph_name, n.coordinate, n.target_type, n.start_source_name, n.start_schema,
               n.start_table
          FROM graphitron_path_need_table n
         WHERE n.graph_name = ?1 AND 0 = ?3
        UNION ALL
        SELECT s.graph_name, s.coordinate, s.target_type, s.to_source_name, s.to_schema, s.to_table
          FROM graphitron_join_path_step s
         WHERE s.graph_name = ?1 AND s.position + 1 = ?3)
       d (graph_name, coordinate, target_type, source_name, table_schema, table_name)
  JOIN graphitron_path_need_followed_claim cr
    ON cr.graph_name = d.graph_name AND cr.coordinate = d.coordinate AND cr.target_type = d.target_type
  JOIN graphitron_occurrence o
    ON o.graph_name = cr.graph_name AND o.coordinate = cr.coordinate AND o.depth = ?2
  -- The moves each written element of a claim allows at the position ?3, off the elements
  -- graphitron_join_path_claim_element states. The arms of the union are bracketed as a balanced
  -- tree, about log2 n deep rather than one level an arm: H2 keeps a parsed copy of a union at every
  -- level of its nesting.
  JOIN (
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
  FROM graphitron_join_path_claim_element el
 WHERE el.graph_name = ?1 AND el.position = ?3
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
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_join_path_key_move m
    ON m.graph_name = el.graph_name AND m.claim_coordinate = el.claim_coordinate
   AND m.claim_target_type = el.claim_target_type AND m.position = el.position
  JOIN sql_referential_constraint rc
    ON rc.source_name = m.constraint_source_name AND rc.table_schema = m.constraint_schema
   AND rc.table_name = m.constraint_table AND rc.constraint_name = m.constraint_name
 WHERE el.graph_name = ?1 AND el.position = ?3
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
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_path_element_primary_key pk
    ON pk.graph_name = el.graph_name AND pk.source_name = el.source_name
   AND pk.source_line = el.element_line AND pk.source_column = el.element_column
  JOIN graphitron_join_path_claim c
    ON c.graph_name = el.graph_name AND c.element_coordinate = el.claim_coordinate
   AND c.target_type = el.claim_target_type
 WHERE el.graph_name = ?1 AND el.position = ?3 AND el.sole AND c.single_valued
UNION ALL
-- A table, reached over each foreign key it declares toward the table the path stands at.
SELECT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       rc.referenced_source_name, rc.referenced_schema, rc.referenced_table,
       t.table_source_name, t.table_schema, t.table_name, 'INFERRED_KEY',
       rc.source_name, rc.table_schema, rc.table_name, rc.constraint_name, FALSE,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = t.table_source_name AND rc.table_schema = t.table_schema
   AND rc.table_name = t.table_name
  JOIN graphitron_join_path_claim c
    ON c.graph_name = el.graph_name AND c.element_coordinate = el.claim_coordinate
   AND c.target_type = el.claim_target_type
 WHERE el.graph_name = ?1 AND el.position = ?3 AND NOT el.has_key
   AND (NOT (rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
             AND rc.table_name = rc.referenced_table)
        OR NOT c.single_valued)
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
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_referential_constraint rc
    ON rc.referenced_source_name = t.table_source_name AND rc.referenced_schema = t.table_schema
   AND rc.referenced_table = t.table_name
  JOIN graphitron_join_path_claim c
    ON c.graph_name = el.graph_name AND c.element_coordinate = el.claim_coordinate
   AND c.target_type = el.claim_target_type
 WHERE el.graph_name = ?1 AND el.position = ?3 AND NOT el.has_key
   AND (NOT (rc.source_name = rc.referenced_source_name AND rc.table_schema = rc.referenced_schema
             AND rc.table_name = rc.referenced_table)
        OR c.single_valued)
UNION ALL
-- A table, reached from a function's derived table by the named table's primary key, its columns
-- matched by name among the derived table's.
SELECT DISTINCT el.graph_name, el.claim_coordinate, el.claim_target_type, el.position, el.place,
       el.source_name, el.element_line, el.element_column, el.as_name, CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       n.source_name, n.table_schema, n.table_name,
       t.table_source_name, t.table_schema, t.table_name, 'MATCHED_KEY',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_path_element_table t
    ON t.graph_name = el.graph_name AND t.source_name = el.source_name
   AND t.source_line = el.element_line AND t.source_column = el.element_column
  JOIN sql_name_matched_key_column n
    ON n.to_source_name = t.table_source_name AND n.to_schema = t.table_schema
   AND n.to_table = t.table_name
 WHERE el.graph_name = ?1 AND el.position = ?3 AND NOT el.has_key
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
  FROM graphitron_join_path_claim_element el
  JOIN graphitron_path_element_routine er
    ON er.graph_name = el.graph_name AND er.source_name = el.source_name
   AND er.source_line = el.element_line AND er.source_column = el.element_column
  JOIN sql_table fn
    ON fn.source_name = er.routine_source_name AND fn.table_schema = er.table_schema
   AND fn.table_name = er.routine_name
 WHERE el.graph_name = ?1 AND el.position = ?3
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
  FROM graphitron_join_path_claim_element el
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
 WHERE el.graph_name = ?1 AND el.position = ?3 AND NOT el.has_key AND NOT el.has_table
UNION ALL
-- The step no element writes: where a read's written path has ended on a function's derived table
-- and the claim reaches a @table type, from the derived table to that table by its primary key's
-- columns matched by name. A derived table exposing none of them leaves the path on the function.
-- Never on a mutation's field: the write's statement holds its locks, so nothing is joined onward
-- in it, and what the write returns is lifted onto its table's rows, or read off by a payload's data
-- field, in a statement of its own.
SELECT DISTINCT cl.graph_name, cl.element_coordinate, cl.target_type,
       e.place + 1 - cl.first_place, CAST(NULL AS INT), CAST(NULL AS VARCHAR), CAST(NULL AS INT),
       CAST(NULL AS INT), CAST(NULL AS VARCHAR), CAST(NULL AS BOOLEAN), CAST(NULL AS BOOLEAN),
       n.source_name, n.table_schema, n.table_name,
       b.table_source_name, b.table_schema, b.table_name, 'MATCHED_KEY',
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_join_path_claim cl
  LEFT JOIN graphitron_field f
    ON f.graph_name = cl.graph_name AND f.coordinate = cl.element_coordinate
  LEFT JOIN graphql_root_operation ro ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
  JOIN graphitron_ast_path_entry e
    ON e.graph_name = cl.graph_name AND e.source_name = cl.source_name
   AND e.anchor_line = cl.source_line AND e.anchor_column = cl.source_column
  JOIN graphitron_tabletype b
    ON b.graph_name = cl.graph_name AND b.type_name = cl.target_type
  JOIN sql_name_matched_key_column n
    ON n.to_source_name = b.table_source_name AND n.to_schema = b.table_schema
   AND n.to_table = b.table_name
 WHERE cl.graph_name = ?1 AND cl.single_valued IS NOT NULL
   AND e.place + 1 - cl.first_place = ?3
   AND NOT CASE WHEN ro.operation = 'MUTATION' THEN TRUE ELSE FALSE END
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry nx
                    WHERE nx.graph_name = e.graph_name AND nx.source_name = e.source_name
                      AND nx.anchor_line = e.anchor_line AND nx.anchor_column = e.anchor_column
                      AND nx.place = e.place + 1)
)
)
)
       ) r (graph_name, claim_coordinate, claim_target_type, position, element_place,
            element_source_name, element_line, element_column, as_name, resolved, last_element,
            from_source_name, from_schema, from_table, to_source_name, to_schema, to_table, move,
            constraint_source_name, constraint_schema, constraint_table, constraint_name, fk_on_from,
            routine_source_name, routine_schema, routine_name)
    ON r.graph_name = cr.graph_name AND r.claim_coordinate = cr.claim_coordinate
   AND r.claim_target_type = cr.claim_target_type
   AND (r.from_table IS NULL
        OR r.from_source_name = d.source_name AND r.from_schema = d.table_schema
           AND r.from_table = d.table_name)
 WHERE d.graph_name = ?1

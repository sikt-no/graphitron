-- The spelled-tables stage's own defects: a written table name judged against what it resolves to,
-- and an ordering whose @mutation(table:) exemption reads the same resolution.
-- A @table naming a table-valued function. A type is not bound to a function: the field carrying
-- @routine binds its return type to the routine's result, so the directive names something a type
-- cannot stand on. Reported at the @table, with the spelling as written.
SELECT DISTINCT t.graph_name, t.source_name, t.source_line, t.source_column,
       'TABLE_NAMES_ROUTINE' AS code, COALESCE(te.table_ref, t.coordinate) AS detail, 'spelled-tables' AS stage
  FROM graphitron_directive_application_authored t
  LEFT JOIN graphitron_ast_table_entry te
    ON te.graph_name = t.graph_name AND te.source_name = t.source_name
   AND te.source_line = t.source_line AND te.source_column = t.source_column
  JOIN graphitron_spelled_table sp
    ON sp.graph_name = t.graph_name AND sp.spelling = COALESCE(te.table_ref, t.coordinate)
  JOIN sql_table st
    ON st.source_name = sp.table_source_name AND st.table_schema = sp.table_schema
   AND st.table_name = sp.table_name
 WHERE t.graph_name = ?1 AND (t.directive_name = 'table'
   AND st.table_type = 'FUNCTION')
UNION ALL
-- A @table naming nothing the catalog holds: no candidate at all for its spelling. Reported at the
-- @table with the spelling as written. A graph captured with no catalog has said nothing about any
-- table, so no name it writes is wrong yet, on the terms the code-reference arm states for classes.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'TABLE_UNRESOLVED' AS code, COALESCE(te.table_ref, t.coordinate) AS detail, 'spelled-tables' AS stage
  FROM graphitron_directive_application_authored t
  LEFT JOIN graphitron_ast_table_entry te
    ON te.graph_name = t.graph_name AND te.source_name = t.source_name
   AND te.source_line = t.source_line AND te.source_column = t.source_column
 WHERE t.graph_name = ?1 AND (t.directive_name = 'table'
   AND NOT EXISTS (SELECT 1 FROM graphitron_spelled_table sp
                    WHERE sp.graph_name = t.graph_name
                      AND sp.spelling = COALESCE(te.table_ref, t.coordinate))
   AND EXISTS (SELECT 1 FROM sql_table st
                WHERE st.source_name IN (SELECT g.source_name FROM store_graph_source g
                                          WHERE g.graph_name = ?1)))
UNION ALL
-- A @table naming a table two schemas declare. The spelling has candidates and more than one, so
-- the type would be bound to whichever a reader happened to pick; qualifying it with the schema
-- settles it. Reported once per @table.
SELECT DISTINCT t.graph_name, t.source_name, t.source_line, t.source_column,
       'TABLE_AMBIGUOUS' AS code, COALESCE(te.table_ref, t.coordinate) AS detail, 'spelled-tables' AS stage
  FROM graphitron_directive_application_authored t
  LEFT JOIN graphitron_ast_table_entry te
    ON te.graph_name = t.graph_name AND te.source_name = t.source_name
   AND te.source_line = t.source_line AND te.source_column = t.source_column
  JOIN graphitron_spelled_table sp
    ON sp.graph_name = t.graph_name AND sp.spelling = COALESCE(te.table_ref, t.coordinate)
 WHERE t.graph_name = ?1 AND (t.directive_name = 'table'
   AND sp.candidates > 1)
UNION ALL
-- A @mutation(table:) naming nothing the catalog holds, or a table two schemas declare, at the
-- @mutation with the spelling as written: the write would be rooted on no table, or on whichever a
-- reader happened to pick. Judged as a @table's spelling is, and only where the graph has a catalog.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_spelled_table sp
                          WHERE sp.graph_name = m.graph_name AND sp.spelling = m.table_ref)
            THEN 'TABLE_AMBIGUOUS' ELSE 'TABLE_UNRESOLVED' END AS code,
       m.table_ref AS detail, 'spelled-tables' AS stage
  FROM graphitron_ast_mutation_entry m
  JOIN graphitron_directive_application_authored a
    ON a.graph_name = m.graph_name AND a.source_name = m.source_name
   AND a.source_line = m.source_line AND a.source_column = m.source_column
   AND a.directive_name = 'mutation'
 WHERE m.graph_name = ?1 AND m.table_ref IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_spelled_table sp
                    WHERE sp.graph_name = m.graph_name AND sp.spelling = m.table_ref
                      AND sp.candidates = 1)
   AND EXISTS (SELECT 1 FROM sql_table st
                WHERE st.source_name IN (SELECT g.source_name FROM store_graph_source g
                                          WHERE g.graph_name = ?1))
UNION ALL
-- A declared ordering on a field read once per participant, at the directive that declared it. The
-- branches are combined on their primary keys and nothing carries the declaration down onto one, so
-- the rows arrive in participant primary-key order whatever was declared. Graphitron does not
-- lower it yet, which is why this rests on UNSUPPORTED. One case is lowered, and it is excluded
-- by transcribing the classifier's precedence: a field on the query root, list-shaped (a list, or
-- a connection, authored or @asConnection-built), that reaches the multitable read rather than an
-- earlier route (@service, a Node named type, @routine). A new route ahead of that read owes a
-- clause here. A lookup declares no ordering at all, ORDER_ON_LOOKUP's, so it owes none, and a
-- @service sorts its own list, ORDER_ON_SERVICE's, though a single value of one is judged here.
SELECT o.graph_name, o.source_name, o.source_line, o.source_column,
       'ORDERING_ACROSS_PARTICIPANTS' AS code, o.detail, 'spelled-tables' AS stage
  FROM (SELECT d.graph_name, fe.type_name, fe.field_name,
               d.source_name, d.source_line, d.source_column, 'defaultOrder' AS detail
          FROM graphitron_directive_application_authored d
          JOIN graphql_field_element fe
            ON fe.graph_name = d.graph_name AND fe.coordinate = d.coordinate
         WHERE d.directive_name = 'defaultOrder'
        UNION ALL
        SELECT ob.graph_name, ae.type_name, ae.field_name,
               ob.source_name, ob.source_line, ob.source_column, 'orderBy'
          FROM graphitron_directive_application_authored ob
          JOIN graphql_argument_element ae
            ON ae.graph_name = ob.graph_name AND ae.coordinate = ob.coordinate
         WHERE ob.directive_name = 'orderBy') o
 WHERE o.graph_name = ?1 AND (o.source_name IS NOT NULL
   -- Read once per participant: the target binds no table of its own and has a table-bound
   -- member, and no @mutation(table:) names where the statement is rooted instead.
   AND EXISTS (SELECT 1 FROM graphitron_field_target ft
                 JOIN graphitron_type_member m
                   ON m.graph_name = ft.graph_name AND m.container_name = ft.target_type_name
                 JOIN graphitron_tabletype bt
                   ON bt.graph_name = m.graph_name AND bt.type_name = m.member_type_name
                WHERE ft.graph_name = o.graph_name AND ft.type_name = o.type_name
                  AND ft.field_name = o.field_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type cb
                                   WHERE cb.graph_name = ft.graph_name
                                     AND cb.type_name = ft.target_type_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored sv
                    WHERE sv.graph_name = o.graph_name AND sv.coordinate = o.type_name || '.' || o.field_name
                      AND sv.directive_name = 'service'
                      AND EXISTS (SELECT 1 FROM graphitron_field_many m
                                   WHERE m.graph_name = o.graph_name AND m.type_name = o.type_name
                                     AND m.field_name = o.field_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_authored mu
                     JOIN graphitron_ast_mutation_entry me
                       ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
                      AND me.source_line = mu.source_line AND me.source_column = mu.source_column
                     JOIN graphitron_spelled_table sp
                       ON sp.graph_name = me.graph_name AND sp.spelling = me.table_ref
                      AND sp.candidates = 1
                    WHERE mu.graph_name = o.graph_name
                      AND mu.coordinate = o.type_name || '.' || o.field_name
                      AND mu.directive_name = 'mutation')
   AND NOT (EXISTS (SELECT 1 FROM graphql_root_operation ro
                     WHERE ro.graph_name = o.graph_name AND ro.operation = 'QUERY'
                       AND ro.type_name = o.type_name)
            AND EXISTS (SELECT 1 FROM graphitron_field f
                          JOIN graphitron_field_target ft
                            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                           AND ft.field_name = f.field_name
                         WHERE f.graph_name = o.graph_name AND f.type_name = o.type_name
                           AND f.field_name = o.field_name
                           AND (f.is_list OR ft.wrapper_type_name IS NOT NULL)
                           AND f.named_type <> 'Node')
            AND NOT EXISTS (SELECT 1 FROM graphql_directive_application se
                             WHERE se.graph_name = o.graph_name
                               AND se.coordinate = o.type_name || '.' || o.field_name
                               AND se.directive_name = 'service')
            AND NOT EXISTS (SELECT 1 FROM graphql_directive_application ra
                              JOIN graphitron_ast_routine_entry re
                                ON re.graph_name = ra.graph_name AND re.source_name = ra.source_name
                               AND re.source_line = ra.source_line
                               AND re.source_column = ra.source_column
                             WHERE ra.graph_name = o.graph_name
                               AND ra.coordinate = o.type_name || '.' || o.field_name
                               AND ra.directive_name = 'routine')))

-- Need defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect.
-- A query root's @routine read whose path ends on the routine, no step leaving its result, and whose
-- field's target is bound to another table than the routine's result, at the @routine: no foreign
-- key out of the result reaches the target's table, so the path has to be written. The detail is the
-- target's table.
SELECT p.graph_name, da.source_name, da.source_line, da.source_column,
       'NO_ROUTE_TO_TARGET' AS code, tt.table_name AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_routine pr ON pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  -- The @routine the producer calls, the field's first, where it is written.
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'routine' AND da.ordinal = 0
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE p.graph_name = ?1 AND p.start = 'ROOT'
   AND NOT (tt.table_source_name = pr.routine_source_name AND tt.table_schema = pr.table_schema
            AND tt.table_name = pr.routine_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s
                    WHERE s.graph_name = f.graph_name AND s.coordinate = f.coordinate)
UNION ALL
-- A filter term whose need starts on a table the field's rows are on and lands on another with no
-- join path between them, whose column is on that other table, at the term's declaration: the filter
-- compares on the row's own table, and nothing says how to reach the column from it. An argument
-- of a root field returning an interface with a table of its own lands on each member's table from
-- the interface's, unless the interface carries @discriminate and its arguments land on its own
-- table, and no path is inferred for an argument. A term an override suppresses, or the key
-- of a @lookupKey, is no filter's. The detail names the two tables.
SELECT DISTINCT ft.graph_name, el.source_name, el.source_line, el.source_column, 'NO_ROUTE_TO_TARGET',
       MIN(pn.start_schema || '.' || pn.start_table || ' to ' || pn.landing_schema || '.' || pn.landing_table),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = ft.graph_name AND pn.coordinate = ft.coordinate
   AND pn.start_source_name = ft.table_source_name AND pn.start_schema = ft.table_schema
   AND pn.start_table = ft.table_name
  JOIN graphitron_occurrence_column oc
    ON oc.graph_name = pn.graph_name AND oc.coordinate = pn.coordinate
   AND oc.table_source_name = pn.landing_source_name AND oc.table_schema = pn.landing_schema
   AND oc.table_name = pn.landing_table
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE ft.graph_name = ?1 AND NOT (pn.landing_source_name = pn.start_source_name AND pn.landing_schema = pn.start_schema
            AND pn.landing_table = pn.start_table)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path jp
                    WHERE jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                      AND jp.target_type = pn.target_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                     JOIN graphitron_directive_application k
                       ON k.graph_name = ao.graph_name AND k.coordinate = ao.element_coordinate
                      AND k.directive_name = 'lookupKey'
                    WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate)
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- An output field's need for a table-bound type that no claim covers, neither one at the field nor
-- one at the same-named field of an interface its type implements, between two tables the paths
-- cannot infer a join for, at the field's declaration. The tables share no foreign key, or they are
-- one table with no self-referencing key, which is NO_ROUTE_TO_TARGET; or more than one joins them,
-- in either direction or as self-referencing keys, which is ROUTE_AMBIGUOUS, naming the keys to choose between:
-- both where there are two, else how many, the first and last by name. A routine's derived table
-- reaches its landing by the landing's primary key, its columns matched by name, so one missing a
-- primary-key column is NO_ROUTE_TO_TARGET naming the first missing, and none is ambiguous. A need
-- starting where it lands is no defect where a producer lifted it onto that table, its own @service
-- or its parent's service or write, which is an empty path, however many self-referencing keys. The paths of the needs one route joins
-- are written by the path stage. One
-- row per field and code, naming a pair of tables, the first by name where the field is reached
-- from several.
SELECT u.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN u.routes = 0 THEN 'NO_ROUTE_TO_TARGET' ELSE 'ROUTE_AMBIGUOUS' END,
       MIN(u.start_schema || '.' || u.start_table || ' to ' || u.landing_schema || '.'
           || u.landing_table
           || CASE WHEN u.routes = 0 AND u.start_schema = u.landing_schema
                        AND u.start_table = u.landing_table
                   THEN ', which takes a written path: the primary-key self-join {key: "'
                        || COALESCE(pk.constraint_name, u.landing_table || '_pkey')
                        || '"} or a self-referencing key'
                   WHEN u.routes = 0 AND u.missing_column IS NOT NULL
                   THEN ', whose result has no column ' || u.missing_column || ' of the primary key'
                   WHEN u.routes = 0 AND u.start_function = 1 THEN ', which has no primary key'
                   WHEN u.routes = 0 THEN ''
                   -- the first key by name and the last, whichever end declares them
                   WHEN u.routes = 2
                   THEN ' by ' || CASE WHEN u.landing_first IS NULL OR u.start_first <= u.landing_first
                                       THEN COALESCE(u.start_first, u.landing_first)
                                       ELSE u.landing_first END
                        || ' or ' || CASE WHEN u.landing_last IS NULL OR u.start_last >= u.landing_last
                                          THEN COALESCE(u.start_last, u.landing_last)
                                          ELSE u.landing_last END
                   ELSE ' by ' || CAST(u.routes AS VARCHAR) || ' keys, '
                        || CASE WHEN u.landing_first IS NULL OR u.start_first <= u.landing_first
                                THEN COALESCE(u.start_first, u.landing_first)
                                ELSE u.landing_first END
                        || ' to ' || CASE WHEN u.landing_last IS NULL OR u.start_last >= u.landing_last
                                          THEN COALESCE(u.start_last, u.landing_last)
                                          ELSE u.landing_last END END), 'occurrence-depth-defects'
  FROM (SELECT x.graph_name, x.element_coordinate, x.start_schema, x.start_table,
               x.landing_source_name, x.landing_schema, x.landing_table, x.routes, x.missing_column, x.start_function,
               -- the first and last key by name declared on the start, and on the landing
               CASE WHEN x.routes > 1 THEN
                 (SELECT MIN(rc.constraint_name) FROM sql_referential_constraint rc
                   WHERE rc.source_name = x.start_source_name
                     AND rc.table_schema = x.start_schema AND rc.table_name = x.start_table
                     AND rc.referenced_source_name = x.landing_source_name
                     AND rc.referenced_schema = x.landing_schema
                     AND rc.referenced_table = x.landing_table) END AS start_first,
               CASE WHEN x.routes > 1 THEN
                 (SELECT MAX(rc.constraint_name) FROM sql_referential_constraint rc
                   WHERE rc.source_name = x.start_source_name
                     AND rc.table_schema = x.start_schema AND rc.table_name = x.start_table
                     AND rc.referenced_source_name = x.landing_source_name
                     AND rc.referenced_schema = x.landing_schema
                     AND rc.referenced_table = x.landing_table) END AS start_last,
               CASE WHEN x.routes > 1 THEN
                 (SELECT MIN(rc.constraint_name) FROM sql_referential_constraint rc
                   WHERE rc.source_name = x.landing_source_name
                     AND rc.table_schema = x.landing_schema AND rc.table_name = x.landing_table
                     AND rc.referenced_source_name = x.start_source_name
                     AND rc.referenced_schema = x.start_schema
                     AND rc.referenced_table = x.start_table) END AS landing_first,
               CASE WHEN x.routes > 1 THEN
                 (SELECT MAX(rc.constraint_name) FROM sql_referential_constraint rc
                   WHERE rc.source_name = x.landing_source_name
                     AND rc.table_schema = x.landing_schema AND rc.table_name = x.landing_table
                     AND rc.referenced_source_name = x.start_source_name
                     AND rc.referenced_schema = x.start_schema
                     AND rc.referenced_table = x.start_table) END AS landing_last
          FROM (SELECT n.graph_name, o.element_coordinate, o.parent_coordinate, n.start_source_name,
                       n.start_schema, n.start_table, n.landing_source_name, n.landing_schema,
                       n.landing_table,
                       -- the first primary-key column of the landing, by name, that a routine's
                       -- derived table it starts on has no column of that name for
                       (SELECT MIN(cc.column_name) FROM sql_primary_key pk
                          JOIN sql_constraint_column cc
                            ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
                           AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
                         WHERE pk.source_name = n.landing_source_name
                           AND pk.table_schema = n.landing_schema AND pk.table_name = n.landing_table
                           AND EXISTS (SELECT 1 FROM sql_table fn
                                        WHERE fn.source_name = n.start_source_name
                                          AND fn.table_schema = n.start_schema
                                          AND fn.table_name = n.start_table
                                          AND fn.table_type = 'FUNCTION')
                           AND NOT EXISTS (SELECT 1 FROM sql_column fc
                                            WHERE fc.source_name = n.start_source_name
                                              AND fc.table_schema = n.start_schema
                                              AND fc.table_name = n.start_table
                                              AND fc.column_name = cc.column_name))
                         AS missing_column,
                       CASE WHEN EXISTS (SELECT 1 FROM sql_table fn
                                          WHERE fn.source_name = n.start_source_name
                                            AND fn.table_schema = n.start_schema
                                            AND fn.table_name = n.start_table
                                            AND fn.table_type = 'FUNCTION') THEN 1 ELSE 0 END
                         AS start_function,
                       -- how many routes join the two tables: where they are one its
                       -- self-referencing keys, the one pair of the table with itself; from a
                       -- routine's derived table one where every primary-key column of the landing
                       -- is among its columns by name, else none; otherwise the foreign keys
                       CASE WHEN n.start_source_name = n.landing_source_name
                                 AND n.start_schema = n.landing_schema
                                 AND n.start_table = n.landing_table
                            THEN COALESCE((SELECT r.constraints FROM sql_table_reference r
                                            WHERE r.source_name = n.start_source_name
                                              AND r.table_schema = n.start_schema
                                              AND r.table_name = n.start_table
                                              AND r.referenced_source_name = n.start_source_name
                                              AND r.referenced_schema = n.start_schema
                                              AND r.referenced_table = n.start_table), 0)
                            WHEN EXISTS (SELECT 1 FROM sql_table fn
                                          WHERE fn.source_name = n.start_source_name
                                            AND fn.table_schema = n.start_schema
                                            AND fn.table_name = n.start_table
                                            AND fn.table_type = 'FUNCTION')
                            THEN CASE WHEN EXISTS (SELECT 1 FROM sql_primary_key pk
                                                    WHERE pk.source_name = n.landing_source_name
                                                      AND pk.table_schema = n.landing_schema
                                                      AND pk.table_name = n.landing_table)
                                       AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                                                         JOIN sql_constraint_column cc
                                                           ON cc.source_name = pk.source_name
                                                          AND cc.table_schema = pk.table_schema
                                                          AND cc.table_name = pk.table_name
                                                          AND cc.constraint_name = pk.constraint_name
                                                        WHERE pk.source_name = n.landing_source_name
                                                          AND pk.table_schema = n.landing_schema
                                                          AND pk.table_name = n.landing_table
                                                          AND NOT EXISTS (
                                                            SELECT 1 FROM sql_column fc
                                                             WHERE fc.source_name = n.start_source_name
                                                               AND fc.table_schema = n.start_schema
                                                               AND fc.table_name = n.start_table
                                                               AND fc.column_name = cc.column_name))
                                      THEN 1 ELSE 0 END
                            ELSE COALESCE((SELECT r.constraints FROM sql_table_reference r
                                            WHERE r.source_name = n.start_source_name
                                              AND r.table_schema = n.start_schema
                                              AND r.table_name = n.start_table
                                              AND r.referenced_source_name = n.landing_source_name
                                              AND r.referenced_schema = n.landing_schema
                                              AND r.referenced_table = n.landing_table), 0)
                               + COALESCE((SELECT r.constraints FROM sql_table_reference r
                                            WHERE r.source_name = n.landing_source_name
                                              AND r.table_schema = n.landing_schema
                                              AND r.table_name = n.landing_table
                                              AND r.referenced_source_name = n.start_source_name
                                              AND r.referenced_schema = n.start_schema
                                              AND r.referenced_table = n.start_table), 0) END
                         AS routes
                  FROM graphitron_path_need_table n
                  JOIN graphitron_occurrence o
                    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
                  JOIN graphitron_tabletype tt
                    ON tt.graph_name = n.graph_name AND tt.type_name = n.target_type
                 WHERE n.graph_name = ?1 AND n.landing_table IS NOT NULL
                   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim jc
                                    WHERE jc.graph_name = o.graph_name
                                      AND jc.element_coordinate = o.element_coordinate
                                      AND (jc.claim_kind <> 'REFERENCE_FOR'
                                           OR jc.target_type = n.target_type))
                   AND NOT EXISTS (SELECT 1 FROM graphitron_field f
                                     JOIN graphql_implements_interface ii
                                       ON ii.graph_name = f.graph_name AND ii.type_name = f.type_name
                                     JOIN graphitron_field inf
                                       ON inf.graph_name = ii.graph_name
                                      AND inf.type_name = ii.interface_name
                                      AND inf.field_name = f.field_name
                                     JOIN graphitron_join_path_claim jc
                                       ON jc.graph_name = inf.graph_name
                                      AND jc.element_coordinate = inf.coordinate
                                    WHERE f.graph_name = o.graph_name
                                      AND f.coordinate = o.element_coordinate
                                      AND (jc.claim_kind <> 'REFERENCE_FOR'
                                           OR jc.target_type = n.target_type))) x
         WHERE x.graph_name = ?1 AND x.routes <> 1
           AND NOT (x.start_source_name = x.landing_source_name
                    AND x.start_schema = x.landing_schema AND x.start_table = x.landing_table
                    AND (EXISTS (SELECT 1 FROM graphitron_field sf
                                   JOIN graphitron_producer sp
                                     ON sp.graph_name = sf.graph_name AND sp.type_name = sf.type_name
                                    AND sp.field_name = sf.field_name
                                  WHERE sf.graph_name = x.graph_name
                                    AND sf.coordinate = x.element_coordinate AND sp.kind = 'SERVICE')
                         OR EXISTS (SELECT 1 FROM graphitron_occurrence po
                                  JOIN graphitron_field pf
                                    ON pf.graph_name = po.graph_name
                                   AND pf.coordinate = po.element_coordinate
                                  JOIN graphitron_producer pr
                                    ON pr.graph_name = pf.graph_name AND pr.type_name = pf.type_name
                                   AND pr.field_name = pf.field_name
                                 WHERE po.graph_name = x.graph_name
                                   AND po.coordinate = x.parent_coordinate AND po.kind = 'FIELD'
                                   AND pr.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE'))))) u
  JOIN graphql_ast_element_entry el
    ON el.graph_name = u.graph_name AND el.coordinate = u.element_coordinate
  LEFT JOIN sql_primary_key pk
    ON pk.source_name = u.landing_source_name AND pk.table_schema = u.landing_schema
   AND pk.table_name = u.landing_table
 WHERE u.graph_name = ?1
 GROUP BY u.graph_name, el.source_name, el.source_line, el.source_column,
          CASE WHEN u.routes = 0 THEN 'NO_ROUTE_TO_TARGET' ELSE 'ROUTE_AMBIGUOUS' END
UNION ALL
-- An implementation's field with no claim of its own covering a type it needs that inherits one for
-- it from two interfaces, neither extending the other, at the field's declaration, naming the two,
-- the first and last by name where there are more. An interface inherited from is one its type
-- implements whose same-named field has a claim covering the need, and that no other such interface
-- extends, an extending interface's claim overriding the one it redeclares.
SELECT a.graph_name, el.source_name, el.source_line, el.source_column, 'INHERITED_PATH_AMBIGUOUS',
       MIN(a.first_interface) || ' and ' || MAX(a.last_interface), 'occurrence-depth-defects'
  FROM (SELECT n.graph_name, o.element_coordinate, n.target_type,
               MIN(ii.interface_name) AS first_interface, MAX(ii.interface_name) AS last_interface
          FROM graphitron_path_need_table n
          JOIN graphitron_occurrence o
            ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
          JOIN graphitron_field f
            ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphql_implements_interface ii
            ON ii.graph_name = f.graph_name AND ii.type_name = f.type_name
          JOIN graphitron_field inf
            ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
           AND inf.field_name = f.field_name
          JOIN graphitron_join_path_claim jc
            ON jc.graph_name = inf.graph_name AND jc.element_coordinate = inf.coordinate
         WHERE n.graph_name = ?1 AND (jc.claim_kind <> 'REFERENCE_FOR' OR jc.target_type = n.target_type)
           AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim oc
                            WHERE oc.graph_name = o.graph_name
                              AND oc.element_coordinate = o.element_coordinate
                              AND (oc.claim_kind <> 'REFERENCE_FOR' OR oc.target_type = n.target_type))
           AND NOT EXISTS (SELECT 1 FROM graphql_implements_interface jj
                             JOIN graphql_implements_interface ext
                               ON ext.graph_name = jj.graph_name AND ext.type_name = jj.interface_name
                              AND ext.interface_name = ii.interface_name
                             JOIN graphitron_field jf
                               ON jf.graph_name = jj.graph_name AND jf.type_name = jj.interface_name
                              AND jf.field_name = f.field_name
                             JOIN graphitron_join_path_claim xc
                               ON xc.graph_name = jf.graph_name AND xc.element_coordinate = jf.coordinate
                            WHERE jj.graph_name = f.graph_name AND jj.type_name = f.type_name
                              AND (xc.claim_kind <> 'REFERENCE_FOR' OR xc.target_type = n.target_type))
         GROUP BY n.graph_name, o.element_coordinate, n.target_type
        HAVING COUNT(DISTINCT ii.interface_name) > 1) a
  JOIN graphql_ast_element_entry el
    ON el.graph_name = a.graph_name AND el.coordinate = a.element_coordinate
 WHERE a.graph_name = ?1
 GROUP BY a.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same at an argument or input field id: ID named for its target: the node its need reaches,
-- over a table with a column of the name, an argument's only where its field returns that node.
-- Reported at the declaration. The node is joined by name, the target's or the one over an input
-- field's landing, rather than looked up by table for every need, which H2 drives from the needs.
SELECT o.graph_name, COALESCE(f.source_name, a.source_name),
       COALESCE(f.source_line, a.source_line), COALESCE(f.source_column, a.source_column),
       'NODE_ID_SHADOWS_COLUMN', MIN(c.column_name), 'occurrence-depth-defects'
  FROM graphitron_occurrence o
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
  LEFT JOIN graphitron_node tn
    ON tn.graph_name = pn.graph_name AND tn.type_name = pn.target_type
  LEFT JOIN graphitron_node_table ln
    ON tn.type_name IS NULL AND o.kind = 'INPUT_FIELD'
   AND ln.graph_name = pn.graph_name AND ln.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
   AND ln.table_schema = COALESCE(jp.target_schema, pn.landing_schema) AND ln.table_name = COALESCE(jp.target_table, pn.landing_table)
  JOIN graphitron_tabletype bt
    ON bt.graph_name = pn.graph_name AND bt.type_name = COALESCE(tn.type_name, ln.node_type_name)
  JOIN sql_column c
    ON c.source_name = bt.table_source_name AND c.table_schema = bt.table_schema
   AND c.table_name = bt.table_name
   AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')
  LEFT JOIN graphql_field_element fe
    ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  LEFT JOIN graphql_field f
    ON f.graph_name = fe.graph_name AND f.type_name = fe.type_name AND f.field_name = fe.field_name
  LEFT JOIN graphql_argument_element ae
    ON ae.graph_name = o.graph_name AND ae.coordinate = o.element_coordinate
  LEFT JOIN graphql_argument a
    ON a.graph_name = ae.graph_name AND a.type_name = ae.type_name
   AND a.field_name = ae.field_name AND a.argument_name = ae.argument_name
 WHERE o.graph_name = ?1 AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT') AND o.name = 'id'
   AND COALESCE(f.named_type, a.named_type) = 'ID'
   AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
   AND COALESCE(f.source_line, a.source_line) IS NOT NULL
   AND (o.kind = 'INPUT_FIELD'
        OR NOT EXISTS (SELECT 1 FROM graphitron_path_need_table p2
                        WHERE p2.graph_name = pn.graph_name AND p2.coordinate = pn.coordinate
                          AND p2.target_type <> pn.target_type))
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN'))
 GROUP BY o.graph_name, COALESCE(f.source_name, a.source_name),
          COALESCE(f.source_line, a.source_line), COALESCE(f.source_column, a.source_column)
UNION ALL
-- A @referenceFor on an argument or input field of a field with no participants on tables of their own, at
-- the application, the detail naming the field, the first by name where an input field is read under
-- several. The path departs from the row a participant's read filters, so it has a meaning only where the
-- field returns a union or an interface with no table of its own. A field returning one type reads one
-- table, the path its arguments need written with @reference, and a field returning the discriminated
-- interface with a table needs the interface itself, its arguments and input fields landing on its table,
-- so no need targets a member and the path would be silently ignored.
SELECT rf.graph_name, rf.source_name, rf.source_line, rf.source_column, 'REFERENCE_FOR_MISPLACED',
       MIN(fo.element_coordinate), 'occurrence-depth-defects'
  FROM graphitron_join_path_claim rf
  JOIN graphitron_occurrence o
    ON o.graph_name = rf.graph_name AND o.element_coordinate = rf.element_coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_field f ON f.graph_name = fo.graph_name AND f.coordinate = fo.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE rf.graph_name = ?1 AND rf.claim_kind = 'REFERENCE_FOR'
   AND (EXISTS (SELECT 1 FROM graphitron_tabletype it
                 JOIN graphql_directive_application da
                   ON da.graph_name = it.graph_name AND da.coordinate = it.type_name
                  AND da.directive_name = 'discriminate'
                 JOIN graphitron_type_member m
                   ON m.graph_name = it.graph_name AND m.container_name = it.type_name
                WHERE it.graph_name = ft.graph_name AND it.type_name = ft.target_type_name
                  AND m.member_type_name = rf.target_type)
        OR EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
                      AND t.kind NOT IN ('UNION', 'INTERFACE')))
 GROUP BY rf.graph_name, rf.source_name, rf.source_line, rf.source_column

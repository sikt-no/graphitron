-- Source key handed rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_source_key, with the lift each starts,
-- for a child selection under rows its parent handed over rather than selected: a re-fetch of the
-- source's own rows, a selection whose path takes any step off the handed record, and a re-read of
-- the target's rows out of a routine's result. A handed table record is sure to hold its primary key
-- and nothing else, so a path off it is reached as one off a selected row is and keyed on that key.
-- Each is keyed on a primary key; a key table with no primary key gives a row with no constraint,
-- which KEY_TABLE_WITHOUT_PRIMARY_KEY refuses at the field. Every lift off records handed over starts
-- at the key's own table: whatever hands them, a write, a service, a routine read or an
-- @externalField's Field, at a root or under an object, its output is given, so the handed rows are
-- found by their key there and every step of the path is a hop after them; a handed key whose row is
-- gone misses as a row the path reaches nothing from does. The one first-hop start is the third
-- arm's, and it is given too: a re-read under a routine starts at the hop whose arrival columns are
-- exactly the target's primary key, the routine's rows locating the target's key table; where no such
-- hop is found the arm writes no row, rather than a start it did not find. A producer with several
-- needs, a union or an interface over several tables, starts no query, no one path reaching them
-- all: its source key is stated, its start NULL.
--
-- A re-fetch: every need's path is empty, the target's rows being the source's, a record or a
-- payload's rows of the field's own table under a type bound to no table; keyed on its primary key,
-- the target's. An empty path takes no hop, so the query starts at the key's table. Under a write's
-- payload the write's count says how many rows a parent holds, whatever the field declares, as
-- graphitron_occurrence_producer_cardinality states it. A delete's payload among them, whose rows are
-- gone and whose re-read REREAD_OF_DELETED_ROWS refuses. Elsewhere the field does.
SELECT p.graph_name,
       p.coordinate,
       'COLUMNS' AS read,
       CASE WHEN pc.coordinate IS NULL THEN CASE WHEN f.is_list THEN 'MANY' ELSE 'ONE' END
            ELSE pc.cardinality END AS arity,
       st.table_source_name AS key_source_name,
       st.table_schema AS key_schema,
       st.table_name AS key_table,
       k.constraint_name AS key_constraint,
       'TARGET' AS key_of,
       (SELECT CASE WHEN COUNT(*) = 1 THEN MIN(n.target_type) END
          FROM graphitron_path_need n
         WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate) AS path_target_type,
       CASE WHEN (SELECT COUNT(*) FROM graphitron_path_need n
                  WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate) > 1 THEN NULL ELSE 'KEY_TABLE' END AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
  LEFT JOIN sql_constraint k
    ON k.source_name = st.table_source_name AND k.table_schema = st.table_schema
   AND k.table_name = st.table_name AND k.constraint_type = 'PRIMARY KEY'
  LEFT JOIN graphitron_occurrence_producer_cardinality pc
    ON pc.graph_name = o.graph_name AND pc.coordinate = o.parent_coordinate
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                    WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
   -- The rows are a record handed over, by a service, a write or an @externalField's Field, the
   -- source's basis says, or a routine's; a plain type under a table-bound one passes a selected row.
   AND (st.basis = 'HANDED'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                      AND pp.kind = 'ROUTINE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source os
                    WHERE os.graph_name = st.graph_name AND os.coordinate = st.coordinate
                      AND os.tables = 'MANY')
   AND EXISTS (SELECT 1 FROM graphitron_path_need n
                WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                     LEFT JOIN graphitron_path pa
                       ON pa.graph_name = n.graph_name AND pa.coordinate = n.coordinate
                      AND pa.target_type = n.target_type
                    WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate
                      AND (pa.origin IS NULL OR pa.origin <> 'EMPTY'))
UNION ALL
-- A selection under a record handed over whose path takes a step, whatever key it rides, or whose
-- target is a union or an interface: keyed on the record table's primary key, the source's, read
-- off it, the one key the record is sure to hold. Under a write's payload the write's count says how
-- many rows a parent holds, as for a re-fetch; elsewhere a parent holds one. The query starts at the
-- key's own table, never at the first hop, whatever the producer handing the records and wherever it
-- sits: the records are handed over, never selected, the source's basis HANDED or a routine's rows,
-- so the producer's kind is one whose output is given (INSERT, UPDATE, DELETE, SERVICE, ROUTINE), or
-- no producer answers and an @externalField's Field or the caller hands them, never a load the store
-- starts where it likes (SELECT, LOOKUP), and every step of the path is a hop after the handed rows
-- are found by their key.
SELECT p.graph_name,
       p.coordinate,
       'COLUMNS' AS read,
       COALESCE(pc.cardinality, 'ONE') AS arity,
       st.table_source_name AS key_source_name,
       st.table_schema AS key_schema,
       st.table_name AS key_table,
       k.constraint_name AS key_constraint,
       'SOURCE' AS key_of,
       -- The need the query walks: the one whose first hop leaves on the key, else the producer's one need.
       COALESCE(ck.target_type,
                (SELECT CASE WHEN COUNT(*) = 1 THEN MIN(n.target_type) END
                   FROM graphitron_path_need n
                  WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)) AS path_target_type,
       CASE WHEN (SELECT COUNT(*) FROM graphitron_path_need n
                  WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate) > 1 THEN NULL ELSE 'KEY_TABLE' END AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
  LEFT JOIN sql_constraint k
    ON k.source_name = st.table_source_name AND k.table_schema = st.table_schema
   AND k.table_name = st.table_name AND k.constraint_type = 'PRIMARY KEY'
  LEFT JOIN graphitron_occurrence_producer_cardinality pc
    ON pc.graph_name = o.graph_name AND pc.coordinate = o.parent_coordinate
  LEFT JOIN graphitron_join_path_step_column_key ck
    ON ck.graph_name = p.graph_name AND ck.coordinate = p.coordinate AND ck.side = 'FROM'
   AND ck.key_source_name = st.table_source_name AND ck.key_schema = st.table_schema
   AND ck.key_table = st.table_name AND ck.key_constraint = k.constraint_name
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_first_hop fh
                WHERE fh.graph_name = ck.graph_name AND fh.coordinate = ck.coordinate
                  AND fh.target_type = ck.target_type AND fh.position = ck.position)
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
   -- The field is declared on a type bound to no table.
   AND EXISTS (SELECT 1 FROM graphitron_field f
                WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                  AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                                   WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name))
   -- The rows are a record handed over, by a service, a write or an @externalField's Field, the
   -- source's basis says, or a routine's; a plain type under a table-bound one passes a selected row.
   AND (st.basis = 'HANDED'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                      AND pp.kind = 'ROUTINE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source os
                    WHERE os.graph_name = st.graph_name AND os.coordinate = st.coordinate
                      AND os.tables = 'MANY')
   -- Not a routine's rows reaching a target of another table: those are its function's rows, not a
   -- table's records, and the re-read below keys them.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                     JOIN graphitron_field f
                       ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                     JOIN graphitron_field_target ft
                       ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                      AND ft.field_name = f.field_name
                     JOIN graphitron_tabletype b
                       ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                      AND pp.kind = 'ROUTINE'
                      AND NOT (b.table_source_name = st.table_source_name
                               AND b.table_schema = st.table_schema AND b.table_name = st.table_name))
   -- A path that takes a step, whatever the step and whatever key it rides, the record's own table
   -- again included, or, with no need, a union or an interface. Not where every need's path is
   -- empty: that is the re-fetch above.
   AND (EXISTS (SELECT 1 FROM graphitron_path_need n
                  LEFT JOIN graphitron_path pa
                    ON pa.graph_name = n.graph_name AND pa.coordinate = n.coordinate
                   AND pa.target_type = n.target_type
                 WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate
                   AND (pa.origin IS NULL OR pa.origin <> 'EMPTY'))
        OR (NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                         WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)
            AND EXISTS (SELECT 1 FROM graphitron_field f
                          JOIN graphitron_field_target ft
                            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                           AND ft.field_name = f.field_name
                          JOIN graphitron_type tt
                            ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
                         WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                           AND tt.kind IN ('INTERFACE', 'UNION'))))
UNION ALL
-- A re-read under a routine: the routine's result rows are its function's, not the target's, so the
-- target's own key is matched out of them by name and the field re-reads its table; keyed on the
-- target's primary key, which ck holds as the key on the hop's arrival where it is a primary key, the
-- query starting at that hop. A path with no such first hop has no start and writes no row here.
-- Under a routine read on the query root the call's rows are as many as the function returns, which
-- nothing bounds, so it hands many keys whatever the field declares; under a write as many as the
-- field declares.
SELECT p.graph_name,
       p.coordinate,
       'COLUMNS' AS read,
       CASE WHEN f.is_list THEN 'MANY'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence po
                           JOIN graphitron_field pf
                             ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                           JOIN graphql_root_operation ro
                             ON ro.graph_name = pf.graph_name AND ro.type_name = pf.type_name
                            AND ro.operation = 'QUERY'
                          WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
              THEN 'MANY'
            ELSE 'ONE' END AS arity,
       b.table_source_name AS key_source_name,
       b.table_schema AS key_schema,
       b.table_name AS key_table,
       (SELECT k.constraint_name FROM sql_constraint k
         WHERE k.source_name = b.table_source_name AND k.table_schema = b.table_schema
           AND k.table_name = b.table_name AND k.constraint_type = 'PRIMARY KEY') AS key_constraint,
       'TARGET' AS key_of,
       -- The need the query walks: the one its start hop is on.
       ck.target_type AS path_target_type,
       'FIRST_HOP' AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_tabletype b ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
  JOIN graphitron_join_path_step_column_key ck
    ON ck.graph_name = p.graph_name AND ck.coordinate = p.coordinate AND ck.side = 'TO'
   AND ck.key_source_name = b.table_source_name AND ck.key_schema = b.table_schema
   AND ck.key_table = b.table_name
   AND EXISTS (SELECT 1 FROM sql_constraint k
                WHERE k.source_name = ck.key_source_name AND k.table_schema = ck.key_schema
                  AND k.table_name = ck.key_table AND k.constraint_name = ck.key_constraint
                  AND k.constraint_type = 'PRIMARY KEY')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_first_hop fh
                WHERE fh.graph_name = ck.graph_name AND fh.coordinate = ck.coordinate
                  AND fh.target_type = ck.target_type AND fh.position = ck.position)
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                  AND pp.kind = 'ROUTINE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                    WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
   -- Where the routine's rows are the target's own the re-fetch above keys them.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = p.graph_name AND st.coordinate = p.coordinate
                      AND st.table_source_name = b.table_source_name
                      AND st.table_schema = b.table_schema AND st.table_name = b.table_name)

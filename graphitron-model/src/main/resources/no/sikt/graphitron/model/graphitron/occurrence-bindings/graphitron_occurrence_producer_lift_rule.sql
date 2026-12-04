-- The members a child producer under an object could take its keys through, written per depth
-- after its sources, since a member is one of the class the producer's source object names.
-- How a child producer's keys are filled from its source, written after the depths, per
-- occurrence and with services in: a member handing over the key's records, a re-fetch of the
-- source's own rows, a re-read of the target's rows matched out of a routine's result, a selection
-- under a record handed over whose path leaves the record's table by its first key, a service keyed
-- on its source's table, and a child producer under a row graphitron selected, by a load whose
-- origin is the target or the source.
-- A key table with no primary key gives a row with no constraint, which KEY_TABLE_WITHOUT_PRIMARY_KEY
-- refuses at the field; no reader takes a key off it.
-- Each row states its origin, whose key the batch holds, and the hop its query starts at: the
-- first hop of the producer's one need where that hop carries no condition and joins on exactly the
-- key's columns on the key's side, the arrival's for the target's key and the departure's for the
-- source's, compared by column so a self-referencing hop is read the right way round; else none,
-- the query starting at the key's own table. A service starts no query and states none.
WITH lift (graph_name, coordinate, read, arity, key_source_name, key_schema, key_table, key_constraint,
           origin) AS (
  -- A member hands over the key's records: the one candidate, keyed on its records' primary key.
  SELECT p.graph_name,
         p.coordinate,
         'ACCESSOR' AS read,
         CASE WHEN s.delivery = 'MANY' THEN 'MANY' ELSE 'ONE' END AS arity,
         et.source_name AS key_source_name,
         et.table_schema AS key_schema,
         et.table_name AS key_table,
         k.constraint_name AS key_constraint,
         -- The target's key where the records are of the target's own table, else the source's.
         CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence o
                             JOIN graphitron_field f
                               ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                             JOIN graphitron_field_target ft
                               ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                              AND ft.field_name = f.field_name
                             JOIN graphitron_tabletype b
                               ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                            WHERE o.graph_name = p.graph_name AND o.coordinate = p.coordinate
                              AND b.table_source_name = et.source_name AND b.table_schema = et.table_schema
                              AND b.table_name = et.table_name)
              THEN 'TARGET' ELSE 'SOURCE' END AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence_producer_lift_candidate c
      ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate
    JOIN code_read_slot s
      ON s.source_name = c.slot_source_name AND s.class_name = c.slot_class_name
     AND s.method_name = c.slot_method_name AND s.descriptor = c.slot_descriptor
    JOIN store_graph_source gs ON gs.graph_name = p.graph_name
    JOIN sql_table et ON et.source_name = gs.source_name AND et.record_class_fqn = s.element_class
    LEFT JOIN sql_constraint k
      ON k.source_name = et.source_name AND k.table_schema = et.table_schema
     AND k.table_name = et.table_name AND k.constraint_type = 'PRIMARY KEY'
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift_candidate c2
                      WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                        AND (c2.slot_source_name <> c.slot_source_name
                             OR c2.slot_class_name <> c.slot_class_name
                             OR c2.slot_method_name <> c.slot_method_name
                             OR c2.slot_descriptor <> c.slot_descriptor)))
  UNION ALL
  -- A re-fetch: every need's path is empty, the target's rows being the source's, a record or a
  -- payload's rows of the field's own table under a type bound to no table; keyed on its primary key.
  -- Under a write's payload the write says how many rows a parent holds, whatever the field declares;
  -- elsewhere the field does.
  SELECT p.graph_name,
         p.coordinate,
         'COLUMNS' AS read,
         CASE WHEN pw.coordinate IS NULL THEN CASE WHEN f.is_list THEN 'MANY' ELSE 'ONE' END
              ELSE pw.hands END AS arity,
         st.table_source_name AS key_source_name,
         st.table_schema AS key_schema,
         st.table_name AS key_table,
         k.constraint_name AS key_constraint,
         'TARGET' AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_occurrence_source_table st
      ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
    LEFT JOIN sql_constraint k
      ON k.source_name = st.table_source_name AND k.table_schema = st.table_schema
     AND k.table_name = st.table_name AND k.constraint_type = 'PRIMARY KEY'
    LEFT JOIN graphitron_occurrence_producer_write pw
      ON pw.graph_name = o.graph_name AND pw.coordinate = o.parent_coordinate
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype dt
                      WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
     -- The rows are a record handed over, by a service, a write or an @externalField's Field, the
     -- source's basis says, or a routine's; a plain type under a table-bound one passes a selected row.
     AND (st.basis = 'HANDED'
          OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                      WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                        AND pp.kind = 'ROUTINE'))
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st2
                      WHERE st2.graph_name = st.graph_name AND st2.coordinate = st.coordinate
                        AND (st2.table_source_name <> st.table_source_name
                             OR st2.table_schema <> st.table_schema OR st2.table_name <> st.table_name))
     AND EXISTS (SELECT 1 FROM graphitron_path_need n
                  WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)
     AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                       LEFT JOIN graphitron_path pa
                         ON pa.graph_name = n.graph_name AND pa.coordinate = n.coordinate
                        AND pa.target_type = n.target_type
                      WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate
                        AND (pa.origin IS NULL OR pa.origin <> 'EMPTY')))
  UNION ALL
  -- A selection under a record handed over whose path leaves the record's table by its first key, or
  -- whose target is a union or an interface: keyed on the record table's primary key, read off it.
  -- Under a write's payload the write says how many rows a parent holds, as for a re-fetch.
  SELECT p.graph_name,
         p.coordinate,
         'COLUMNS' AS read,
         COALESCE(pw.hands, 'ONE') AS arity,
         st.table_source_name AS key_source_name,
         st.table_schema AS key_schema,
         st.table_name AS key_table,
         k.constraint_name AS key_constraint,
         'SOURCE' AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_field_target ft
      ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
    JOIN graphitron_type tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
    JOIN graphitron_occurrence_source_table st
      ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
    LEFT JOIN sql_constraint k
      ON k.source_name = st.table_source_name AND k.table_schema = st.table_schema
     AND k.table_name = st.table_name AND k.constraint_type = 'PRIMARY KEY'
    LEFT JOIN graphitron_occurrence_producer_write pw
      ON pw.graph_name = o.graph_name AND pw.coordinate = o.parent_coordinate
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
     -- Not where every need's path is empty: that is the re-fetch above.
     AND (NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                       WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate)
          OR EXISTS (SELECT 1 FROM graphitron_path_need n
                       LEFT JOIN graphitron_path pa
                         ON pa.graph_name = n.graph_name AND pa.coordinate = n.coordinate
                        AND pa.target_type = n.target_type
                      WHERE n.graph_name = p.graph_name AND n.coordinate = p.coordinate
                        AND (pa.origin IS NULL OR pa.origin <> 'EMPTY')))
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype dt
                      WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
     -- The rows are a record handed over, by a service, a write or an @externalField's Field, the
     -- source's basis says, or a routine's; a plain type under a table-bound one passes a selected row.
     AND (st.basis = 'HANDED'
          OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                      WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                        AND pp.kind = 'ROUTINE'))
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st2
                      WHERE st2.graph_name = st.graph_name AND st2.coordinate = st.coordinate
                        AND (st2.table_source_name <> st.table_source_name
                             OR st2.table_schema <> st.table_schema OR st2.table_name <> st.table_name))
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                      WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                        AND b.table_source_name = st.table_source_name
                        AND b.table_schema = st.table_schema AND b.table_name = st.table_name)
     AND (tt.kind IN ('INTERFACE', 'UNION')
          OR EXISTS (SELECT 1 FROM graphql_ast_field_definition_entry d
                       JOIN graphitron_ast_field_path_entry e
                         ON e.graph_name = d.graph_name AND e.source_name = d.source_name
                        AND e.field_line = d.source_line AND e.field_column = d.source_column
                        AND e.position = 0
                       JOIN graphitron_path_element_key pk
                         ON pk.graph_name = e.graph_name AND pk.source_name = e.source_name
                        AND pk.source_line = e.element_line AND pk.source_column = e.element_column
                      WHERE d.graph_name = f.graph_name AND d.type_name = f.type_name
                        AND d.name = f.field_name)))
  UNION ALL
  -- A re-read under a routine: the routine's result rows are its function's, not the target's, so the
  -- target's own key is matched out of them by name and the field re-reads its table, as many keys per
  -- parent as the field declares.
  SELECT p.graph_name,
         p.coordinate,
         'COLUMNS' AS read,
         CASE WHEN f.is_list THEN 'MANY' ELSE 'ONE' END AS arity,
         b.table_source_name AS key_source_name,
         b.table_schema AS key_schema,
         b.table_name AS key_table,
         k.constraint_name AS key_constraint,
         'TARGET' AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_occurrence_producer pp
      ON pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate AND pp.kind = 'ROUTINE'
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_field_target ft
      ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
    JOIN graphitron_tabletype b ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
    LEFT JOIN sql_constraint k
      ON k.source_name = b.table_source_name AND k.table_schema = b.table_schema
     AND k.table_name = b.table_name AND k.constraint_type = 'PRIMARY KEY'
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype dt
                      WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
     -- Where the routine's rows are the target's own the re-fetch above keys them.
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                      WHERE st.graph_name = p.graph_name AND st.coordinate = p.coordinate
                        AND st.table_source_name = b.table_source_name
                        AND st.table_schema = b.table_schema AND st.table_name = b.table_name))
  UNION ALL
  -- A service under a row or a record, keyed on the primary key of the table the row or record is of.
  -- Under a row graphitron selected that is the declaring type's own table or the one a nesting field
  -- above it reads off, never the table the service's own result is of; under a record handed over,
  -- the record's. Its key parameter takes that table's records or, under a row graphitron selected,
  -- its key columns.
  SELECT p.graph_name,
         p.coordinate,
         'COLUMNS' AS read,
         'ONE' AS arity,
         COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name) AS key_source_name,
         COALESCE(dtt.table_schema, pst.table_schema, st.table_schema) AS key_schema,
         COALESCE(dtt.table_name, pst.table_name, st.table_name) AS key_table,
         k.constraint_name AS key_constraint,
         'SOURCE' AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    LEFT JOIN graphitron_tabletype dtt ON dtt.graph_name = f.graph_name AND dtt.type_name = f.type_name
    LEFT JOIN graphitron_occurrence_nesting pn
      ON pn.graph_name = o.graph_name AND pn.coordinate = o.parent_coordinate AND dtt.type_name IS NULL
    LEFT JOIN graphitron_occurrence_source_table pst
      ON pst.graph_name = pn.graph_name AND pst.coordinate = pn.coordinate
    LEFT JOIN graphitron_occurrence_source_table st
      ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate
     AND dtt.type_name IS NULL AND pn.coordinate IS NULL
    LEFT JOIN sql_constraint k
      ON k.source_name = COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name)
     AND k.table_schema = COALESCE(dtt.table_schema, pst.table_schema, st.table_schema)
     AND k.table_name = COALESCE(dtt.table_name, pst.table_name, st.table_name)
     AND k.constraint_type = 'PRIMARY KEY'
    JOIN graphitron_occurrence_call_method cm
      ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate AND cm.call = 'producer'
    JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = cm.graph_name AND cp.coordinate = cm.coordinate AND cp.call = cm.call
     AND cp.fill = 'SOURCE'
    JOIN code_method_parameter mp
      ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
     AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
     AND mp.position = cp.position
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD' AND p.kind = 'SERVICE'
     AND COALESCE(dtt.table_name, pst.table_name, st.table_name) IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st2
                      WHERE st2.graph_name = COALESCE(pst.graph_name, st.graph_name)
                        AND st2.coordinate = COALESCE(pst.coordinate, st.coordinate)
                        AND (st2.table_source_name <> COALESCE(pst.table_source_name, st.table_source_name)
                             OR st2.table_schema <> COALESCE(pst.table_schema, st.table_schema)
                             OR st2.table_name <> COALESCE(pst.table_name, st.table_name)))
     AND (EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                   WHERE kt.graph_name = p.graph_name AND kt.fit = 'RECORD' AND kt.delivery IS NOT NULL
                     AND kt.source_name = mp.source_name AND kt.class_name = mp.class_name
                     AND kt.method_name = mp.method_name AND kt.descriptor = mp.descriptor
                     AND kt.position = mp.position
                     AND kt.table_source_name = COALESCE(dtt.table_source_name, pst.table_source_name, st.table_source_name)
                     AND kt.table_schema = COALESCE(dtt.table_schema, pst.table_schema, st.table_schema)
                     AND kt.table_name = COALESCE(dtt.table_name, pst.table_name, st.table_name))
          OR ((dtt.type_name IS NOT NULL OR pn.coordinate IS NOT NULL)
              AND (mp.element_class LIKE 'org.jooq.Record%' OR mp.element_class LIKE 'org.jooq.Row%')))
     -- Under a row of a table-bound type or a nesting field reading one, or a record its parent
     -- handed over.
     AND (dtt.type_name IS NOT NULL OR pn.coordinate IS NOT NULL
          OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                   WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate
                     AND pp.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'ROUTINE'))
          OR EXISTS (SELECT 1 FROM graphitron_occurrence po
                       JOIN graphitron_code_reference xr
                         ON xr.graph_name = po.graph_name AND xr.coordinate = po.element_coordinate
                        AND xr.directive_name = 'externalField' AND xr.kind = 'ROOT'
                        AND xr.method_descriptor IS NOT NULL
                      WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)))
  UNION ALL
  -- A child producer under a row graphitron selected, its declaring type's own or the one a nesting
  -- field above it reads off. Where its one need's path is one hop joining on column pairs with no
  -- condition on it, keyed on the key the hop's foreign key references: the target's, target origin,
  -- where the hop's target columns are a primary or unique key of the target's table, else the
  -- source's, source origin, a list's rows each its own key's. A load states a primary or unique key,
  -- never the foreign key; which of the target's keys the rows match through is the step's. Every
  -- other has source origin on the source's primary key, stated only where the source has one: source
  -- origin needs it, and a split from a table without one is left to the walk rather than refused
  -- here.
  SELECT p.graph_name,
         p.coordinate,
         'COLUMNS' AS read,
         'ONE' AS arity,
         COALESCE(t.key_source_name, src.table_source_name) AS key_source_name,
         COALESCE(t.key_schema, src.table_schema) AS key_schema,
         COALESCE(t.key_table, src.table_name) AS key_table,
         COALESCE(t.key_constraint, pk.constraint_name) AS key_constraint,
         -- The target's key where the hop's key is on its arrival, by the columns the hop joins on
         -- there, so a self-referencing hop is read the right way round; a list's key on the departure,
         -- which the target's foreign key references, is the source's.
         CASE WHEN t.coordinate IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                WHERE kc.source_name = t.key_source_name AND kc.table_schema = t.key_schema
                                  AND kc.table_name = t.key_table AND kc.constraint_name = t.key_constraint
                                  AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                                                   WHERE c.graph_name = t.graph_name
                                                     AND c.coordinate = t.coordinate
                                                     AND c.target_type = t.target_type AND c.position = 0
                                                     AND c.to_source_name = kc.source_name
                                                     AND c.to_schema = kc.table_schema
                                                     AND c.to_table = kc.table_name
                                                     AND c.to_column = kc.column_name))
               AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                                WHERE c.graph_name = t.graph_name AND c.coordinate = t.coordinate
                                  AND c.target_type = t.target_type AND c.position = 0
                                  AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                                   WHERE kc.source_name = t.key_source_name
                                                     AND kc.table_schema = t.key_schema
                                                     AND kc.table_name = t.key_table
                                                     AND kc.constraint_name = t.key_constraint
                                                     AND kc.column_name = c.to_column))
              THEN 'TARGET' ELSE 'SOURCE' END AS origin
    FROM graphitron_occurrence_producer p
    JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_occurrence_source_table src ON src.graph_name = p.graph_name AND src.coordinate = p.coordinate
    LEFT JOIN sql_constraint pk
      ON pk.source_name = src.table_source_name AND pk.table_schema = src.table_schema
     AND pk.table_name = src.table_name AND pk.constraint_type = 'PRIMARY KEY'
    -- The key the one hop's columns are exactly, where the occurrence's one need's path is that hop,
    -- joining on columns alone.
    LEFT JOIN graphitron_join_path_step_column_key t
      ON t.graph_name = p.graph_name AND t.coordinate = p.coordinate AND t.position = 0
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s1
                      WHERE s1.graph_name = t.graph_name AND s1.coordinate = t.coordinate
                        AND s1.target_type = t.target_type AND s1.position > 0)
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method sm
                      WHERE sm.graph_name = t.graph_name AND sm.coordinate = t.coordinate
                        AND sm.target_type = t.target_type AND sm.position = 0)
     AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                      WHERE n.graph_name = t.graph_name AND n.coordinate = t.coordinate
                        AND n.target_type <> t.target_type)
   WHERE p.graph_name = ?1 AND (p.start = 'CHILD' AND p.kind <> 'SERVICE'
     AND (EXISTS (SELECT 1 FROM graphitron_tabletype dt
                   WHERE dt.graph_name = f.graph_name AND dt.type_name = f.type_name)
          OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                      WHERE ns.graph_name = o.graph_name AND ns.coordinate = o.parent_coordinate))
     -- A nesting under a record handed over is the handed record's, which the arms above lift.
     AND src.basis = 'SELECTED'
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st2
                      WHERE st2.graph_name = src.graph_name AND st2.coordinate = src.coordinate
                        AND (st2.table_source_name <> src.table_source_name OR st2.table_schema <> src.table_schema
                             OR st2.table_name <> src.table_name))
     AND (t.coordinate IS NOT NULL OR pk.constraint_name IS NOT NULL))
)
SELECT l.graph_name, l.coordinate, l.read, l.arity, l.key_source_name, l.key_schema, l.key_table,
       l.key_constraint, l.origin, s0.target_type AS start_target_type, s0.position AS start_position
  FROM lift l
  JOIN graphitron_occurrence_producer p ON p.graph_name = l.graph_name AND p.coordinate = l.coordinate
  LEFT JOIN graphitron_join_path_step s0
    ON s0.graph_name = l.graph_name AND s0.coordinate = l.coordinate AND s0.position = 0
   AND p.kind <> 'SERVICE' AND l.key_constraint IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need n
                    WHERE n.graph_name = s0.graph_name AND n.coordinate = s0.coordinate
                      AND n.target_type <> s0.target_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method sm
                    WHERE sm.graph_name = s0.graph_name AND sm.coordinate = s0.coordinate
                      AND sm.target_type = s0.target_type AND sm.position = 0)
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                WHERE c.graph_name = s0.graph_name AND c.coordinate = s0.coordinate
                  AND c.target_type = s0.target_type AND c.position = 0)
   -- Every key column is a column the hop joins on, on the key's side,
   AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                    WHERE kc.source_name = l.key_source_name AND kc.table_schema = l.key_schema
                      AND kc.table_name = l.key_table AND kc.constraint_name = l.key_constraint
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                                       WHERE c.graph_name = s0.graph_name AND c.coordinate = s0.coordinate
                                         AND c.target_type = s0.target_type AND c.position = 0
                                         AND CASE WHEN l.origin = 'TARGET'
                                                  THEN c.to_source_name = kc.source_name
                                                       AND c.to_schema = kc.table_schema
                                                       AND c.to_table = kc.table_name
                                                       AND c.to_column = kc.column_name
                                                  ELSE c.from_source_name = kc.source_name
                                                       AND c.from_schema = kc.table_schema
                                                       AND c.from_table = kc.table_name
                                                       AND c.from_column = kc.column_name END))
   -- and every column the hop joins on there is a key column.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column c
                    WHERE c.graph_name = s0.graph_name AND c.coordinate = s0.coordinate
                      AND c.target_type = s0.target_type AND c.position = 0
                      AND NOT EXISTS (SELECT 1 FROM sql_constraint_column kc
                                       WHERE kc.source_name = l.key_source_name
                                         AND kc.table_schema = l.key_schema
                                         AND kc.table_name = l.key_table
                                         AND kc.constraint_name = l.key_constraint
                                         AND CASE WHEN l.origin = 'TARGET'
                                                  THEN c.to_source_name = kc.source_name
                                                       AND c.to_schema = kc.table_schema
                                                       AND c.to_table = kc.table_name
                                                       AND c.to_column = kc.column_name
                                                  ELSE c.from_source_name = kc.source_name
                                                       AND c.from_schema = kc.table_schema
                                                       AND c.from_table = kc.table_name
                                                       AND c.from_column = kc.column_name END))
 WHERE l.graph_name = ?1

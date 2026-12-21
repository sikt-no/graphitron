-- One step of the result rule, from the results at the depth ?2 binds to the depth ?3 binds: what a
-- field no producer fills hands the type it returns, read from what its parent holds. The stage applies
-- it a depth at a time from the seeds graphitron_result_start_rule states until a step reaches nothing
-- new, staging at each level what that level does not already hold at the depth above or nearer.
--
-- A parent is a row a level of the results holds at the depth above, which this reading has already
-- pruned and merged: a type's row of a table, a pivot's row, or an object. A row of no table hands
-- nothing on. No CTE: each arm reads the parents and the readers' edges as derived tables of its own,
-- each carrying the depth, since H2 reuses a CTE's result when a block reading it runs again with other
-- parameters and no table it reads has changed, which is every step of an unchanged reading.
--
-- What a reader hands on: the row of the function its path ends on, what an @externalField's method's
-- Field evaluates to, a value of the class the Field carries and never the parent's row, and otherwise
-- what its parent holds. The element of a connection is handed by its producer, so neither the
-- connection's nodes nor its edge's node hands it the connection's object. Each edge hands an object
-- type itself, or each object member of a union or interface, and a table-bound interface itself too;
-- separate arms so each lands by an index probe.
--
-- What each handed row becomes: a pivot field's type is the row its aggregate makes, an @error type
-- holds an object, a table-bound type is a row of its table, whoever hands it, and a row of no table
-- where its binding names several; otherwise what the edge hands on. A reader always hands a shape on,
-- its parent's where nothing else decides.
SELECT h.graph_name, h.member AS type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN 'ROW'
            WHEN de.coordinate IS NOT NULL THEN 'OBJECT'
            WHEN b.type_name IS NOT NULL OR ts.type_name IS NOT NULL THEN 'ROW'
            ELSE h.shape END AS shape,
       CASE WHEN dp.coordinate IS NOT NULL OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_source_name
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_source_name END AS table_source_name,
       CASE WHEN dp.coordinate IS NOT NULL OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_schema
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_schema END AS table_schema,
       CASE WHEN dp.coordinate IS NOT NULL OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_name
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_name END AS table_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_type
            WHEN de.coordinate IS NOT NULL OR b.type_name IS NOT NULL OR ts.type_name IS NOT NULL THEN NULL
            ELSE h.pivot_type_name END AS pivot_type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_name
            WHEN de.coordinate IS NOT NULL OR b.type_name IS NOT NULL OR ts.type_name IS NOT NULL THEN NULL
            ELSE h.pivot_field_name END AS pivot_field_name,
       CAST(?3 AS INT) AS depth
  FROM (
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name AS member, e.shape,
           e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               ft.target_type_name AS target,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW'
                    WHEN xf.coordinate IS NOT NULL THEN 'OBJECT' ELSE pa.shape END AS shape,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_source_name
                    WHEN xf.coordinate IS NULL THEN pa.table_source_name END AS table_source_name,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_schema
                    WHEN xf.coordinate IS NULL THEN pa.table_schema END AS table_schema,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_name
                    WHEN xf.coordinate IS NULL THEN pa.table_name END AS table_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_type_name END AS pivot_type_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_field_name END AS pivot_field_name
          FROM (
            SELECT x.graph_name, x.type_name, x.shape, x.table_source_name, x.table_schema, x.table_name,
                   CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name
              FROM graphitron_result_table x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), x.pivot_type_name, x.pivot_field_name
              FROM graphitron_result_pivot x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
              FROM graphitron_result x
             WHERE x.graph_name = ?1 AND x.depth = ?2 AND x.shape = 'OBJECT'
          ) pa
          JOIN graphitron_field f
            ON f.graph_name = pa.graph_name AND f.type_name = pa.type_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_producer p
            ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
          LEFT JOIN graphitron_directive_application xf
            ON xf.graph_name = f.graph_name AND xf.coordinate = f.coordinate
           AND xf.directive_name = 'externalField'
         WHERE pa.graph_name = ?1 AND (p.field_name IS NULL
           AND NOT EXISTS (SELECT 1 FROM graphitron_connection ce
                             JOIN graphitron_edge ced
                               ON ced.graph_name = ce.graph_name AND ced.type_name = ce.edge_type_name
                            WHERE ce.graph_name = pa.graph_name AND ce.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_edge ced
                            WHERE ced.graph_name = pa.graph_name AND ced.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name))
      ) e
      JOIN graphitron_type t
        ON t.graph_name = e.graph_name AND t.type_name = e.target AND t.kind = 'OBJECT'
     WHERE e.graph_name = ?1
    UNION ALL
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, mt.type_name, e.shape,
           e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               ft.target_type_name AS target,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW'
                    WHEN xf.coordinate IS NOT NULL THEN 'OBJECT' ELSE pa.shape END AS shape,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_source_name
                    WHEN xf.coordinate IS NULL THEN pa.table_source_name END AS table_source_name,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_schema
                    WHEN xf.coordinate IS NULL THEN pa.table_schema END AS table_schema,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_name
                    WHEN xf.coordinate IS NULL THEN pa.table_name END AS table_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_type_name END AS pivot_type_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_field_name END AS pivot_field_name
          FROM (
            SELECT x.graph_name, x.type_name, x.shape, x.table_source_name, x.table_schema, x.table_name,
                   CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name
              FROM graphitron_result_table x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), x.pivot_type_name, x.pivot_field_name
              FROM graphitron_result_pivot x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
              FROM graphitron_result x
             WHERE x.graph_name = ?1 AND x.depth = ?2 AND x.shape = 'OBJECT'
          ) pa
          JOIN graphitron_field f
            ON f.graph_name = pa.graph_name AND f.type_name = pa.type_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_producer p
            ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
          LEFT JOIN graphitron_directive_application xf
            ON xf.graph_name = f.graph_name AND xf.coordinate = f.coordinate
           AND xf.directive_name = 'externalField'
         WHERE pa.graph_name = ?1 AND (p.field_name IS NULL
           AND NOT EXISTS (SELECT 1 FROM graphitron_connection ce
                             JOIN graphitron_edge ced
                               ON ced.graph_name = ce.graph_name AND ced.type_name = ce.edge_type_name
                            WHERE ce.graph_name = pa.graph_name AND ce.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_edge ced
                            WHERE ced.graph_name = pa.graph_name AND ced.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name))
      ) e
      JOIN graphitron_type_member pm
        ON pm.graph_name = e.graph_name AND pm.container_name = e.target
      JOIN graphitron_type mt
        ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name AND mt.kind = 'OBJECT'
     WHERE e.graph_name = ?1
    UNION ALL
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name, e.shape,
           e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               ft.target_type_name AS target,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW'
                    WHEN xf.coordinate IS NOT NULL THEN 'OBJECT' ELSE pa.shape END AS shape,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_source_name
                    WHEN xf.coordinate IS NULL THEN pa.table_source_name END AS table_source_name,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_schema
                    WHEN xf.coordinate IS NULL THEN pa.table_schema END AS table_schema,
               CASE WHEN re.table_name IS NOT NULL THEN re.table_name
                    WHEN xf.coordinate IS NULL THEN pa.table_name END AS table_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_type_name END AS pivot_type_name,
               CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL
                    THEN pa.pivot_field_name END AS pivot_field_name
          FROM (
            SELECT x.graph_name, x.type_name, x.shape, x.table_source_name, x.table_schema, x.table_name,
                   CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name
              FROM graphitron_result_table x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), x.pivot_type_name, x.pivot_field_name
              FROM graphitron_result_pivot x
             WHERE x.graph_name = ?1 AND x.depth = ?2
            UNION ALL
            SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
                   CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
              FROM graphitron_result x
             WHERE x.graph_name = ?1 AND x.depth = ?2 AND x.shape = 'OBJECT'
          ) pa
          JOIN graphitron_field f
            ON f.graph_name = pa.graph_name AND f.type_name = pa.type_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_producer p
            ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
          LEFT JOIN graphitron_directive_application xf
            ON xf.graph_name = f.graph_name AND xf.coordinate = f.coordinate
           AND xf.directive_name = 'externalField'
         WHERE pa.graph_name = ?1 AND (p.field_name IS NULL
           AND NOT EXISTS (SELECT 1 FROM graphitron_connection ce
                             JOIN graphitron_edge ced
                               ON ced.graph_name = ce.graph_name AND ced.type_name = ce.edge_type_name
                            WHERE ce.graph_name = pa.graph_name AND ce.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_edge ced
                            WHERE ced.graph_name = pa.graph_name AND ced.type_name = pa.type_name
                              AND ced.item_type_name = ft.target_type_name))
      ) e
      JOIN graphitron_type t
        ON t.graph_name = e.graph_name AND t.type_name = e.target AND t.kind = 'INTERFACE'
     WHERE e.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_table_shaped_type ib
                    WHERE ib.graph_name = e.graph_name AND ib.type_name = e.target))
  ) h
  LEFT JOIN graphitron_directive_application dp
    ON dp.graph_name = h.graph_name AND dp.coordinate = h.coordinate AND dp.directive_name = 'pivot'
  LEFT JOIN graphitron_directive_application de
    ON de.graph_name = h.graph_name AND de.coordinate = h.member AND de.directive_name = 'error'
  LEFT JOIN graphitron_tabletype b
    ON b.graph_name = h.graph_name AND b.type_name = h.member
  -- A written @table is a row whether or not it binds: one that binds no table, unresolved or
  -- ambiguous, is a row of no table rather than of whatever its parent holds, the binding's own defect
  -- naming it.
  LEFT JOIN graphitron_table_shaped_type ts
    ON ts.graph_name = h.graph_name AND ts.type_name = h.member
 WHERE h.graph_name = ?1

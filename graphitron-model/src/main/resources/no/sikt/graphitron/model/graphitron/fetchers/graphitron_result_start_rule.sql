-- The result rule's seeds, at depth 0: what each producer hands the type it returns, the row a
-- federation entity holds, and the row the node fetcher reads for each node it serves. graphitron_result_step_rule steps from these a depth at a time, which a view
-- cannot state and H2 evaluates badly as a recursive view, re-running it per joined row and never
-- deduplicating. No CTE: each arm reads the producers' edges as a derived table of its own.
--
-- What a producer hands the type it returns: its result, and the row of the function its path ends
-- on. A producer seeds where the schema reaches its type, graphitron_type_schema_reach stating that
-- before the results: a producer nothing reaches makes nothing. A producer @asConnection wraps hands
-- its element what the field would hand it unwrapped, the carrier only paging it. Each edge hands an
-- object type itself, or each object member of a union or interface, and a table-bound interface
-- itself too, which is a row of its table as a table-bound object type is; separate arms so each
-- lands by an index probe.
--
-- What each handed row becomes. A pivot field's type is the row its aggregate makes; a connection's
-- wrapper holds the page as an object its fields read; an @error type holds the exception a
-- producer caught; a table-bound type is a row of its table, whoever hands it, since moving from a
-- result back into the tables always refetches, and a row of no table where its binding names
-- several; otherwise a field whose path ends on a @routine hands the row of its function's result,
-- and a producer that hands back a value holds an object: a service's, a write's or a routine
-- write's result, and a connection's facets. A table's own record handed back is such a value, read
-- through the Record API and never as a row: nothing selected it.
SELECT h.graph_name, h.member AS type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN 'ROW'
            WHEN h.wrapped OR de.coordinate IS NOT NULL THEN 'OBJECT'
            WHEN b.type_name IS NOT NULL OR ts.type_name IS NOT NULL THEN 'ROW'
            ELSE COALESCE(h.shape, 'OBJECT') END AS shape,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_source_name
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_source_name END AS table_source_name,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_schema
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_schema END AS table_schema,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_name
            WHEN ts.type_name IS NOT NULL THEN NULL
            ELSE h.table_name END AS table_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_type END AS pivot_type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_name END AS pivot_field_name,
       CAST(0 AS INT) AS depth
  FROM (
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name AS member, e.wrapped,
           e.shape, e.table_source_name, e.table_schema, e.table_name, e.producer_kind
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               COALESCE(ft.wrapper_type_name, ft.target_type_name) AS target,
               ft.wrapper_type_name IS NOT NULL AS wrapped,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END AS shape,
               re.table_source_name, re.table_schema, re.table_name, p.kind AS producer_kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
        UNION ALL
        SELECT f.graph_name, f.type_name, f.field_name, f.coordinate, ft.target_type_name, FALSE,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END,
               re.table_source_name, re.table_schema, re.table_name, p.kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
           AND ft.wrapper_type_name IS NOT NULL
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
      ) e
      JOIN graphitron_type t
        ON t.graph_name = e.graph_name AND t.type_name = e.target AND t.kind = 'OBJECT'
     WHERE e.graph_name = ?1
    UNION ALL
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, mt.type_name, e.wrapped,
           e.shape, e.table_source_name, e.table_schema, e.table_name, e.producer_kind
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               COALESCE(ft.wrapper_type_name, ft.target_type_name) AS target,
               ft.wrapper_type_name IS NOT NULL AS wrapped,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END AS shape,
               re.table_source_name, re.table_schema, re.table_name, p.kind AS producer_kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
        UNION ALL
        SELECT f.graph_name, f.type_name, f.field_name, f.coordinate, ft.target_type_name, FALSE,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END,
               re.table_source_name, re.table_schema, re.table_name, p.kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
           AND ft.wrapper_type_name IS NOT NULL
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
      ) e
      JOIN graphitron_type_member pm
        ON pm.graph_name = e.graph_name AND pm.container_name = e.target
      JOIN graphitron_type mt
        ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name AND mt.kind = 'OBJECT'
     WHERE e.graph_name = ?1
    UNION ALL
    SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name, e.wrapped,
           e.shape, e.table_source_name, e.table_schema, e.table_name, e.producer_kind
      FROM (
        SELECT f.graph_name, f.type_name AS field_type, f.field_name, f.coordinate,
               COALESCE(ft.wrapper_type_name, ft.target_type_name) AS target,
               ft.wrapper_type_name IS NOT NULL AS wrapped,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END AS shape,
               re.table_source_name, re.table_schema, re.table_name, p.kind AS producer_kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
        UNION ALL
        SELECT f.graph_name, f.type_name, f.field_name, f.coordinate, ft.target_type_name, FALSE,
               CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END,
               re.table_source_name, re.table_schema, re.table_name, p.kind
          FROM graphitron_producer p
          JOIN graphitron_field f
            ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
          JOIN graphitron_field_target ft
            ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
           AND ft.wrapper_type_name IS NOT NULL
          LEFT JOIN graphitron_routine_result re
            ON re.graph_name = f.graph_name AND re.type_name = f.type_name AND re.field_name = f.field_name
         WHERE p.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_type_schema_reach r
                        WHERE r.graph_name = p.graph_name AND r.type_name = p.type_name))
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
  -- ambiguous, is a row of no table rather than of whatever its producer hands, the binding's own defect
  -- naming it.
  LEFT JOIN graphitron_table_shaped_type ts
    ON ts.graph_name = h.graph_name AND ts.type_name = h.member
 WHERE h.graph_name = ?1 AND (dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL
    OR b.type_name IS NOT NULL OR ts.type_name IS NOT NULL OR h.shape IS NOT NULL
    OR h.producer_kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'FACETS'))
UNION
-- A federation entity holds its table's row, resolved through _entities; graphitron resolves only
-- table-bound entities, and a key whose resolvable is false is one no router enters by, so it hands
-- nothing, as graphitron_type_schema_reach_start_rule's entrances say.
SELECT da.graph_name, da.coordinate AS type_name, 'ROW' AS shape,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name,
       CAST(0 AS INT) AS depth
  FROM graphitron_directive_application da
  JOIN graphitron_tabletype b
    ON b.graph_name = da.graph_name AND b.type_name = da.coordinate
   WHERE da.graph_name = ?1 AND (da.directive_name = 'key'
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_arg a
                      WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                        AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                        AND a.directive_argument_name = 'resolvable' AND a.value_sdl = 'false'))
UNION
-- A node the node fetcher serves holds its table's row, read by the id Query.node and Query.nodes
-- decode, whether or not any field returns it: a resolvable node over a table, as the fetcher's own
-- query says, every such node being served by its id.
SELECT n.graph_name, n.type_name, 'ROW' AS shape,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name,
       CAST(0 AS INT) AS depth
  FROM graphitron_node n
  JOIN graphitron_node_over_table ot ON ot.graph_name = n.graph_name AND ot.type_name = n.type_name
  JOIN graphitron_tabletype b ON b.graph_name = ot.graph_name AND b.type_name = ot.type_name
 WHERE n.graph_name = ?1 AND (n.resolvable)

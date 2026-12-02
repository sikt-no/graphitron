-- One round of the result rule: what the producers make, and one step from what this reading has
-- already reached. The fill merges it until a round changes nothing, which a view cannot state and H2
-- evaluates badly as a recursive view, re-running it per joined row and never deduplicating.
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.graph_name IS 'the owning graph''s partition';
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.type_name IS 'the type declaring the field';
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.field_name IS 'the field';
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.kind IS 'the producer''s kind';
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.outcome_type_name IS 'the type the field returns';
-- COMMENT ON COLUMN graphitron_producer_outcome_rule.errors_field_name IS 'the outcome type''s one errors field';
-- One round of the result rule: what the producers make, and one step from what this reading has
-- already reached. The fill merges it until a round changes nothing, which a view cannot state and H2
-- evaluates badly as a recursive view, re-running it per joined row and never deduplicating.
WITH
-- The results this reading has reached so far, marked with the reading's own instant, as the parents
-- a reader hands on from. A row only an earlier reading reached is no parent: the sweep removes it,
-- and a step from it would keep alive what nothing still produces. In a reading's first round none
-- carries the instant yet, so that round is the producers' alone.
parent (graph_name, type_name, shape, table_source_name, table_schema, table_name,
        pivot_type_name, pivot_field_name) AS (
  SELECT x.graph_name, x.type_name, x.shape, x.table_source_name, x.table_schema, x.table_name,
         CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
    FROM graphitron_result_table x
    JOIN store_graph g ON g.graph_name = x.graph_name AND g.last_captured = x.touched_at
 WHERE x.graph_name = ?1
  UNION ALL
  SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
         CAST(NULL AS VARCHAR), x.pivot_type_name, x.pivot_field_name
    FROM graphitron_result_pivot x
    JOIN store_graph g ON g.graph_name = x.graph_name AND g.last_captured = x.touched_at
 WHERE x.graph_name = ?1
  UNION ALL
  SELECT x.graph_name, x.type_name, x.shape, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
         CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
    FROM graphitron_result x
    JOIN store_graph g ON g.graph_name = x.graph_name AND g.last_captured = x.touched_at
   WHERE x.graph_name = ?1 AND (x.shape = 'OBJECT')
),
-- What a field hands the type it returns: a producer its result, a reader what its parent holds,
-- and either the row of the function its path ends on. A producer seeds where the schema reaches its
-- type, graphitron_type_schema_reach stating that before the results, so every such producer seeds from the
-- first round: a producer nothing reaches makes nothing.
edge (graph_name, field_type, field_name, coordinate, target, wrapped, shape,
      table_source_name, table_schema, table_name, pivot_type_name, pivot_field_name,
      producer_kind) AS (
  SELECT f.graph_name, f.type_name, f.field_name, f.coordinate,
         COALESCE(ft.wrapper_type_name, ft.target_type_name), ft.wrapper_type_name IS NOT NULL,
         CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END,
         re.table_source_name, re.table_schema, re.table_name,
         CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), p.kind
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
  -- A producer @asConnection wraps hands its element what the field would hand it unwrapped, the
  -- carrier only paging it, and seeds only where the arm above does: a producer nothing reaches
  -- makes nothing.
  SELECT f.graph_name, f.type_name, f.field_name, f.coordinate, ft.target_type_name, FALSE,
         CASE WHEN re.table_name IS NOT NULL THEN 'ROW' END,
         re.table_source_name, re.table_schema, re.table_name,
         CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), p.kind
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
  UNION ALL
  -- An @externalField hands down what its method's Field evaluates to, a value of the class the
  -- Field carries and never the parent's row.
  SELECT f.graph_name, f.type_name, f.field_name, f.coordinate, ft.target_type_name, FALSE,
         CASE WHEN re.table_name IS NOT NULL THEN 'ROW'
              WHEN xf.coordinate IS NOT NULL THEN 'OBJECT' ELSE pa.shape END,
         CASE WHEN re.table_name IS NOT NULL THEN re.table_source_name
              WHEN xf.coordinate IS NULL THEN pa.table_source_name END,
         CASE WHEN re.table_name IS NOT NULL THEN re.table_schema
              WHEN xf.coordinate IS NULL THEN pa.table_schema END,
         CASE WHEN re.table_name IS NOT NULL THEN re.table_name
              WHEN xf.coordinate IS NULL THEN pa.table_name END,
         CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL THEN pa.pivot_type_name END,
         CASE WHEN re.table_name IS NULL AND xf.coordinate IS NULL THEN pa.pivot_field_name END,
         CAST(NULL AS VARCHAR)
    FROM parent pa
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
     -- The element of a connection is handed by the producer above, so neither the connection's
     -- nodes nor its edge's node hands it the connection's object.
     AND NOT EXISTS (SELECT 1 FROM graphitron_connection ce
                       JOIN graphitron_edge ced
                         ON ced.graph_name = ce.graph_name AND ced.type_name = ce.edge_type_name
                      WHERE ce.graph_name = pa.graph_name AND ce.type_name = pa.type_name
                        AND ced.item_type_name = ft.target_type_name)
     AND NOT EXISTS (SELECT 1 FROM graphitron_edge ced
                      WHERE ced.graph_name = pa.graph_name AND ced.type_name = pa.type_name
                        AND ced.item_type_name = ft.target_type_name))
),
-- Each field hands an object type itself, or each object member of a union or interface, and a
-- table-bound interface itself too, which is a row of its table as a table-bound object type is;
-- separate arms so each lands by an index probe.
handed (graph_name, field_type, field_name, coordinate, member, wrapped, shape,
        table_source_name, table_schema, table_name, pivot_type_name, pivot_field_name,
        producer_kind) AS (
  SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name, e.wrapped, e.shape,
         e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name,
         e.producer_kind
    FROM edge e
    JOIN graphitron_type t
      ON t.graph_name = e.graph_name AND t.type_name = e.target AND t.kind = 'OBJECT'
 WHERE e.graph_name = ?1
  UNION ALL
  SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, mt.type_name, e.wrapped, e.shape,
         e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name,
         e.producer_kind
    FROM edge e
    JOIN graphitron_type_member pm
      ON pm.graph_name = e.graph_name AND pm.container_name = e.target
    JOIN graphitron_type mt
      ON mt.graph_name = pm.graph_name AND mt.type_name = pm.member_type_name AND mt.kind = 'OBJECT'
 WHERE e.graph_name = ?1
  UNION ALL
  SELECT e.graph_name, e.field_type, e.field_name, e.coordinate, t.type_name, e.wrapped, e.shape,
         e.table_source_name, e.table_schema, e.table_name, e.pivot_type_name, e.pivot_field_name,
         e.producer_kind
    FROM edge e
    JOIN graphitron_type t
      ON t.graph_name = e.graph_name AND t.type_name = e.target AND t.kind = 'INTERFACE'
   WHERE e.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_tabletype ib
                  WHERE ib.graph_name = e.graph_name AND ib.type_name = e.target))
)
-- What each handed row becomes. A pivot field's type is the row its aggregate makes; a connection's
-- wrapper holds the page as an object its fields read; an @error type holds the exception a
-- producer caught; a table-bound type is a row of its table, whoever hands it, since moving from a
-- result back into the tables always refetches, and a row of no table where its binding names
-- several; otherwise a field whose path ends on a @routine hands the row of its function's result,
-- an @externalField hands on the value its Field carries, a reader hands on what its parent holds,
-- and a producer that hands back a value holds an object: a service's, a write's or a routine
-- write's result, and a connection's facets. A table's own record handed back is such a value, read
-- through the Record API and never as a row: nothing selected it.
SELECT h.graph_name, h.member AS type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN 'ROW'
            WHEN h.wrapped OR de.coordinate IS NOT NULL THEN 'OBJECT'
            WHEN b.type_name IS NOT NULL OR amb.coordinate IS NOT NULL THEN 'ROW'
            ELSE COALESCE(h.shape, 'OBJECT') END AS shape,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_source_name
            WHEN amb.coordinate IS NOT NULL THEN NULL
            ELSE h.table_source_name END AS table_source_name,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_schema
            WHEN amb.coordinate IS NOT NULL THEN NULL
            ELSE h.table_schema END AS table_schema,
       CASE WHEN dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL THEN NULL
            WHEN b.type_name IS NOT NULL THEN b.table_name
            WHEN amb.coordinate IS NOT NULL THEN NULL
            ELSE h.table_name END AS table_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_type
            WHEN h.wrapped OR de.coordinate IS NOT NULL OR b.type_name IS NOT NULL
                 OR amb.coordinate IS NOT NULL THEN NULL
            ELSE h.pivot_type_name END AS pivot_type_name,
       CASE WHEN dp.coordinate IS NOT NULL THEN h.field_name
            WHEN h.wrapped OR de.coordinate IS NOT NULL OR b.type_name IS NOT NULL
                 OR amb.coordinate IS NOT NULL THEN NULL
            ELSE h.pivot_field_name END AS pivot_field_name
  FROM handed h
  LEFT JOIN graphitron_directive_application dp
    ON dp.graph_name = h.graph_name AND dp.coordinate = h.coordinate AND dp.directive_name = 'pivot'
  LEFT JOIN graphitron_directive_application de
    ON de.graph_name = h.graph_name AND de.coordinate = h.member AND de.directive_name = 'error'
  LEFT JOIN graphitron_tabletype b
    ON b.graph_name = h.graph_name AND b.type_name = h.member
  -- A written @table that binds no table, unresolved or ambiguous, is its own defect, and the type
  -- is a row of no table rather than of whatever its parent holds.
  LEFT JOIN graphitron_directive_application amb
    ON amb.graph_name = h.graph_name AND amb.coordinate = h.member AND amb.directive_name = 'table'
 WHERE h.graph_name = ?1 AND (dp.coordinate IS NOT NULL OR h.wrapped OR de.coordinate IS NOT NULL
    OR b.type_name IS NOT NULL OR amb.coordinate IS NOT NULL OR h.shape IS NOT NULL
    OR h.producer_kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'FACETS'))
UNION
-- A federation entity holds its table's row, resolved through _entities; graphitron resolves only
-- table-bound entities, and a key whose resolvable is false is one no router enters by, so it hands
-- nothing, as graphitron_type_schema_reach_start_rule's entrances say.
SELECT da.graph_name, da.coordinate AS type_name, 'ROW' AS shape,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       CAST(NULL AS VARCHAR) AS pivot_type_name, CAST(NULL AS VARCHAR) AS pivot_field_name
  FROM graphitron_directive_application da
  JOIN graphitron_tabletype b
    ON b.graph_name = da.graph_name AND b.type_name = da.coordinate
   WHERE da.graph_name = ?1 AND (da.directive_name = 'key'
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application_arg a
                      WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                        AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                        AND a.directive_argument_name = 'resolvable' AND a.value_sdl = 'false'))

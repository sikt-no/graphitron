WITH bound_table (graph_name, coordinate, bound) AS (
  SELECT graph_name, coordinate, bound FROM graphitron_occurrence_binding_table WHERE graph_name = ?1
  UNION
  SELECT graph_name, coordinate, bound FROM graphitron_occurrence_column WHERE graph_name = ?1
  UNION
  SELECT graph_name, coordinate, bound FROM graphitron_occurrence_node_id WHERE graph_name = ?1
),
written (graph_name, element_coordinate, override_written) AS (
  -- The override: a @condition was written with, false where it was not written.
  SELECT da.graph_name, da.coordinate,
         COALESCE((SELECT a.value_sdl = 'true' FROM graphql_directive_application_arg a
                    WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                      AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                      AND a.directive_argument_name = 'override'), FALSE)
    FROM graphql_directive_application da
   WHERE da.directive_name = 'condition'
)
-- Each table an occurrence carrying a @condition binds, where the call on it pinned a method.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       c.call_kind,
       w.override_written,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM bound_table b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN written w ON w.graph_name = o.graph_name AND w.element_coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call c
    ON c.graph_name = b.graph_name AND c.coordinate = b.coordinate AND c.call = 'condition:' || b.bound
   AND c.call_kind = 'CONDITION'
 WHERE b.graph_name = ?1

-- Each table an occurrence carrying a @condition binds, where the call on it pinned a method.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       c.call_kind,
       -- The override: the @condition was written with, false where it was not written.
       COALESCE((SELECT a.value_sdl = 'true' FROM graphql_directive_application_arg a
                  WHERE a.graph_name = da.graph_name AND a.coordinate = da.coordinate
                    AND a.directive_name = da.directive_name AND a.ordinal = da.ordinal
                    AND a.directive_argument_name = 'override'), FALSE) AS override_written
  FROM graphitron_occurrence_binding b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphql_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'condition'
  JOIN graphitron_occurrence_call c
    ON c.graph_name = b.graph_name AND c.coordinate = b.coordinate AND c.call = 'condition:' || b.bound
   AND c.call_kind = 'CONDITION'
 WHERE b.graph_name = ?1
   -- The kinds that bind a table: a table's, a column's and a node id's.
   AND b.kind IN ('TABLE', 'COLUMN', 'NODE_ID')

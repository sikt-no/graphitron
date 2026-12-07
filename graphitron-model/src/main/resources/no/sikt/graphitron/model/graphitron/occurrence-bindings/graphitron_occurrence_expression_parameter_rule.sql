-- The one parameter of an expression's method takes the table the call is applied to: the parameter
-- the call declares, of the method it pinned. A table fill lands on no occurrence and takes no record.
SELECT p.graph_name,
       p.coordinate,
       p.call,
       p.call_kind,
       p.position,
       p.parameter_name,
       'TABLE' AS fill,
       CAST(NULL AS VARCHAR) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member
  FROM graphitron_occurrence_call_declared_parameter p
 WHERE p.graph_name = ?1 AND p.call_kind = 'EXPRESSION'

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
       CAST(NULL AS VARCHAR) AS session_member,
       CAST(NULL AS VARCHAR) AS record_source_name,
       CAST(NULL AS VARCHAR) AS record_schema,
       CAST(NULL AS VARCHAR) AS record_table,
       CAST(NULL AS VARCHAR) AS record_source_ref,
       CAST(NULL AS VARCHAR) AS record_schema_ref,
       CAST(NULL AS VARCHAR) AS record_table_ref,
       CAST(NULL AS VARCHAR) AS extraction,
       CAST(NULL AS VARCHAR) AS value_class
  FROM graphitron_occurrence_call_declared_parameter p
 WHERE p.graph_name = ?1 AND p.call_kind = 'EXPRESSION'

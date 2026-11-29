-- The one parameter of an expression's method takes the table the call is applied to: the method the
-- call pinned. A table fill lands on no occurrence and takes no record.
SELECT k.graph_name,
       k.coordinate,
       k.call,
       k.call_kind,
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
       CAST(NULL AS VARCHAR) AS value_class,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_candidate k
  JOIN graphitron_occurrence_call_method made
    ON made.graph_name = k.graph_name AND made.coordinate = k.coordinate AND made.call = k.call
   AND made.method_descriptor = k.method_descriptor
  JOIN code_method_parameter p
    ON p.source_name = k.method_source_name AND p.class_name = k.method_class_name
   AND p.method_name = k.method_name AND p.descriptor = k.method_descriptor
 WHERE k.graph_name = ?1 AND k.call_kind = 'EXPRESSION'

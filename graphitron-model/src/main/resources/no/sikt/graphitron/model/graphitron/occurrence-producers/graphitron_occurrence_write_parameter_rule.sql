-- Write parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- What a write binds: each argument of its field, whole, as a method extracted from its body would.
-- An input object is bound as a record of the table written; which column each of its fields lands
-- on is graphitron_occurrence_column's, not restated here.
SELECT w.graph_name,
       w.coordinate,
       'producer' AS call,
       'WRITE' AS call_kind,
       a.ordinal AS position,
       a.argument_name AS parameter_name,
       'ARGUMENT' AS fill,
       o.coordinate AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_source_name END AS record_source_name,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_schema END AS record_schema,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_name END AS record_table,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_source_name END AS record_source_ref,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_schema END AS record_schema_ref,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_name END AS record_table_ref,
       CAST(NULL AS VARCHAR) AS extraction,
       CAST(NULL AS VARCHAR) AS value_class,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_occurrence_input_type it
    ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
 WHERE w.graph_name = ?1

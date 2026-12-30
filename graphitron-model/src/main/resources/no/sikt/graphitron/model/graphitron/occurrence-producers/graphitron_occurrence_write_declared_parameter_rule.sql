-- Write declared parameter rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_call_declared_parameter for the WRITE calls: a write declares its parameters
-- as every call does, one for each argument its field takes, whole, as a method extracted from its
-- body would, an input object taking a record of the table written. A write's declaration states no
-- class, so the class columns every declared parameter rule names are empty here, and the stage
-- writes no graphitron_occurrence_call_declared_parameter_class row for it.
SELECT w.graph_name,
       w.coordinate,
       'producer' AS call,
       'WRITE' AS call_kind,
       a.ordinal AS position,
       'WRITE' AS declared_in,
       a.argument_name AS parameter_name,
       CAST(NULL AS VARCHAR) AS declared_class,
       CAST(NULL AS VARCHAR) AS element_class,
       COALESCE(it.is_list, FALSE) AS takes_many,
       -- A list argument is taken as the list it arrives as.
       CASE WHEN it.is_list THEN 'LIST' ELSE 'SINGLE' END AS container,
       CAST(NULL AS BOOLEAN) AS element_stated,
       TRUE AS takes_input_object,
       'DIRECT' AS extraction,
       CAST(NULL AS BOOLEAN) AS takes_table,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_source_name END AS record_source_name,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_schema END AS record_schema,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_name END AS record_table,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_source_name END AS record_source_ref,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_schema END AS record_schema_ref,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN w.table_name END AS record_table_ref
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence_call_argument ca
    ON ca.graph_name = w.graph_name AND ca.coordinate = w.coordinate AND ca.call_kind = 'WRITE'
  JOIN graphitron_occurrence o ON o.graph_name = ca.graph_name AND o.coordinate = ca.argument_coordinate
  JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_occurrence_input_type it
    ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate
 WHERE w.graph_name = ?1

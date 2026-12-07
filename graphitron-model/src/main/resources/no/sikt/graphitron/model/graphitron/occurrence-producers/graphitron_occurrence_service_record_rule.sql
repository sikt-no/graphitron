-- Service record rule: the rows the occurrence-producers stage writes into
-- graphitron_occurrence_service_record. The tables whose generated record a @service takes an
-- argument or input field as: the record table of the service call's parameter it binds, as the
-- parameter's declaration states it, and the record table of the bean member it binds, as the member
-- binding states it.
SELECT b.graph_name,
       b.coordinate,
       d.record_source_name AS table_source_name,
       d.record_schema AS table_schema,
       d.record_table AS table_name
  FROM graphitron_occurrence_binding_parameter b
  JOIN graphitron_occurrence_call_declared_parameter d
    ON d.graph_name = b.graph_name AND d.coordinate = b.call_coordinate AND d.call = b.call
   AND d.position = b.position
 WHERE b.graph_name = ?1 AND b.call_kind = 'SERVICE' AND d.record_table IS NOT NULL
UNION
SELECT m.graph_name,
       m.coordinate,
       m.record_source_name,
       m.record_schema,
       m.record_table
  FROM graphitron_occurrence_binding_member m
 WHERE m.graph_name = ?1 AND m.stated_by = 'SERVICE' AND m.record_table IS NOT NULL

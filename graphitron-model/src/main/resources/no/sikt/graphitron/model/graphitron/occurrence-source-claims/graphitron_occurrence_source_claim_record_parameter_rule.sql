SELECT DISTINCT o.graph_name, o.coordinate, 'recordParameter' AS rule, 'TABLE' AS kind, bc.record_source_name AS table_source_name, bc.record_schema AS table_schema, bc.record_table AS table_name,
       'HANDED' AS basis
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.coordinate AND bc.stated_by = 'SERVICE'
   AND bc.record_table IS NOT NULL
   -- A record a service takes, as a member of its bean or as its own parameter; a write's record is
   -- not this rule's.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_service_record r
                WHERE r.graph_name = o.graph_name AND r.coordinate = o.coordinate)
 WHERE o.graph_name = ?1 AND (o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD'))

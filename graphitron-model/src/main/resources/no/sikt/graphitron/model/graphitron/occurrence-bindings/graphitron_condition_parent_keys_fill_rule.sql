-- The SOURCE fills a $parentKeys pair under @condition wrote, one per occurrence the pair is written
-- for, by the parameter filled and the table the batch is keyed on.
SELECT DISTINCT pr.graph_name, pr.source_name, pr.source_line, pr.source_column, pr.position,
       cm.method_source_name, cm.method_class_name, cm.method_name, cm.method_descriptor,
       cp.position AS parameter_position, l.key_source_name, l.key_schema, l.key_table
  FROM graphitron_argmapping_pair pr
  JOIN graphitron_occurrence o ON o.graph_name = pr.graph_name AND o.element_coordinate = pr.coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate AND cp.call_kind = 'CONDITION'
   AND cp.fill = 'SOURCE'
  -- The parameter as the call declares it, whose name the pair binds.
  JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.coordinate AND dp.call = cp.call
   AND dp.position = cp.position AND dp.parameter_name = pr.target_name
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = o.graph_name AND l.coordinate = o.field_coordinate
 WHERE pr.graph_name = ?1 AND pr.directive_name = 'condition' AND pr.owner = 'condition'
   AND pr.target_kind = 'NAME' AND pr.bound_to = '$parentKeys'
   -- The method's own parameter at that position, which the row names.
   AND EXISTS (SELECT 1 FROM code_method_parameter mp
                WHERE mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
                  AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
                  AND mp.position = cp.position)

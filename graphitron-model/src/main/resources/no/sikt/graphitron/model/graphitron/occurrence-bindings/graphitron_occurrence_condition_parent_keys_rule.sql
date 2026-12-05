-- A @condition's parameter a $parentKeys pair names takes the keys of the batch its statement is
-- built for: the SOURCE fill, the batch keys of the producer whose statement makes the call. Written
-- only where such a batch is keyed on the parent's own primary key: the field the call folds into,
-- the call's own occurrence or the field an argument or input field is under, is a child producer
-- whose statement graphitron builds over a table, a SELECT or a LOOKUP, and its load reads the key
-- columns off the parent's row, of the table the field's values are read from. Elsewhere the rule
-- writes nothing, and the stage's defect rule raises the refusal at the pair it finds unfilled.
SELECT DISTINCT m.graph_name,
       m.coordinate,
       m.call,
       m.call_kind,
       mp.position,
       mp.parameter_name,
       'SOURCE' AS fill,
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
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence o ON o.graph_name = m.graph_name AND o.coordinate = m.coordinate
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = oc.graph_name AND pr.coordinate = oc.application_coordinate
   AND pr.directive_name = oc.application_directive AND pr.ordinal = oc.application_ordinal
   AND pr.owner = oc.application_owner AND pr.target_kind = 'NAME'
   AND pr.bound_to = '$parentKeys'
  JOIN code_method_parameter mp
    ON mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
   AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor
   AND mp.parameter_name = pr.target_name
  -- The producer the call folds into, which batches its parents.
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
   AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
  -- Its batch keyed on the parent's primary key, read off the parent's row.
  JOIN graphitron_occurrence_producer_lift l
    ON l.graph_name = p.graph_name AND l.coordinate = p.coordinate
   AND l.read = 'COLUMNS' AND l.key_constraint IS NOT NULL
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = l.graph_name AND st.coordinate = l.coordinate
   AND st.table_source_name = l.key_source_name AND st.table_schema = l.key_schema
   AND st.table_name = l.key_table
 WHERE m.graph_name = ?1 AND m.call_kind = 'CONDITION'

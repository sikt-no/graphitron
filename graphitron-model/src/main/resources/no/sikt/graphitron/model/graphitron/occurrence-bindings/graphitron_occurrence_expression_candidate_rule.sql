-- The method an expression's call could be: the one its reference resolves to, where that method is
-- one @externalField may name and its parameter fits the bound table, by graphitron_call_parameter_table,
-- the rule every call taking a table reads.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       'expression:' || st.table_schema || '.' || st.table_name AS call,
       'EXPRESSION' AS call_kind,
       rs.source_name AS method_source_name,
       rs.class_name AS method_class_name,
       rs.method_name,
       rs.descriptor AS method_descriptor,
       r.coordinate AS application_coordinate,
       r.directive_name AS application_directive,
       r.ordinal AS application_ordinal,
       r.owner AS application_owner
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim x
    ON x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate AND x.kind = 'EXPRESSION'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_code_reference r
    ON r.graph_name = ?1 AND r.coordinate = o.element_coordinate
   AND r.directive_name = 'externalField' AND r.kind = 'ROOT'
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = r.graph_name AND rs.coordinate = r.coordinate
   AND rs.directive_name = r.directive_name AND rs.ordinal = r.ordinal AND rs.owner = r.owner
  JOIN code_external_field_method m
    ON m.source_name = rs.source_name AND m.class_name = rs.class_name
   AND m.method_name = rs.method_name AND m.descriptor = rs.descriptor
  JOIN graphitron_call_parameter_table pt
    ON pt.graph_name = ?1 AND pt.fit <> 'RECORD'
   AND pt.source_name = m.source_name AND pt.class_name = m.class_name
   AND pt.method_name = m.method_name AND pt.descriptor = m.descriptor
   AND pt.table_source_name = st.table_source_name AND pt.table_schema = st.table_schema
   AND pt.table_name = st.table_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD')

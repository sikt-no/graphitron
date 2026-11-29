-- An argument or input field under a field, read on a table the field's rows are on, that the
-- field's own call does not take: not bound to it, itself or as a member of the object its parent is
-- built into for that call, not under a @service, which reads its own rows and composes with no
-- filter, not the id a node fetcher decodes, and not a parameter of a routine its path steps
-- through.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       o.field_coordinate,
       st.table_source_name,
       st.table_schema,
       st.table_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_occurrence_binding_table rb
    ON rb.graph_name = o.graph_name AND rb.coordinate = o.field_coordinate
   AND rb.table_source_name = st.table_source_name AND rb.table_schema = st.table_schema
   AND rb.table_name = st.table_name
 WHERE o.graph_name = ?1 AND (o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter bp
                    WHERE bp.graph_name = o.graph_name AND bp.coordinate = o.coordinate
                      AND bp.call_coordinate = o.field_coordinate AND bp.call = 'producer')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                     JOIN graphitron_occurrence_binding_parameter bcp
                       ON bcp.graph_name = bc.graph_name AND bcp.coordinate = bc.built_at
                      AND bcp.call_coordinate = o.field_coordinate AND bcp.call = 'producer'
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer sv
                    WHERE sv.graph_name = o.graph_name AND sv.coordinate = o.field_coordinate
                      AND sv.kind = 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                    WHERE pn.graph_name = o.graph_name AND pn.argument_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_parameter_argument sp
                    WHERE sp.graph_name = o.graph_name AND sp.argument_coordinate = o.coordinate))

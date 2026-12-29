-- The fieldMemberHanded rule's claims on the occurrences at the depth ?3, carrying its priority ?2: a
-- field read off an object, whose target is an interface or a union, needs each participant its
-- occurrence states, starting on the table of the records the one member of the object it takes its
-- keys through hands over, and landing on the participant's. The object is no table's row, so the
-- field has no source table for fieldMember to start on; the records are the participants' source,
-- the candidate's key of the source. A field with two candidates has no one start and needs nothing
-- here, as it takes no source key. An interface with a table carrying @discriminate is
-- fieldTableBound's.
SELECT DISTINCT o.graph_name, o.coordinate, pm.participant_type AS target_type, 'fieldMemberHanded' AS rule,
       c.table_source_name AS start_source_name, c.table_schema AS start_schema,
       c.table_name AS start_table,
       pm.table_source_name AS landing_source_name, pm.table_schema AS landing_schema,
       pm.table_name AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_key_candidate c
    ON c.graph_name = o.graph_name AND c.coordinate = o.coordinate AND c.key_of = 'SOURCE'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type gt ON gt.graph_name = ft.graph_name AND gt.type_name = ft.target_type_name
   AND gt.kind IN ('INTERFACE', 'UNION')
  JOIN graphitron_occurrence_participant pm ON pm.graph_name = o.graph_name AND pm.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c2
                    WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                      AND (c2.slot_source_name <> c.slot_source_name
                           OR c2.slot_class_name <> c.slot_class_name
                           OR c2.slot_method_name <> c.slot_method_name
                           OR c2.slot_descriptor <> c.slot_descriptor))
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type dt
                      JOIN graphql_directive_application da
                        ON da.graph_name = dt.graph_name AND da.coordinate = dt.type_name
                       AND da.directive_name = 'discriminate'
                    WHERE dt.graph_name = ft.graph_name AND dt.type_name = ft.target_type_name)

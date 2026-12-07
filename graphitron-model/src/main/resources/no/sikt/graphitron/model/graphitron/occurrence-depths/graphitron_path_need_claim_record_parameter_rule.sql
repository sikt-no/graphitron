-- The recordParameter rule's claims on the occurrences at the depth ?3, carrying its priority ?2: an
-- argument or input field a service call takes as a record needs its own type, starting on its own
-- source table and landing there unless it writes a path.
SELECT DISTINCT o.graph_name, o.coordinate, COALESCE(ra.named_type, rf.named_type) AS target_type,
       'recordParameter' AS rule,
       st.table_source_name AS start_source_name, st.table_schema AS start_schema,
       st.table_name AS start_table,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_source_name END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_schema END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NULL THEN st.table_name END AS landing_table,
       CAST(?2 AS INTEGER) AS priority
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_source_table st ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.coordinate AND bc.stated_by = 'SERVICE'
   AND bc.record_table IS NOT NULL
   -- A member a service's bean takes, or a service's own parameter; a write's record is not this rule's.
   AND (bc.declared_via = 'MEMBER'
        OR bc.declared_via = 'PARAMETER'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter c
                        JOIN graphitron_occurrence_call_declared_parameter cd
                          ON cd.graph_name = c.graph_name AND cd.coordinate = c.call_coordinate AND cd.call = c.call
                         AND cd.position = c.position
                        WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate
                          AND c.call_kind = 'SERVICE' AND cd.record_table IS NOT NULL))
  LEFT JOIN graphitron_argument ra ON ra.graph_name = o.graph_name AND ra.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field rf ON rf.graph_name = o.graph_name AND rf.coordinate = o.element_coordinate
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = COALESCE(ra.named_type, rf.named_type))
 WHERE o.graph_name = ?1 AND o.depth = ?3
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD') AND COALESCE(ra.named_type, rf.named_type) IS NOT NULL

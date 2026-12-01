-- The inputFieldCopy rule's claims on the occurrences at the depth ?4, carrying its priority ?3: an
-- input field copies its parent's needs and starts, landing where its parent lands, or on its
-- parent's start where the parent writes a path, and on no table where it writes a path itself.
SELECT DISTINCT o.graph_name, o.coordinate, pn.target_type, 'inputFieldCopy' AS rule,
       pn.start_source_name, pn.start_schema, pn.start_table,
       CASE WHEN cl.element_coordinate IS NOT NULL THEN NULL WHEN pn.landing_table IS NULL THEN pn.start_source_name ELSE pn.landing_source_name END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NOT NULL THEN NULL WHEN pn.landing_table IS NULL THEN pn.start_schema ELSE pn.landing_schema END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NOT NULL THEN NULL WHEN pn.landing_table IS NULL THEN pn.start_table ELSE pn.landing_table END AS landing_table,
       CAST(?3 AS INTEGER) AS priority,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_path_need_table pn ON pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = pn.target_type)
 WHERE o.graph_name = ?1 AND o.depth = ?4 AND o.kind = 'INPUT_FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st0
                 WHERE st0.graph_name = o.graph_name AND st0.coordinate = o.coordinate)

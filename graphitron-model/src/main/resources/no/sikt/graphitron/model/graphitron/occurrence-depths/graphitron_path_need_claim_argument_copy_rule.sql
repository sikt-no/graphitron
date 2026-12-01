-- The argumentCopy rule's claims on the occurrences at the depth ?4, carrying its priority ?3: an
-- argument of a field with needs copies them, starting where the field lands for each type, where its
-- join path reaches for a field that writes a path, and landing there unless it writes a path itself.
SELECT DISTINCT o.graph_name, o.coordinate, pn.target_type, 'argumentCopy' AS rule,
       CASE WHEN pn.landing_table IS NULL THEN j.target_source_name ELSE pn.landing_source_name END AS start_source_name,
       CASE WHEN pn.landing_table IS NULL THEN j.target_schema ELSE pn.landing_schema END AS start_schema,
       CASE WHEN pn.landing_table IS NULL THEN j.target_table ELSE pn.landing_table END AS start_table,
       CASE WHEN cl.element_coordinate IS NULL THEN CASE WHEN pn.landing_table IS NULL THEN j.target_source_name ELSE pn.landing_source_name END END AS landing_source_name,
       CASE WHEN cl.element_coordinate IS NULL THEN CASE WHEN pn.landing_table IS NULL THEN j.target_schema ELSE pn.landing_schema END END AS landing_schema,
       CASE WHEN cl.element_coordinate IS NULL THEN CASE WHEN pn.landing_table IS NULL THEN j.target_table ELSE pn.landing_table END END AS landing_table,
       CAST(?3 AS INTEGER) AS priority,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence p ON p.graph_name = o.graph_name AND p.coordinate = o.parent_coordinate
  JOIN graphitron_path_need_table pn ON pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate
  LEFT JOIN graphitron_join_path j
    ON j.graph_name = pn.graph_name AND j.coordinate = pn.coordinate AND j.target_type = pn.target_type
  LEFT JOIN graphitron_join_path_claim cl ON cl.graph_name = o.graph_name AND cl.element_coordinate = o.element_coordinate AND (cl.claim_kind <> 'REFERENCE_FOR' OR cl.target_type = pn.target_type)
 WHERE o.graph_name = ?1 AND o.depth = ?4 AND o.kind = 'FIELD_ARGUMENT'
   AND CASE WHEN pn.landing_table IS NULL THEN j.target_table ELSE pn.landing_table END IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st0
                 WHERE st0.graph_name = o.graph_name AND st0.coordinate = o.coordinate)

-- Read admission defect rule: the rows the occurrence-read-admissions stage writes into
-- graphitron_entry_defect.
-- A child read over participants, on tables of their own or told apart by a discriminator, that no
-- key read off the parent's value keys, at the field, the detail the class the parent holds where the
-- object rules claim one: only the store's load reads children over participants, and with no key
-- (no graphitron_occurrence_source_key_subject row) it has nothing to batch the parents by. The
-- author's fix is NO_KEY_FROM_PARENT's, a member of the parent's class returning records of the table
-- the field's path starts at.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column,
       'NO_KEY_FROM_PARENT' AS code, MIN(co.class_name) AS detail, 'occurrence-read-admissions' AS stage
  FROM graphitron_occurrence_read r
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = r.graph_name AND p.coordinate = r.coordinate AND p.start = 'CHILD'
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  LEFT JOIN graphitron_occurrence_source_claim_object co
    ON co.graph_name = r.graph_name AND co.coordinate = r.coordinate
 WHERE r.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_subject s
                    WHERE s.graph_name = r.graph_name AND s.coordinate = r.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = r.graph_name AND x.coordinate = r.coordinate)
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
